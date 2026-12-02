package com.rabbitcontrol.android.core.host

/**
 * Pure-Kotlin closed-loop rate controller for [HostScreenEncoder].
 *
 * Aligns with `rabbitcontrol-core v0.2.14+` and VFR `VirtualDisplay` pacing expectations:
 * - Scales the effective bitrate ceiling proportionally when actual VFR frame rate drops well below target FPS.
 * - Converges peak encoder overshoot (> 1.35x effective ceiling) back within budget.
 * - Steps bitrate down during static / low-motion windows or idle frames to save bandwidth.
 * - Restores target ceiling only on sustained multi-frame motion bursts, never spiking on IDRs or single sparse frames.
 */
internal class HostBitrateController {
    companion object {
        const val MIN_BITRATE_BPS = 500_000
        const val MAX_BITRATE_BPS = 60_000_000
        const val PEAK_CEILING_RATIO = 1.35
        const val RECOVERY_CEILING_RATIO = 1.05
        const val LOW_MOTION_TRIGGER_RATIO = 0.20
        const val MOTION_WAKE_RATIO = 0.35
        const val LOW_MOTION_TARGET_RATIO = 0.25
        const val PEAK_CLAMP_FLOOR_RATIO = 0.55
        const val VFR_LOW_FPS_RATIO = 0.70
        const val VFR_HEADROOM_FACTOR = 1.15
        const val VFR_MIN_SCALE = 0.25
        const val MOTION_WAKE_MIN_FRAMES = 3
        const val WINDOW_MS = 500L
        const val IDLE_TIMEOUT_MS = 1000L

        fun clampCeiling(bps: Int): Int = bps.coerceIn(MIN_BITRATE_BPS, MAX_BITRATE_BPS)
    }

    var ceilingBps: Int = MIN_BITRATE_BPS
        private set

    var effectiveCeilingBps: Int = MIN_BITRATE_BPS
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
    private var consecutiveRapidBurstFrames: Int = 0
    private var peakThrottled: Boolean = false

    fun reset(ceilingBps: Int, fps: Int, nowMs: Long): Int {
        val clamped = clampCeiling(ceilingBps)
        this.ceilingBps = clamped
        this.effectiveCeilingBps = clamped
        this.appliedBps = clamped
        this.fps = fps.coerceIn(10, 120)
        resetWindow(nowMs)
        hasLastFrame = false
        lastFrameMs = 0L
        consecutiveLowMotionWindows = 0
        consecutiveRapidBurstFrames = 0
        peakThrottled = false
        return appliedBps
    }

