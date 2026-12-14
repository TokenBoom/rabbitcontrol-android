package com.rabbitcontrol.android.core.nativebridge

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

data class LocalCodecSupport(
    val hasHardware: Boolean = false,
    val hasSoftware: Boolean = false,
)

internal data class ProbedCodecEntry(
    val codec: String,
    val name: String,
    val isEncoder: Boolean,
    val isAlias: Boolean,
    val hardware: Boolean,
    val lowLatency: Boolean,
    val supports1080p: Boolean,
    val supports4k: Boolean,
    val maxWidth: Int,
    val maxHeight: Int,
    val supportsVbr: Boolean = true,
    val supportsCbr: Boolean = true,
)

internal object HardwareCodecProbe {
    private data class CodecTarget(
        val id: String,
        val mime: String,
    )

    private val targets: List<CodecTarget>
        get() = buildList {
            add(CodecTarget("h264", MediaFormat.MIMETYPE_VIDEO_AVC))
            add(CodecTarget("hevc", MediaFormat.MIMETYPE_VIDEO_HEVC))
            if (Build.VERSION.SDK_INT >= 29) {
                add(CodecTarget("av1", MediaFormat.MIMETYPE_VIDEO_AV1))
            }
        }

    @Volatile
    private var cachedSupport: Map<String, LocalCodecSupport>? = null

    fun supportedCodecCapabilities(): Map<String, LocalCodecSupport> {
        cachedSupport?.let { return it }
        val activeTargets = targets
        val entries = collectProbedEntries(readRegularCodecs(), activeTargets)
        val result = computeLocalCodecSupport(entries, activeTargets.map { it.id })
        cachedSupport = result
        return result
    }

    fun probeAvcDecodersJson(): String = probeDecodersJson()

    fun probeDecodersJson(): String {
        val activeTargets = targets
        val entries = collectProbedEntries(readRegularCodecs(), activeTargets)
        return buildCodecCandidatesJson(entries, activeTargets.map { it.id }, includeEncoders = false)
    }

    fun probeCodecCandidatesJson(): String {
        val activeTargets = targets
        val entries = collectProbedEntries(readRegularCodecs(), activeTargets)
        return buildCodecCandidatesJson(entries, activeTargets.map { it.id }, includeEncoders = true)
    }

    internal fun computeLocalCodecSupport(
        entries: List<ProbedCodecEntry>,
        codecIds: List<String>,
    ): Map<String, LocalCodecSupport> {
        val map = LinkedHashMap<String, LocalCodecSupport>()
        for (codecId in codecIds) {
            val matched = entries.filter {
                it.codec == codecId && !it.isEncoder && !it.isAlias && it.supports1080p
            }
            map[codecId] = LocalCodecSupport(
                hasHardware = matched.any { it.hardware },
                hasSoftware = matched.any { !it.hardware },
            )
        }
        return map.toMap()
    }

    internal fun selectCodecCandidates(
        entries: List<ProbedCodecEntry>,
        codecIds: List<String>,
        encoder: Boolean,
    ): List<ProbedCodecEntry> = buildList {
        for (codecId in codecIds) {
            val matched = entries
                .filter { it.codec == codecId && it.isEncoder == encoder && !it.isAlias && it.supports1080p }
                .sortedWith(
                    compareByDescending<ProbedCodecEntry> { it.hardware }
                        .thenByDescending { it.lowLatency }
                        .thenByDescending { it.supports4k },
                )
            addAll(matched)
        }
    }

    internal fun buildCodecCandidatesJson(
        entries: List<ProbedCodecEntry>,
        codecIds: List<String>,
        includeEncoders: Boolean,
    ): String {
        val arr = JSONArray()
        appendSerializedCandidates(arr, selectCodecCandidates(entries, codecIds, encoder = false))
        if (includeEncoders) {
            // Both Android host backends implement AVC and HEVC only, even on AV1-capable SoCs.
            val hostCodecs = codecIds.filter { it == "h264" || it == "hevc" }
            appendSerializedCandidates(arr, selectCodecCandidates(entries, hostCodecs, encoder = true))
        }
        return arr.toString()
    }

