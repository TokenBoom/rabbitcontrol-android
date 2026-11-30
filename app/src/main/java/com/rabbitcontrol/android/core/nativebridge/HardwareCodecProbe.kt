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
        val codecs = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.toList()
        }.getOrDefault(emptyList())
        val map = LinkedHashMap<String, LocalCodecSupport>()
        for (target in targets) {
            val base1080 = MediaFormat.createVideoFormat(target.mime, 1920, 1080)
            val matched = codecs
                .filter { !it.isEncoder && !it.isAlias && target.mime in it.supportedTypes }
                .filter {
                    runCatching {
                        it.getCapabilitiesForType(target.mime).isFormatSupported(base1080)
                    }.getOrDefault(false)
                }
            map[target.id] = LocalCodecSupport(
                hasHardware = matched.any { it.isHardwareAccelerated },
                hasSoftware = matched.any { !it.isHardwareAccelerated },
            )
        }
        val result = map.toMap()
        cachedSupport = result
        return result
    }

    fun probeAvcDecodersJson(): String = probeDecodersJson()

    fun probeDecodersJson(): String {
        val codecs = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.toList()
        }.getOrDefault(emptyList())

        val arr = JSONArray()
        for (target in targets) {
            val base1080 = MediaFormat.createVideoFormat(target.mime, 1920, 1080)
            val matched = codecs
                .filter { !it.isEncoder && !it.isAlias && target.mime in it.supportedTypes }
                .filter {
                    runCatching {
                        it.getCapabilitiesForType(target.mime).isFormatSupported(base1080)
                    }.getOrDefault(false)
                }
                .sortedWith(
                    compareByDescending<MediaCodecInfo> { it.isHardwareAccelerated }
                        .thenByDescending { supportsLowLatency(it, target.mime) }
                        .thenByDescending { supports4k(it, target.mime) },
                )

            for (info in matched) {
                val (maxW, maxH) = maxSupportedResolution(info, target.mime)
                arr.put(
                    JSONObject()
                        .put("codec", target.id)
                        .put("name", info.name)
                        .put("hardware", info.isHardwareAccelerated)
                        .put("low_latency", supportsLowLatency(info, target.mime))
                        .put("max_width", maxW)
                        .put("max_height", maxH),
                )
            }
        }
        return arr.toString()
    }

    fun probeCodecCandidatesJson(): String {
        val codecs = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.toList()
        }.getOrDefault(emptyList())

        val arr = JSONArray()
        appendCandidatesJson(arr, codecs, encoder = false)
        appendCandidatesJson(arr, codecs, encoder = true)
        return arr.toString()
    }

    private fun appendCandidatesJson(
        arr: JSONArray,
        codecs: List<MediaCodecInfo>,
        encoder: Boolean,
    ) {
        for (target in targets) {
            val base1080 = MediaFormat.createVideoFormat(target.mime, 1920, 1080).apply {
                if (encoder) {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, 8_000_000)
                    setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                }
            }
            val matched = codecs
                .filter { it.isEncoder == encoder && !it.isAlias && target.mime in it.supportedTypes }
                .filter {
                    runCatching {
                        it.getCapabilitiesForType(target.mime).isFormatSupported(base1080)
                    }.getOrDefault(false)
                }
                .sortedWith(
                    compareByDescending<MediaCodecInfo> { it.isHardwareAccelerated }
                        .thenByDescending { supportsLowLatency(it, target.mime) }
                        .thenByDescending { supports4k(it, target.mime) },
                )

            for (info in matched) {
                val (maxW, maxH) = maxSupportedResolution(info, target.mime)
                arr.put(
                    JSONObject()
                        .put("codec", target.id)
                        .put("name", info.name)
                        .put("hardware", info.isHardwareAccelerated)
                        .put("low_latency", supportsLowLatency(info, target.mime))
                        .put("max_width", maxW)
                        .put("max_height", maxH)
                        .put("encoder", encoder),
                )
            }
        }
    }

    private fun supportsLowLatency(info: MediaCodecInfo, mime: String): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        return runCatching {
            info.getCapabilitiesForType(mime)
                .isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)
        }.getOrDefault(false)
    }

    private fun supports4k(info: MediaCodecInfo, mime: String): Boolean {
        val fmt4k = MediaFormat.createVideoFormat(mime, 3840, 2160)
        return runCatching {
            info.getCapabilitiesForType(mime).isFormatSupported(fmt4k)
        }.getOrDefault(false)
    }

    private fun maxSupportedResolution(info: MediaCodecInfo, mime: String): Pair<Int, Int> {
        return runCatching {
            val vc = info.getCapabilitiesForType(mime).videoCapabilities ?: return 3840 to 2160
            vc.supportedWidths.upper.coerceAtLeast(1920) to vc.supportedHeights.upper.coerceAtLeast(1080)
        }.getOrDefault(3840 to 2160)
    }
}
