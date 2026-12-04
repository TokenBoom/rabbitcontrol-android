package com.rabbitcontrol.android.core.host

import kotlin.math.roundToInt

internal data class HostEncoderCapabilities(
    val encoderName: String?,
    val isHardware: Boolean,
    val supportsVbr: Boolean,
    val supportsCbr: Boolean,
    val supportsLowLatency: Boolean,
)

internal data class HostEncoderProfile(
    val tierName: String,
    val bitrateMode: Int?,
    val iFrameIntervalSec: Int,
    val setOperatingRate: Boolean,
    val setMaxBFramesZero: Boolean,
    val setLowLatency: Boolean,
    val setQpFloor: Boolean,
    val setPriorityRealtime: Boolean,
    val setColorMetadata: Boolean = false,
)

internal object HostEncoderConfig {
    /** Matches `MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR`. */
    const val MODE_VBR = 1

    /** Matches `MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR`. */
    const val MODE_CBR = 2

    const val LONG_GOP_INTERVAL_SEC = 60
    const val COMPAT_GOP_INTERVAL_SEC = 30
    const val FALLBACK_GOP_INTERVAL_SEC = 10

    const val QP_MIN = 18
    const val QP_I_MIN = 16
    const val QP_P_MIN = 20

    const val DEFAULT_MAX_STREAM_LONG_EDGE = 1920
}

internal fun buildHostEncoderFallbackPlan(
    caps: HostEncoderCapabilities,
    sdkInt: Int,
): List<HostEncoderProfile> {
    val raw = buildList {
        if (caps.supportsVbr) {
            add(
                HostEncoderProfile(
                    tierName = "vbr-full",
                    bitrateMode = HostEncoderConfig.MODE_VBR,
                    iFrameIntervalSec = HostEncoderConfig.LONG_GOP_INTERVAL_SEC,
                    setOperatingRate = true,
                    setMaxBFramesZero = true,
                    setLowLatency = sdkInt >= 30 && caps.supportsLowLatency,
                    setQpFloor = sdkInt >= 31,
                    setPriorityRealtime = true,
                    setColorMetadata = true,
                ),
            )
            add(
                HostEncoderProfile(
                    tierName = "vbr-long-gop",
                    bitrateMode = HostEncoderConfig.MODE_VBR,
                    iFrameIntervalSec = HostEncoderConfig.LONG_GOP_INTERVAL_SEC,
                    setOperatingRate = false,
                    setMaxBFramesZero = true,
                    setLowLatency = false,
                    setQpFloor = false,
                    setPriorityRealtime = true,
                    setColorMetadata = true,
                ),
            )
            add(
                HostEncoderProfile(
                    tierName = "vbr-compat",
                    bitrateMode = HostEncoderConfig.MODE_VBR,
                    iFrameIntervalSec = HostEncoderConfig.COMPAT_GOP_INTERVAL_SEC,
                    setOperatingRate = false,
                    setMaxBFramesZero = false,
                    setLowLatency = false,
                    setQpFloor = false,
                    setPriorityRealtime = false,
                    setColorMetadata = false,
                ),
            )
        }
        if (caps.supportsCbr) {
            add(
                HostEncoderProfile(
                    tierName = "cbr-long-gop",
                    bitrateMode = HostEncoderConfig.MODE_CBR,
                    iFrameIntervalSec = HostEncoderConfig.COMPAT_GOP_INTERVAL_SEC,
                    setOperatingRate = false,
                    setMaxBFramesZero = true,
                    setLowLatency = sdkInt >= 30 && caps.supportsLowLatency,
                    setQpFloor = false,
                    setPriorityRealtime = true,
                    setColorMetadata = true,
                ),
            )
        }
        add(
            HostEncoderProfile(
                tierName = "minimal-safe",
                bitrateMode = null,
                iFrameIntervalSec = HostEncoderConfig.FALLBACK_GOP_INTERVAL_SEC,
                setOperatingRate = false,
                setMaxBFramesZero = false,
                setLowLatency = false,
                setQpFloor = false,
                setPriorityRealtime = false,
                setColorMetadata = false,
            ),
        )
    }

    val seen = LinkedHashSet<List<Any?>>()
    return raw.filter { p ->
        val key = listOf(
            p.bitrateMode,
            p.iFrameIntervalSec,
            p.setOperatingRate,
            p.setMaxBFramesZero,
            p.setLowLatency,
            p.setQpFloor,
            p.setPriorityRealtime,
            p.setColorMetadata,
        )
        seen.add(key)
    }
}

internal fun capHostStreamResolution(
    width: Int,
    height: Int,
    maxLongEdge: Int = HostEncoderConfig.DEFAULT_MAX_STREAM_LONG_EDGE,
): Pair<Int, Int> {
    val evenW = (width.coerceAtLeast(2)) and 1.inv()
    val evenH = (height.coerceAtLeast(2)) and 1.inv()
    val safeMaxEdge = (maxLongEdge.coerceAtLeast(2)) and 1.inv()
    val longEdge = maxOf(evenW, evenH)
    if (longEdge <= safeMaxEdge) {
        return evenW to evenH
    }
    val scale = safeMaxEdge.toDouble() / longEdge.toDouble()
    val outW = if (evenW >= evenH) {
        safeMaxEdge
    } else {
        (((evenW * scale) / 2.0).roundToInt() * 2).coerceAtLeast(2)
    }
    val outH = if (evenH > evenW) {
        safeMaxEdge
    } else {
        (((evenH * scale) / 2.0).roundToInt() * 2).coerceAtLeast(2)
    }
    return outW to outH
}
