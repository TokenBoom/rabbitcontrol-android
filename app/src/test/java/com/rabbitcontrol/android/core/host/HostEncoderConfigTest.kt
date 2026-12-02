package com.rabbitcontrol.android.core.host

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostEncoderConfigTest {

    @Test
    fun fallbackPlanApi35HardwareVbrStartsLongGopVbrWithLowLatencyAndQpFloor() {
        val caps = HostEncoderCapabilities(
            encoderName = "c2.qti.hevc.encoder",
            isHardware = true,
            supportsVbr = true,
            supportsCbr = true,
            supportsLowLatency = true,
        )
        val plan = buildHostEncoderFallbackPlan(caps, sdkInt = 35)
        assertEquals(listOf("vbr-full", "vbr-long-gop", "vbr-compat", "cbr-long-gop", "minimal-safe"), plan.map { it.tierName })

        val first = plan.first()
        assertEquals(HostEncoderConfig.MODE_VBR, first.bitrateMode)
        assertEquals(60, first.iFrameIntervalSec)
        assertTrue(first.setLowLatency)
        assertTrue(first.setQpFloor)
        assertTrue(first.setOperatingRate)
        assertTrue(first.setMaxBFramesZero)
    }

    @Test
    fun fallbackPlanApi29DisablesLowLatencyAndQpFloor() {
        val caps = HostEncoderCapabilities(
            encoderName = "OMX.qcom.video.encoder.avc",
            isHardware = true,
            supportsVbr = true,
            supportsCbr = false,
            supportsLowLatency = true,
        )
        val plan = buildHostEncoderFallbackPlan(caps, sdkInt = 29)
        assertEquals(listOf("vbr-full", "vbr-long-gop", "vbr-compat", "minimal-safe"), plan.map { it.tierName })

        val first = plan.first()
        assertFalse(first.setLowLatency)
        assertFalse(first.setQpFloor)
    }

    @Test
    fun fallbackPlanCbrOnlyUsesLongGopNever2s() {
        val caps = HostEncoderCapabilities(
            encoderName = "c2.android.avc.encoder",
            isHardware = false,
            supportsVbr = false,
            supportsCbr = true,
            supportsLowLatency = false,
        )
        val plan = buildHostEncoderFallbackPlan(caps, sdkInt = 33)
        assertEquals(listOf("cbr-long-gop", "minimal-safe"), plan.map { it.tierName })
        assertTrue(plan.all { it.iFrameIntervalSec >= 10 })
        assertEquals(30, plan.first().iFrameIntervalSec)
    }

    @Test
    fun capHostStreamResolutionPreservesAspectAndEvenAlignment() {
        assertEquals(862 to 1920, capHostStreamResolution(1200, 2670))
        assertEquals(864 to 1920, capHostStreamResolution(1080, 2400))
        assertEquals(1920 to 1262, capHostStreamResolution(2800, 1840))
        assertEquals(1080 to 1920, capHostStreamResolution(1080, 1920))
    }
}
