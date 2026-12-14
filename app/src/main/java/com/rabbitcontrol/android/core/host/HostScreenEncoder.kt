package com.rabbitcontrol.android.core.host

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.graphics.PixelFormat
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.rabbitcontrol.android.core.nativebridge.DEFAULT_AUTO_START_BITRATE_BPS
import com.rabbitcontrol.android.session.Core
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Hardware Surface-to-H.264 Annex-B encoder driven by Android's [MediaProjection].
 * Keeps a single reusable [VirtualDisplay] across client reconnections/resizes so Android 14+
 * single-use MediaProjection tokens remain valid for the lifetime of the host session.
 */
class HostScreenEncoder(
    private val projection: MediaProjection,
    private val densityDpi: Int,
) {
    private val lock = Any()
    private var virtualDisplay: VirtualDisplay? = null
    private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var nativeInputSurface: Surface? = null
    private var activeSurfaceGeneration = 0L
    private var released = false
    private var drainThread: Thread? = null
    private var csdBuffer: ByteArray? = null
    private var wallpaperPreviewCaptured = false

    @Volatile
    private var timestampJniAvailable = true

    @Volatile
    private var active = false

    private var currentWidth = 0
    private var currentHeight = 0
    private var currentFps = 60
    private var currentBitrate = DEFAULT_AUTO_START_BITRATE_BPS
    private var currentCodec = "h264"
    private var lastIdrRequestMs = 0L
    private var idrDeferred = false
    private val bitrateController = HostBitrateController()

    fun startOrReconfigure(width: Int, height: Int, fps: Int, bitrateBps: Int, codecName: String = "h264") {
        val w = (width.coerceAtLeast(2)) and 1.inv()
        val h = (height.coerceAtLeast(2)) and 1.inv()
        val targetFps = fps.coerceIn(10, 120)
        val targetBitrate = HostBitrateController.clampCeiling(bitrateBps)
        val targetCodec = if (codecName.equals("hevc", ignoreCase = true)) "hevc" else "h264"
        val mime = if (targetCodec == "hevc") MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val nowMs = SystemClock.elapsedRealtime()

        synchronized(lock) {
            if (released) return
            clearNativeSurfaceLocked()
            if (active && codec != null && w == currentWidth && h == currentHeight && targetFps == currentFps && targetCodec == currentCodec) {
                bitrateController.setCeiling(targetBitrate, nowMs)?.let { applyBitrateLocked(it) }
                requestIdrLocked()
                return
            }

            stopCodecLocked()
            currentWidth = w
            currentHeight = h
            currentFps = targetFps
            currentBitrate = bitrateController.reset(targetBitrate, targetFps, nowMs)
            csdBuffer = null

            val (enc, resolvedCodec, chosenProfile) = try {
                val (configured, profile) = configureWithFallback(mime, w, h, targetFps, targetBitrate)
                Triple(configured, targetCodec, profile)
            } catch (err: Throwable) {
                if (targetCodec != "h264") {
                    Log.w("RC_DIAG", "HostScreenEncoder $targetCodec configure failed, falling back to h264: ${err.message}")
                    val (configured, profile) = configureWithFallback(
                        MediaFormat.MIMETYPE_VIDEO_AVC,
                        w,
                        h,
                        targetFps,
                        targetBitrate,
                    )
                    Triple(configured, "h264", profile)
                } else {
                    throw err
                }
            }
            currentCodec = resolvedCodec

            codec = enc
            try {
                val surface = enc.createInputSurface()
                inputSurface = surface
                enc.start()
                bindSurfaceLocked(w, h, surface)
            } catch (err: Throwable) {
                stopCodecLocked()
                throw err
            }
            active = true
            drainThread = thread(name = "rc-host-enc-drain") {
                drainLoop(enc)
            }
            Log.i(
                "RC_DIAG",
                "HostScreenEncoder started ${w}x${h}@${targetFps}fps bitrate=$targetBitrate codec=$resolvedCodec " +
                    "tier=${chosenProfile.tierName} mode=${chosenProfile.bitrateMode} gop=${chosenProfile.iFrameIntervalSec}s " +
                    "ll=${chosenProfile.setLowLatency} qp=${chosenProfile.setQpFloor} color=${chosenProfile.setColorMetadata}",
            )
        }
    }

    private fun bindSurfaceLocked(width: Int, height: Int, surface: Surface) {
        val dpi = densityDpi.coerceAtLeast(160)
        val vd = virtualDisplay
        if (vd == null) {
            virtualDisplay = checkNotNull(projection.createVirtualDisplay(
                "RabbitControlHost", width, height, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null,
            ))
        } else {
            vd.resize(width, height, dpi)
            vd.surface = surface
        }
    }

    fun attachNativeSurface(width: Int, height: Int, generation: Long): Boolean = synchronized(lock) {
        if (released || generation <= activeSurfaceGeneration || width <= 0 || height <= 0) return false
        val surface = try {
            Core.acquireHostInputSurface(generation)
        } catch (_: UnsatisfiedLinkError) {
            null
        } ?: return false

        try {
            stopCodecLocked()
            bindSurfaceLocked(width, height, surface)
        } catch (err: Throwable) {
            surface.release()
            throw err
        }
        nativeInputSurface?.release()
        nativeInputSurface = surface
        activeSurfaceGeneration = generation
        true
    }

    fun detachNativeSurface(generation: Long) = synchronized(lock) {
        if (shouldDetachHostSurface(activeSurfaceGeneration, generation)) clearNativeSurfaceLocked()
    }

    private fun clearNativeSurfaceLocked() {
        val surface = nativeInputSurface ?: return
        try {
            virtualDisplay?.surface = null
        } finally {
            activeSurfaceGeneration = 0L
            nativeInputSurface = null
            surface.release()
        }
    }

    private fun selectEncoderCapabilities(mime: String): HostEncoderCapabilities {
        val infos = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.toList()
        }.getOrDefault(emptyList())

        val selected = infos
            .filter { !it.isAlias && it.isEncoder && mime in it.supportedTypes }
            .sortedWith(
                compareByDescending<MediaCodecInfo> { it.isHardwareAccelerated }
                    .thenByDescending { info ->
                        Build.VERSION.SDK_INT >= 30 && runCatching {
                            info.getCapabilitiesForType(mime)
                                .isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)
                        }.getOrDefault(false)
                    },
            )
            .firstOrNull()
            ?: return HostEncoderCapabilities(
                encoderName = null,
                isHardware = false,
                supportsVbr = true,
                supportsCbr = true,
                supportsLowLatency = false,
            )

        val caps = runCatching { selected.getCapabilitiesForType(mime) }.getOrNull()
        val encCaps = caps?.encoderCapabilities
        val supportsVbr = encCaps?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR) ?: false
        val supportsCbr = encCaps?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR) ?: true
        val supportsLowLatency = Build.VERSION.SDK_INT >= 30 &&
            (caps?.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency) == true)

        return HostEncoderCapabilities(
            encoderName = selected.name,
            isHardware = selected.isHardwareAccelerated,
            supportsVbr = supportsVbr,
            supportsCbr = supportsCbr,
            supportsLowLatency = supportsLowLatency,
        )
    }

    private fun configureWithFallback(
        mime: String,
        w: Int,
        h: Int,
        targetFps: Int,
        targetBitrate: Int,
    ): Pair<MediaCodec, HostEncoderProfile> {
        val caps = selectEncoderCapabilities(mime)
        val plan = buildHostEncoderFallbackPlan(caps, Build.VERSION.SDK_INT)
        var lastError: Throwable? = null

        for (profile in plan) {
            val fmt = MediaFormat.createVideoFormat(mime, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, targetBitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, targetFps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, profile.iFrameIntervalSec)
                if (profile.bitrateMode != null) {
                    setInteger(MediaFormat.KEY_BITRATE_MODE, profile.bitrateMode)
                }
                if (profile.setOperatingRate) {
                    setInteger(MediaFormat.KEY_OPERATING_RATE, targetFps)
                }
                if (profile.setMaxBFramesZero) {
                    setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                }
                if (profile.setLowLatency && Build.VERSION.SDK_INT >= 30) {
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
                if (profile.setQpFloor && Build.VERSION.SDK_INT >= 31) {
                    runCatching { setInteger(MediaFormat.KEY_VIDEO_QP_MIN, HostEncoderConfig.QP_MIN) }
                    runCatching { setInteger(MediaFormat.KEY_VIDEO_QP_I_MIN, HostEncoderConfig.QP_I_MIN) }
                    runCatching { setInteger(MediaFormat.KEY_VIDEO_QP_P_MIN, HostEncoderConfig.QP_P_MIN) }
                }
                if (profile.setPriorityRealtime) {
                    setInteger(MediaFormat.KEY_PRIORITY, 0)
                }
                if (profile.setColorMetadata) {
                    setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                    setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                    setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                }
            }

            var candidate: MediaCodec? = null
            try {
                candidate = if (caps.encoderName != null) {
                    MediaCodec.createByCodecName(caps.encoderName)
                } else {
                    MediaCodec.createEncoderByType(mime)
                }
                candidate.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                return candidate to profile
            } catch (err: Throwable) {
                lastError = err
                Log.w(
                    "RC_DIAG",
                    "HostScreenEncoder tier=${profile.tierName} encoder=${caps.encoderName ?: mime} configure failed: ${err.message}",
                )
                runCatching { candidate?.release() }
            }
        }
        throw lastError ?: IllegalStateException("No usable MediaCodec encoder for $mime")
    }

    fun setBitrate(bps: Int) {
        val clamped = HostBitrateController.clampCeiling(bps)
        val nowMs = SystemClock.elapsedRealtime()
        synchronized(lock) {
            bitrateController.setCeiling(clamped, nowMs)?.let { applyBitrateLocked(it) }
        }
    }

    fun requestIdr() {
        synchronized(lock) {
            requestIdrLocked()
        }
    }

    fun pauseEncoder() {
        synchronized(lock) {
            stopCodecLocked()
            if (nativeInputSurface == null) runCatching { virtualDisplay?.surface = null }
        }
    }

    fun releaseAll() {
        synchronized(lock) {
            stopCodecLocked()
            released = true
            runCatching { clearNativeSurfaceLocked() }
            runCatching { virtualDisplay?.release() }
            virtualDisplay = null
        }
    }

    private fun applyBitrateLocked(bps: Int) {
        currentBitrate = bps
        val enc = codec ?: return
        runCatching {
            val bundle = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bps)
            }
            enc.setParameters(bundle)
        }
    }

    private fun requestIdrLocked() {
        val nowMs = SystemClock.elapsedRealtime()
        if (nowMs - lastIdrRequestMs < IDR_MIN_INTERVAL_MS) {
            // Never drop a request: the native queue may be waiting for a keyframe
            // (drop_until_keyframe) and with a long GOP the picture would freeze until the next one.
            idrDeferred = true
            return
        }
        idrDeferred = false
        lastIdrRequestMs = nowMs
        val enc = codec ?: return
        runCatching {
            val bundle = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            }
            enc.setParameters(bundle)
        }
    }

    private fun flushDeferredIdrLocked() {
        if (idrDeferred && SystemClock.elapsedRealtime() - lastIdrRequestMs >= IDR_MIN_INTERVAL_MS) {
            requestIdrLocked()
        }
    }

    private fun stopCodecLocked() {
        active = false
        idrDeferred = false
        val t = drainThread
        drainThread = null
        val enc = codec
        codec = null
        val surf = inputSurface
        inputSurface = null
        if (enc != null) {
            runCatching { enc.signalEndOfInputStream() }
        }
        if (t != null && Thread.currentThread() !== t) {
            runCatching { t.join(350L) }
        }
        if (enc != null) {
            runCatching { enc.stop() }
            runCatching { enc.release() }
        }
        runCatching { surf?.release() }
    }

    private fun drainLoop(enc: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        var statsStartMs = SystemClock.elapsedRealtime()
        var statsFrames = 0
        var statsIdrs = 0
        var statsBytes = 0L

        fun maybeLogStats(nowMs: Long) {
            val elapsedMs = nowMs - statsStartMs
            if (elapsedMs < STATS_LOG_INTERVAL_MS || statsFrames == 0) return
            val fps = statsFrames * 1_000.0 / elapsedMs.toDouble()
            val kbps = (statsBytes * 8.0) / elapsedMs.toDouble()
            val (applied, effCeiling, codecLabel) = synchronized(lock) {
                Triple(bitrateController.appliedBps, bitrateController.effectiveCeilingBps, currentCodec)
            }
            Log.i(
                "RC_DIAG",
                String.format(
                    Locale.US,
                    "HostScreenEncoder stats codec=%s fps=%.1f kbps=%.0f idrs=%d appliedBps=%d effectiveCeiling=%d",
                    codecLabel,
                    fps,
                    kbps,
                    statsIdrs,
                    applied,
                    effCeiling,
                ),
            )
            statsStartMs = nowMs
            statsFrames = 0
            statsIdrs = 0
            statsBytes = 0L
        }

        while (active) {
            val idx = try {
                enc.dequeueOutputBuffer(info, 12_000L)
            } catch (_: Throwable) {
                break
            }
            if (idx < 0) {
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    runCatching {
                        val outFmt = enc.outputFormat
                        val std = if (outFmt.containsKey(MediaFormat.KEY_COLOR_STANDARD)) outFmt.getInteger(MediaFormat.KEY_COLOR_STANDARD) else -1
                        val range = if (outFmt.containsKey(MediaFormat.KEY_COLOR_RANGE)) outFmt.getInteger(MediaFormat.KEY_COLOR_RANGE) else -1
                        val transfer = if (outFmt.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) outFmt.getInteger(MediaFormat.KEY_COLOR_TRANSFER) else -1
                        Log.i(
                            "RC_DIAG",
                            "HostScreenEncoder outputFormat mime=${outFmt.getString(MediaFormat.KEY_MIME)} " +
                                "colorStandard=$std colorRange=$range colorTransfer=$transfer",
                        )
                    }
                }
                val nowMs = SystemClock.elapsedRealtime()
                synchronized(lock) {
                    if (codec === enc) {
                        bitrateController.onIdleTick(nowMs)?.let { applyBitrateLocked(it) }
                        flushDeferredIdrLocked()
                    }
                }
                maybeLogStats(nowMs)
                continue
            }

            try {
                if (info.size > 0) {
                    val buf = enc.getOutputBuffer(idx)
                    if (buf != null) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val bytes = ByteArray(info.size)
                        buf.get(bytes)

                        val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        val isKeyframe = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                        if (isConfig && !isKeyframe) {
                            csdBuffer = bytes
                        } else {
                            val nowMs = SystemClock.elapsedRealtime()
                            synchronized(lock) {
                                if (codec === enc) {
                                    if (isKeyframe) idrDeferred = false
                                    bitrateController.onEncodedFrame(info.size, isKeyframe, nowMs)
                                        ?.let { applyBitrateLocked(it) }
                                    flushDeferredIdrLocked()
                                }
                            }
                            statsFrames += 1
                            statsBytes += info.size.toLong()
                            if (isKeyframe) statsIdrs += 1
                            maybeLogStats(nowMs)
                            val payload = if (isKeyframe) prependCsdIfMissing(bytes, currentCodec == "hevc") else bytes
                            pushFrame(payload, isKeyframe, info.presentationTimeUs)
                        }
                    }
                }
            } finally {
                runCatching { enc.releaseOutputBuffer(idx, false) }
            }
            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                break
            }
        }
    }

    /**
     * Forwards the encoder PTS as an offset from "now" so the native side keeps real VFR
     * capture timing. VirtualDisplay surface timestamps use CLOCK_MONOTONIC (System.nanoTime).
     * Falls back to the legacy JNI symbol when running against an older native core.
     */
    private fun pushFrame(payload: ByteArray, isKeyframe: Boolean, ptsUs: Long) {
        if (timestampJniAvailable) {
            val deltaUs = ptsUs - System.nanoTime() / 1000L
            val safeDelta = if (ptsUs <= 0L || deltaUs > 0L || deltaUs < -MAX_PTS_LAG_US) 0L else deltaUs
            try {
                Core.pushHostEncodedFrameWithTimestamp(payload, isKeyframe, safeDelta)
                return
            } catch (_: UnsatisfiedLinkError) {
                timestampJniAvailable = false
                Log.w("RC_DIAG", "pushHostEncodedFrameWithTimestamp missing; using legacy JNI")
            }
        }
        Core.pushHostEncodedFrame(payload, isKeyframe)
    }

    /**
     * Grabs one downscaled frame of the current screen through the shared VirtualDisplay and
     * returns it as a JPEG preview for DisplayControlMsg::Wallpaper. Runs once per projection
     * once a valid frame is captured, before or between encode runs, so no extra permission and
     * no second VirtualDisplay (Android 14+ single-use tokens) is needed.
     */
    fun captureScreenPreviewJpeg(screenWidth: Int, screenHeight: Int, timeoutMs: Long = 900L): ByteArray? {
        synchronized(lock) {
            if (released || wallpaperPreviewCaptured || active || nativeInputSurface != null) return null
            val (w, h) = HostWallpaperCapture.computeScaledSize(screenWidth, screenHeight, evenDimensions = true)
            val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            return try {
                val bytes = HostWallpaperCapture.captureJpegBlocking(reader, timeoutMs) {
                    bindSurfaceLocked(w, h, reader.surface)
                }
                if (bytes != null) {
                    wallpaperPreviewCaptured = true
                }
                bytes
            } catch (err: Throwable) {
                Log.w("RC_DIAG", "HostScreenEncoder preview capture failed: ${err.message}")
                null
            } finally {
                runCatching { virtualDisplay?.surface = null }
                runCatching { reader.close() }
            }
        }
    }

    private fun prependCsdIfMissing(frame: ByteArray, hevc: Boolean): ByteArray {
        val csd = csdBuffer ?: return frame
        if (containsCompleteParameterSets(frame, hevc)) return frame
        val out = ByteArray(csd.size + frame.size)
        System.arraycopy(csd, 0, out, 0, csd.size)
        System.arraycopy(frame, 0, out, csd.size, frame.size)
        return out
    }

    private companion object {
        /** Frames older than this are treated as stale PTS and sent with the arrival clock. */
        const val MAX_PTS_LAG_US = 1_000_000L
        const val IDR_MIN_INTERVAL_MS = 350L
        const val STATS_LOG_INTERVAL_MS = 5_000L
    }
}