    private fun appendSerializedCandidates(arr: JSONArray, candidates: List<ProbedCodecEntry>) {
        for (entry in candidates) {
            arr.put(
                JSONObject()
                    .put("codec", entry.codec)
                    .put("name", entry.name)
                    .put("hardware", entry.hardware)
                    .put("low_latency", entry.lowLatency)
                    .put("max_width", entry.maxWidth)
                    .put("max_height", entry.maxHeight)
                    .put("encoder", entry.isEncoder)
                    .apply {
                        if (entry.isEncoder) {
                            put("supports_vbr", entry.supportsVbr)
                            put("supports_cbr", entry.supportsCbr)
                        }
                    },
            )
        }
    }

    private fun readRegularCodecs(): List<MediaCodecInfo> = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.toList()
    }.getOrDefault(emptyList())

    private fun collectProbedEntries(
        codecs: List<MediaCodecInfo>,
        activeTargets: List<CodecTarget>,
    ): List<ProbedCodecEntry> = buildList {
        for (target in activeTargets) {
            val decoder1080 = buildProbeFormat(target.mime, 1920, 1080, encoder = false)
            val encoder1080 = buildProbeFormat(target.mime, 1920, 1080, encoder = true)
            val decoder4k = buildProbeFormat(target.mime, 3840, 2160, encoder = false)
            val encoder4k = buildProbeFormat(target.mime, 3840, 2160, encoder = true)
            for (info in codecs) {
                if (target.mime !in info.supportedTypes) continue
                val encoder = info.isEncoder
                val fmt1080 = if (encoder) encoder1080 else decoder1080
                val supports1080p = runCatching {
                    info.getCapabilitiesForType(target.mime).isFormatSupported(fmt1080)
                }.getOrDefault(false)
                if (!supports1080p) continue
                val fmt4k = if (encoder) encoder4k else decoder4k
                val supports4k = runCatching {
                    info.getCapabilitiesForType(target.mime).isFormatSupported(fmt4k)
                }.getOrDefault(false)
                val encoderCaps = if (encoder) {
                    runCatching { info.getCapabilitiesForType(target.mime).encoderCapabilities }.getOrNull()
                } else null
                val (maxW, maxH) = maxSupportedResolution(info, target.mime)
                add(
                    ProbedCodecEntry(
                        codec = target.id,
                        name = info.name,
                        isEncoder = encoder,
                        isAlias = info.isAlias,
                        hardware = info.isHardwareAccelerated,
                        lowLatency = supportsLowLatency(info, target.mime),
                        supports1080p = true,
                        supports4k = supports4k,
                        maxWidth = maxW,
                        maxHeight = maxH,
                        supportsVbr = encoderCaps?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR) ?: true,
                        supportsCbr = encoderCaps?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR) ?: true,
                    ),
                )
            }
        }
    }

    private fun buildProbeFormat(mime: String, width: Int, height: Int, encoder: Boolean): MediaFormat =
        MediaFormat.createVideoFormat(mime, width, height).apply {
            if (encoder) {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, if (width >= 3840) 20_000_000 else 8_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            }
        }

    private fun supportsLowLatency(info: MediaCodecInfo, mime: String): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        return runCatching {
            info.getCapabilitiesForType(mime)
                .isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)
        }.getOrDefault(false)
    }

    private fun maxSupportedResolution(info: MediaCodecInfo, mime: String): Pair<Int, Int> {
        return runCatching {
            val vc = info.getCapabilitiesForType(mime).videoCapabilities ?: return 3840 to 2160
            vc.supportedWidths.upper.coerceAtLeast(1920) to vc.supportedHeights.upper.coerceAtLeast(1080)
        }.getOrDefault(3840 to 2160)
    }
}
