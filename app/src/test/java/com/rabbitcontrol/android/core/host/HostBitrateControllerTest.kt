package com.rabbitcontrol.android.core.host

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostBitrateControllerTest {

    @Test
    fun peakOvershootAbove135CeilingClampsDownAndRecoversUnder105Ceiling() {
        val ctrl = HostBitrateController()
        val initial = ctrl.reset(ceilingBps = 14_000_000, fps = 60, nowMs = 1_000L)
        assertEquals(14_000_000, initial)

        // Window 1 (500ms, 30 frames = 60fps so VFR scaling stays at 1.0x):
        // emit ~22 Mbps (> 1.35 * 14M = 18.9M) -> 1_375_000 bytes over 30 frames (~45_833 B/frame).
        var clamped: Int? = null
        for (i in 1..29) {
            val r = ctrl.onEncodedFrame(sizeBytes = 45_833, isKeyframe = false, nowMs = 1_000L + (i * 16L))
            if (r != null) clamped = r
        }
        val endW1 = ctrl.onEncodedFrame(sizeBytes = 45_843, isKeyframe = false, nowMs = 1_500L)
        if (endW1 != null) clamped = endW1
        assertEquals(14_000_000, ctrl.effectiveCeilingBps)
        assertNotNull(clamped)
        assertTrue("Expected clamped bitrate < ceiling, got $clamped", clamped!! < 14_000_000)
        assertTrue("Expected clamped bitrate >= 55% floor", clamped >= (14_000_000 * 0.55).toInt())

        // Window 2 (500ms, 30 frames = 60fps):
        // bitrate settles below 1.05x ceiling (~12 Mbps -> 750_000 bytes = 25_000 B/frame).
        var recovered: Int? = null
        for (i in 1..29) {
            val r = ctrl.onEncodedFrame(sizeBytes = 25_000, isKeyframe = false, nowMs = 1_500L + (i * 16L))
            if (r != null) recovered = r
        }
        val endW2 = ctrl.onEncodedFrame(sizeBytes = 25_000, isKeyframe = false, nowMs = 2_000L)
        if (endW2 != null) recovered = endW2
        assertNotNull(recovered)
        assertTrue("Expected recovery above clamped $clamped, got $recovered", recovered!! > clamped)
        assertTrue("Expected recovery <= ceiling, got $recovered", recovered <= 14_000_000)
    }

    @Test
    fun staticIdleAndLowMotionStepDownThenWakeOnMotionBurstNotIdr() {
        val ctrl = HostBitrateController()
        ctrl.reset(ceilingBps = 10_000_000, fps = 60, nowMs = 10_000L)

        // Two consecutive low-motion windows (30 frames/window at tiny size < 20% of ceiling)
        for (i in 1..29) {
            assertNull(ctrl.onEncodedFrame(sizeBytes = 1_600, isKeyframe = false, nowMs = 10_000L + i * 16L))
        }
        ctrl.onEncodedFrame(sizeBytes = 1_600, isKeyframe = false, nowMs = 10_500L)

        var steppedDown: Int? = null
        for (i in 1..29) {
            val r = ctrl.onEncodedFrame(sizeBytes = 1_600, isKeyframe = false, nowMs = 10_500L + i * 16L)
            if (r != null) steppedDown = r
        }
        val endW2 = ctrl.onEncodedFrame(sizeBytes = 1_600, isKeyframe = false, nowMs = 11_000L)
        if (endW2 != null) steppedDown = endW2
        assertEquals(2_500_000, steppedDown)

        // Further idle ticks remain stable at floor (2.5M)
        assertNull(ctrl.onIdleTick(nowMs = 12_500L))

        // Keyframe alone must NEVER spike bitrate back to ceiling
        assertNull(ctrl.onEncodedFrame(sizeBytes = 90_000, isKeyframe = true, nowMs = 12_550L))
        assertEquals(2_500_000, ctrl.appliedBps)

        // Single isolated sparse P-frame burst must NOT immediately spike bitrate either
        assertNull(ctrl.onEncodedFrame(sizeBytes = 25_000, isKeyframe = false, nowMs = 12_600L))
        assertEquals(2_500_000, ctrl.appliedBps)

        // 3 consecutive rapid burst P-frames wake back to full ceiling
        assertNull(ctrl.onEncodedFrame(sizeBytes = 25_000, isKeyframe = false, nowMs = 12_620L))
        val woke = ctrl.onEncodedFrame(sizeBytes = 25_000, isKeyframe = false, nowMs = 12_640L)
        assertEquals(10_000_000, woke)

        // Idle timeout (>= 1000ms without frames) steps down directly
        assertNull(ctrl.onIdleTick(nowMs = 13_600L))
        val idleDown = ctrl.onIdleTick(nowMs = 13_700L)
        assertEquals(2_500_000, idleDown)

        // IDR is decoder recovery, not motion evidence: it must not restore the ceiling or
        // create a bandwidth spike.
        assertNull(ctrl.onIdrRequested(nowMs = 13_800L))
        assertEquals(2_500_000, ctrl.appliedBps)
    }

    @Test
    fun sparseVfrFrameRateScalesEffectiveCeilingAndClampsCbrBloat() {
        val ctrl = HostBitrateController()
        ctrl.reset(ceilingBps = 20_000_000, fps = 60, nowMs = 1_000L)

        // 5 frames over 500ms = 10fps (< 70% of 60fps target), so effective ceiling scales down to 25% (5M).
        // Each sparse frame is huge (200_000 bytes => 5 * 200_000 * 8 * 2 = 16 Mbps > 1.35 * 5M).
        for (i in 1..4) {
            assertNull(ctrl.onEncodedFrame(sizeBytes = 200_000, isKeyframe = false, nowMs = 1_000L + i * 100L))
        }
        val clamped = ctrl.onEncodedFrame(sizeBytes = 200_000, isKeyframe = false, nowMs = 1_500L)
        assertEquals(5_000_000, ctrl.effectiveCeilingBps)
        assertNotNull(clamped)
        assertTrue("Expected VFR-clamped bitrate <= 5M, got $clamped", clamped!! <= 5_000_000)
        assertTrue("Expected clamped floor >= 55% of 5M (2.75M), got $clamped", clamped >= 2_750_000)
    }

    @Test
    fun setCeilingClampsWithinHardwareEncoderBounds() {
        val ctrl = HostBitrateController()
        assertEquals(500_000, ctrl.reset(ceilingBps = 100_000, fps = 60, nowMs = 0L))
        assertEquals(60_000_000, ctrl.setCeiling(150_000_000, nowMs = 100L))
        assertNull(ctrl.setCeiling(120_000_000, nowMs = 200L))
    }
}
