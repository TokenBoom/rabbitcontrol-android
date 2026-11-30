package com.rabbitcontrol.android.core.host

/**
 * Pure-Kotlin closed-loop rate controller for [HostScreenEncoder].
 *
 * Aligns with `rabbitcontrol-core v0.2.14+` pacing expectations:
 * - Converges peak encoder overshoot (> 1.35x target ceiling) back within budget.
 * - Steps bitrate down during static / low-motion windows or idle frames to save bandwidth.
 * - Restores target ceiling on real motion bursts, without turning every IDR into a rate spike.
 */
internal class HostBitrateController {
    companion object {
        const val MIN_BITRATE_BPS = 500_000
        const val MAX_BITRATE_BPS = 60_000_000
        const val PEAK_CEILING_RATIO = 1.35
        const val RECOVERY_CEILING_RATIO = 1.05
        const val LOW_MOTION_TRIGGER_RATIO = 0.20
        const val MOTION_WAKE_RATIO = 0.35
        const val LOW_MOTION_TARGET_RATIO = 0.40
        const val PEAK_CLAMP_FLOOR_RATIO = 0.55
        const val WINDOW_MS = 500L
        const val IDLE_TIMEOUT_MS = 1000L

        fun clampCeiling(bps: Int): Int = bps.coerceIn(MIN_BITRATE_BPS, MAX_BITRATE_BPS)
    }

    var ceilingBps: Int = MIN_BITRATE_BPS
        private set

    var appliedBps: Int = MIN_BITRATE_BPS
        private set

    private var fps: Int = 60
    private var windowStartMs: Long = 0L
    private var hasWindow: Boolean = false
    private var windowBytes: Long = 0L
    private var windowFrames: Int = 0
    private var lastFrameMs: Long = 0L
    private var hasLastFrame: Boolean = false
    private var consecutiveLowMotionWindows: Int = 0
    private var peakThrottled: Boolean = false

    fun reset(ceilingBps: Int, fps: Int, nowMs: Long): Int {
        val clamped = clampCeiling(ceilingBps)
        this.ceilingBps = clamped
        this.appliedBps = clamped
        this.fps = fps.coerceIn(10, 120)
        resetWindow(nowMs)
        hasLastFrame = false
        lastFrameMs = 0L
        consecutiveLowMotionWindows = 0
        peakThrottled = false
        return appliedBps
    }

    fun setCeiling(newCeilingBps: Int, nowMs: Long): Int? {
        val clamped = clampCeiling(newCeilingBps)
        ceilingBps = clamped
        peakThrottled = false
        consecutiveLowMotionWindows = 0
        resetWindow(nowMs)
        return if (clamped != appliedBps) {
            appliedBps = clamped
            clamped
        } else {
            null
        }
    }

    fun onIdrRequested(nowMs: Long): Int? {
        // An IDR is a decoder-recovery event, not evidence of sustained motion. Restoring the
        // full ceiling here used to turn every requested keyframe into a bandwidth spike.
        consecutiveLowMotionWindows = 0
        return null
    }

    fun onIdleTick(nowMs: Long): Int? {
        if (!hasLastFrame || nowMs - lastFrameMs < IDLE_TIMEOUT_MS || peakThrottled) {
            return null
        }
        val floor = lowMotionFloorBps(ceilingBps)
        if (appliedBps <= floor) {
            return null
        }
        val threshold = hysteresisStep(appliedBps)
        if (appliedBps - floor >= threshold) {
            appliedBps = floor
            resetWindow(nowMs)
            return appliedBps
        }
        return null
    }