// A single native detach can cover multiple retired generations.
internal fun shouldDetachHostSurface(active: Long, retiredThrough: Long): Boolean = active in 1..retiredThrough

internal fun containsCompleteParameterSets(data: ByteArray, hevc: Boolean): Boolean {
    var hasVps = false
    var hasSps = false
    var hasPps = false
    var i = 0
    while (i + 3 < data.size) {
        val prefixLen = when {
            i + 4 < data.size &&
                data[i] == 0.toByte() &&
                data[i + 1] == 0.toByte() &&
                data[i + 2] == 0.toByte() &&
                data[i + 3] == 1.toByte() -> 4
            data[i] == 0.toByte() &&
                data[i + 1] == 0.toByte() &&
                data[i + 2] == 1.toByte() -> 3
            else -> 0
        }
        if (prefixLen == 0) {
            i += 1
            continue
        }
        val nal = data[i + prefixLen].toInt() and 0xFF
        if (hevc) {
            when ((nal shr 1) and 0x3F) {
                32 -> hasVps = true
                33 -> hasSps = true
                34 -> hasPps = true
            }
            if (hasVps && hasSps && hasPps) return true
        } else {
            when (nal and 0x1F) {
                7 -> hasSps = true
                8 -> hasPps = true
            }
            if (hasSps && hasPps) return true
        }
        i += prefixLen + 1
    }
    return false
}
