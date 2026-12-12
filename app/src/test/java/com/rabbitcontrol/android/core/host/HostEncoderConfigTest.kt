package com.rabbitcontrol.android.core.host

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostEncoderConfigTest {

    @Test
    fun detachRetiresAllOlderSurfacesButPreservesANewerAttachment() {
        assertTrue(shouldDetachHostSurface(1, 2))
        assertTrue(shouldDetachHostSurface(2, 2))
        assertFalse(shouldDetachHostSurface(3, 2))
        assertFalse(shouldDetachHostSurface(0, 2))
    }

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
        assertTrue(first.setColorMetadata)
        assertFalse(plan.first { it.tierName == "vbr-compat" }.setColorMetadata)
        assertFalse(plan.first { it.tierName == "minimal-safe" }.setColorMetadata)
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
        assertTrue(first.setColorMetadata)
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
        assertTrue(plan.first().setColorMetadata)
        assertFalse(plan.last().setColorMetadata)
    }

    @Test
    fun containsCompleteParameterSetsRequiresAllRequiredNals() {
        val h264SpsOnly = byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0, 0, 0, 1, 0x65, 0x88.toByte())
        val h264SpsAndPps = byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0, 0, 1, 0x68, 0xCE.toByte(), 0, 0, 0, 1, 0x65)
        assertFalse(containsCompleteParameterSets(h264SpsOnly, hevc = false))
        assertTrue(containsCompleteParameterSets(h264SpsAndPps, hevc = false))

        // HEVC NAL types: VPS=32 (0x40), SPS=33 (0x42), PPS=34 (0x44), IDR=19 (0x26)
        val hevcMissingPps = byteArrayOf(0, 0, 0, 1, 0x40, 0x01, 0, 0, 0, 1, 0x42, 0x01, 0, 0, 0, 1, 0x26, 0x01)
        val hevcComplete = byteArrayOf(
            0, 0, 0, 1, 0x40, 0x01,
            0, 0, 1, 0x42, 0x01,
            0, 0, 0, 1, 0x44, 0x01,
            0, 0, 0, 1, 0x26, 0x01,
        )
        assertFalse(containsCompleteParameterSets(hevcMissingPps, hevc = true))
        assertTrue(containsCompleteParameterSets(hevcComplete, hevc = true))
    }

    @Test
    fun capHostStreamResolutionPreservesAspectAndEvenAlignment() {
        assertEquals(862 to 1920, capHostStreamResolution(1200, 2670))
        assertEquals(864 to 1920, capHostStreamResolution(1080, 2400))
        assertEquals(1920 to 1262, capHostStreamResolution(2800, 1840))
        assertEquals(1080 to 1920, capHostStreamResolution(1080, 1920))
    }
}