    fun onEncodedFrame(sizeBytes: Int, isKeyframe: Boolean, nowMs: Long): Int? {
        if (sizeBytes < 0) return null
        lastFrameMs = nowMs
        hasLastFrame = true

        if (!hasWindow) {
            resetWindow(nowMs)
        }
        windowBytes += sizeBytes.toLong()
        windowFrames += 1

        val singleFrameBurstThreshold = (ceilingBps.toLong() / (fps.coerceAtLeast(10) * 8L)) * 3L / 4L
        if (!peakThrottled &&
            appliedBps < ceilingBps &&
            (!isKeyframe && sizeBytes.toLong() >= singleFrameBurstThreshold)
        ) {
            consecutiveLowMotionWindows = 0
            appliedBps = ceilingBps
            resetWindow(nowMs)
            return appliedBps
        }

        val elapsedMs = nowMs - windowStartMs
        if (elapsedMs < WINDOW_MS) {
            return null
        }

        val observedBps = (windowBytes * 8_000L) / elapsedMs.coerceAtLeast(1L)
        resetWindow(nowMs)

        val peakLimitBps = (ceilingBps * PEAK_CEILING_RATIO).toLong()
        val recoveryLimitBps = (ceilingBps * RECOVERY_CEILING_RATIO).toLong()
        val lowMotionLimitBps = (ceilingBps * LOW_MOTION_TRIGGER_RATIO).toLong()
        val wakeLimitBps = (ceilingBps * MOTION_WAKE_RATIO).toLong()

        return when {
            observedBps > peakLimitBps -> {
                peakThrottled = true
                consecutiveLowMotionWindows = 0
                val minFloor = (ceilingBps * PEAK_CLAMP_FLOOR_RATIO).toInt().coerceAtLeast(MIN_BITRATE_BPS)
                val scaled = ((ceilingBps.toDouble() * ceilingBps.toDouble()) / observedBps.toDouble())
                    .toInt()
                    .coerceIn(minFloor.coerceAtMost(ceilingBps), ceilingBps)
                val shouldEmit = if (appliedBps == ceilingBps) {
                    scaled < appliedBps
                } else {
                    scaled < appliedBps && (appliedBps - scaled) >= hysteresisStep(appliedBps)
                }
                if (shouldEmit) {
                    appliedBps = scaled
                    appliedBps
                } else {
                    null
                }
            }
            peakThrottled && observedBps <= recoveryLimitBps -> {
                peakThrottled = false
                if (appliedBps < ceilingBps) {
                    val stepUp = maxOf(500_000, (ceilingBps - appliedBps) / 2)
                    val nextBps = minOf(ceilingBps, appliedBps + stepUp)
                    if (nextBps != appliedBps) {
                        appliedBps = nextBps
                        appliedBps
                    } else {
                        null
                    }
                } else {
                    null
                }
            }
            !peakThrottled && observedBps < lowMotionLimitBps -> {
                consecutiveLowMotionWindows += 1
                if (consecutiveLowMotionWindows >= 2) {
                    val floor = lowMotionFloorBps(ceilingBps)
                    if (floor < appliedBps && (appliedBps - floor) >= hysteresisStep(appliedBps)) {
                        appliedBps = floor
                        appliedBps
                    } else {
                        null
                    }
                } else {
                    null
                }
            }
            !peakThrottled && observedBps >= wakeLimitBps -> {
                consecutiveLowMotionWindows = 0
                if (appliedBps < ceilingBps) {
                    appliedBps = ceilingBps
                    appliedBps
                } else {
                    null
                }
            }
            else -> null
        }
    }

    private fun resetWindow(nowMs: Long) {
        windowStartMs = nowMs
        hasWindow = true
        windowBytes = 0L
        windowFrames = 0
    }

    private fun lowMotionFloorBps(ceiling: Int): Int {
        val ratioFloor = (ceiling * LOW_MOTION_TARGET_RATIO).toInt()
        val baselineMin = minOf(ceiling, 1_000_000)
        return maxOf(baselineMin, ratioFloor).coerceIn(MIN_BITRATE_BPS.coerceAtMost(ceiling), ceiling)
    }

    private fun hysteresisStep(current: Int): Int = maxOf(250_000, current / 10)
}