    fun setCeiling(newCeilingBps: Int, nowMs: Long): Int? {
        val clamped = clampCeiling(newCeilingBps)
        ceilingBps = clamped
        effectiveCeilingBps = clamped
        peakThrottled = false
        consecutiveLowMotionWindows = 0
        consecutiveRapidBurstFrames = 0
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
        consecutiveRapidBurstFrames = 0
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
            effectiveCeilingBps = minOf(effectiveCeilingBps, floor).coerceAtLeast(floor)
            consecutiveRapidBurstFrames = 0
            resetWindow(nowMs)
            return appliedBps
        }
        return null
    }

    fun onEncodedFrame(sizeBytes: Int, isKeyframe: Boolean, nowMs: Long): Int? {
        if (sizeBytes < 0) return null
        val prevFrameMs = if (hasLastFrame) lastFrameMs else nowMs
        val frameGapMs = (nowMs - prevFrameMs).coerceAtLeast(0L)
        lastFrameMs = nowMs
        hasLastFrame = true

        if (!hasWindow) {
            resetWindow(nowMs)
        }
        windowBytes += sizeBytes.toLong()
        windowFrames += 1

        val maxRapidGapMs = maxOf(60L, 2000L / fps.coerceAtLeast(10))
        val singleFrameBurstThreshold = (ceilingBps.toLong() / (fps.coerceAtLeast(10) * 8L)) * 3L / 4L
        if (!isKeyframe && sizeBytes.toLong() >= singleFrameBurstThreshold) {
            consecutiveRapidBurstFrames = if (frameGapMs <= maxRapidGapMs) {
                consecutiveRapidBurstFrames + 1
            } else {
                1
            }
        } else if (!isKeyframe) {
            consecutiveRapidBurstFrames = 0
        }

        if (!peakThrottled &&
            appliedBps < ceilingBps &&
            consecutiveRapidBurstFrames >= MOTION_WAKE_MIN_FRAMES
        ) {
            consecutiveLowMotionWindows = 0
            consecutiveRapidBurstFrames = 0
            effectiveCeilingBps = ceilingBps
            appliedBps = ceilingBps
            resetWindow(nowMs)
            return appliedBps
        }

        val elapsedMs = nowMs - windowStartMs
        if (elapsedMs < WINDOW_MS) {
            return null
        }

        val safeElapsedMs = elapsedMs.coerceAtLeast(1L)
        val observedBps = (windowBytes * 8_000L) / safeElapsedMs
        val actualFps = (windowFrames * 1_000.0) / safeElapsedMs.toDouble()
        val vfrCeiling = computeVfrEffectiveCeiling(actualFps)
        effectiveCeilingBps = vfrCeiling
        resetWindow(nowMs)
        consecutiveRapidBurstFrames = 0

        val peakLimitBps = (vfrCeiling * PEAK_CEILING_RATIO).toLong()
        val recoveryLimitBps = (vfrCeiling * RECOVERY_CEILING_RATIO).toLong()
        val lowMotionLimitBps = (vfrCeiling * LOW_MOTION_TRIGGER_RATIO).toLong()
        val wakeLimitBps = (vfrCeiling * MOTION_WAKE_RATIO).toLong()

        return when {
            observedBps > peakLimitBps -> {
                peakThrottled = true
                consecutiveLowMotionWindows = 0
                val minFloor = (vfrCeiling * PEAK_CLAMP_FLOOR_RATIO).toInt()
                    .coerceAtLeast(minOf(vfrCeiling, MIN_BITRATE_BPS))
                val scaled = ((vfrCeiling.toDouble() * vfrCeiling.toDouble()) / observedBps.toDouble())
                    .toInt()
                    .coerceIn(minFloor.coerceAtMost(vfrCeiling), vfrCeiling)
                val shouldEmit = if (appliedBps == ceilingBps || appliedBps > vfrCeiling) {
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
                when {
                    appliedBps < vfrCeiling -> {
                        val stepUp = maxOf(500_000, (vfrCeiling - appliedBps) / 2)
                        val nextBps = minOf(vfrCeiling, appliedBps + stepUp)
                        if (nextBps != appliedBps) {
                            appliedBps = nextBps
                            appliedBps
                        } else {
                            null
                        }
                    }
                    appliedBps > vfrCeiling && (appliedBps - vfrCeiling) >= hysteresisStep(appliedBps) -> {
                        appliedBps = vfrCeiling
                        appliedBps
                    }
                    else -> null
                }
            }
            !peakThrottled && observedBps < lowMotionLimitBps -> {
                consecutiveLowMotionWindows += 1
                val target = if (consecutiveLowMotionWindows >= 2) {
                    minOf(vfrCeiling, lowMotionFloorBps(ceilingBps))
                } else {
                    vfrCeiling
                }
                if (target < appliedBps && (appliedBps - target) >= hysteresisStep(appliedBps)) {
                    appliedBps = target
                    appliedBps
                } else {
                    null
                }
            }
            !peakThrottled && observedBps >= wakeLimitBps -> {
                consecutiveLowMotionWindows = 0
                when {
                    appliedBps < vfrCeiling -> {
                        appliedBps = vfrCeiling
                        appliedBps
                    }
                    appliedBps > vfrCeiling && (appliedBps - vfrCeiling) >= hysteresisStep(appliedBps) -> {
                        appliedBps = vfrCeiling
                        appliedBps
                    }
                    else -> null
                }
            }
            !peakThrottled && appliedBps > vfrCeiling && (appliedBps - vfrCeiling) >= hysteresisStep(appliedBps) -> {
                appliedBps = vfrCeiling
                appliedBps
            }
            else -> null
        }
    }

    private fun computeVfrEffectiveCeiling(actualFps: Double): Int {
        val floor = lowMotionFloorBps(ceilingBps)
        if (actualFps >= fps * VFR_LOW_FPS_RATIO) {
            return ceilingBps
        }
        val scale = ((actualFps / fps.toDouble()) * VFR_HEADROOM_FACTOR)
            .coerceIn(VFR_MIN_SCALE, 1.0)
        return (ceilingBps * scale).toInt().coerceIn(floor, ceilingBps)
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
