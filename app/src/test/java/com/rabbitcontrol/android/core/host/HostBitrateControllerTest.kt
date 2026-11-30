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

        // Window 1 (500ms): emit ~22 Mbps (> 1.35 * 14M = 18.9M)
        // 22_000_000 bps * 0.5s / 8 = 1_375_000 bytes
        assertNull(ctrl.onEncodedFrame(sizeBytes = 687_500, isKeyframe = false, nowMs = 1_250L))
        val clamped = ctrl.onEncodedFrame(sizeBytes = 687_500, isKeyframe = false, nowMs = 1_500L)
        assertNotNull(clamped)
        assertTrue("Expected clamped bitrate < ceiling, got $clamped", clamped!! < 14_000_000)
        assertTrue("Expected clamped bitrate >= 55% floor", clamped >= (14_000_000 * 0.55).toInt())

        // Window 2 (500ms): bitrate settles below 1.05x ceiling (~12 Mbps -> 750_000 bytes)
        assertNull(ctrl.onEncodedFrame(sizeBytes = 375_000, isKeyframe = false, nowMs = 1_750L))
        val recovered = ctrl.onEncodedFrame(sizeBytes = 375_000, isKeyframe = false, nowMs = 2_000L)
        assertNotNull(recovered)
        assertTrue("Expected recovery above clamped $clamped, got $recovered", recovered!! > clamped)
        assertTrue("Expected recovery <= ceiling, got $recovered", recovered <= 14_000_000)
    }

    @Test
    fun staticIdleAndLowMotionStepDownThenWakeOnMotionOrIdr() {
        val ctrl = HostBitrateController()
        ctrl.reset(ceilingBps = 10_000_000, fps = 60, nowMs = 10_000L)

        // Two consecutive low-motion windows (< 20% of 10M = 2M -> 125_000 bytes per 500ms)
        assertNull(ctrl.onEncodedFrame(sizeBytes = 50_000, isKeyframe = false, nowMs = 10_500L))
        val steppedDown = ctrl.onEncodedFrame(sizeBytes = 50_000, isKeyframe = false, nowMs = 11_000L)
        assertEquals(4_000_000, steppedDown)

        // Further idle ticks remain stable at floor (4M)
        assertNull(ctrl.onIdleTick(nowMs = 12_500L))

        // Large motion frame wakes immediately back to ceiling
        val woke = ctrl.onEncodedFrame(sizeBytes = 25_000, isKeyframe = false, nowMs = 12_600L)
        assertEquals(10_000_000, woke)

        // Idle timeout (>= 1000ms without frames) steps down directly
        assertNull(ctrl.onIdleTick(nowMs = 13_500L))
        val idleDown = ctrl.onIdleTick(nowMs = 13_600L)
        assertEquals(4_000_000, idleDown)

        // IDR is decoder recovery, not motion evidence: it must not restore the ceiling or
        // create a bandwidth spike.
        assertNull(ctrl.onIdrRequested(nowMs = 13_700L))
        assertEquals(4_000_000, ctrl.appliedBps)
    }

    @Test
    fun setCeilingClampsWithinHardwareEncoderBounds() {
        val ctrl = HostBitrateController()
        assertEquals(500_000, ctrl.reset(ceilingBps = 100_000, fps = 60, nowMs = 0L))
        assertEquals(60_000_000, ctrl.setCeiling(150_000_000, nowMs = 100L))
        assertNull(ctrl.setCeiling(120_000_000, nowMs = 200L))
    }
}
