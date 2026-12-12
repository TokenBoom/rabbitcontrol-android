package com.rabbitcontrol.android.core.nativebridge

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareCodecProbeTest {

    private val codecIds = listOf("h264", "hevc", "av1")

    private val mixedEntries = listOf(
        // Software H.264 decoder
        ProbedCodecEntry(
            codec = "h264",
            name = "c2.android.avc.decoder",
            isEncoder = false,
            isAlias = false,
            hardware = false,
            lowLatency = false,
            supports1080p = true,
            supports4k = false,
            maxWidth = 1920,
            maxHeight = 1080,
        ),
        // Hardware low-latency 4K H.264 decoder
        ProbedCodecEntry(
            codec = "h264",
            name = "c2.qti.avc.decoder.low_latency",
            isEncoder = false,
            isAlias = false,
            hardware = true,
            lowLatency = true,
            supports1080p = true,
            supports4k = true,
            maxWidth = 4096,
            maxHeight = 2160,
        ),
        // Hardware non-low-latency H.264 decoder
        ProbedCodecEntry(
            codec = "h264",
            name = "c2.qti.avc.decoder",
            isEncoder = false,
            isAlias = false,
            hardware = true,
            lowLatency = false,
            supports1080p = true,
            supports4k = true,
            maxWidth = 4096,
            maxHeight = 2160,
        ),
        // Alias entry should be excluded
        ProbedCodecEntry(
            codec = "h264",
            name = "OMX.qcom.video.decoder.avc",
            isEncoder = false,
            isAlias = true,
            hardware = true,
            lowLatency = true,
            supports1080p = true,
            supports4k = true,
            maxWidth = 4096,
            maxHeight = 2160,
        ),
        // 8K HEVC hardware encoder (must not pollute decoder capabilities)
        ProbedCodecEntry(
            codec = "hevc",
            name = "c2.qti.hevc.encoder",
            supportsVbr = false,
            isEncoder = true,
            isAlias = false,
            hardware = true,
            lowLatency = true,
            supports1080p = true,
            supports4k = true,
            maxWidth = 7680,
            maxHeight = 4320,
        ),
        // Hardware HEVC decoder capped at 4K
        ProbedCodecEntry(
            codec = "hevc",
            name = "c2.qti.hevc.decoder",
            isEncoder = false,
            isAlias = false,
            hardware = true,
            lowLatency = true,
            supports1080p = true,
            supports4k = true,
            maxWidth = 3840,
            maxHeight = 2160,
        ),
        // Encoder-only AV1 hardware codec (no AV1 decoder on this SoC)
        ProbedCodecEntry(
            codec = "av1",
            name = "c2.vendor.av1.encoder",
            isEncoder = true,
            isAlias = false,
            hardware = true,
            lowLatency = false,
            supports1080p = true,
            supports4k = true,
            maxWidth = 7680,
            maxHeight = 4320,
        ),
        // Sub-1080p decoder should be excluded
        ProbedCodecEntry(
            codec = "av1",
            name = "c2.android.av1.decoder.sd",
            isEncoder = false,
            isAlias = false,
            hardware = false,
            lowLatency = false,
            supports1080p = false,
            supports4k = false,
            maxWidth = 1280,
            maxHeight = 720,
        ),
    )

    @Test
    fun computeLocalCodecSupportExcludesEncodersAliasesAndSub1080p() {
        val support = HardwareCodecProbe.computeLocalCodecSupport(mixedEntries, codecIds)

        assertEquals(LocalCodecSupport(hasHardware = true, hasSoftware = true), support["h264"])
        assertEquals(LocalCodecSupport(hasHardware = true, hasSoftware = false), support["hevc"])
        // Encoder-only AV1 and sub-1080p AV1 decoder must not be reported as supported decoders
        assertEquals(LocalCodecSupport(hasHardware = false, hasSoftware = false), support["av1"])
    }

    @Test
    fun decoderOnlyJsonFiltersOutEncodersAndExplicitlySetsEncoderFalse() {
        val raw = HardwareCodecProbe.buildCodecCandidatesJson(
            entries = mixedEntries,
            codecIds = codecIds,
            includeEncoders = false,
        )
        val arr = JSONArray(raw)
        assertEquals(4, arr.length())

        val names = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            assertTrue("Expected explicit 'encoder' key on item $i", obj.has("encoder"))
            assertFalse("Decoder-only JSON must never contain encoder=true", obj.getBoolean("encoder"))
            names += obj.getString("name")
        }

        assertEquals(
            listOf(
                "c2.qti.avc.decoder.low_latency",
                "c2.qti.avc.decoder",
                "c2.android.avc.decoder",
                "c2.qti.hevc.decoder",
            ),
            names,
        )
    }

    @Test
    fun combinedCandidatesJsonSeparatesDecodersAndEncodersWithExplicitFlags() {
        val raw = HardwareCodecProbe.buildCodecCandidatesJson(
            entries = mixedEntries,
            codecIds = codecIds,
            includeEncoders = true,
        )
        val arr = JSONArray(raw)
        assertEquals(6, arr.length())

        val decoders = mutableListOf<String>()
        val encoders = mutableListOf<String>()
        var seenEncoder = false
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            assertTrue("Expected explicit 'encoder' key on item $i", obj.has("encoder"))
            val isEncoder = obj.getBoolean("encoder")
            if (isEncoder) {
                assertEquals(obj.getString("codec") != "hevc", obj.getBoolean("supports_vbr"))
                assertTrue(obj.getBoolean("supports_cbr"))
                seenEncoder = true
                encoders += "${obj.getString("codec")}:${obj.getString("name")}"
            } else {
                assertFalse("Decoders should appear before encoders", seenEncoder)
                decoders += "${obj.getString("codec")}:${obj.getString("name")}"
            }
        }

        assertEquals(
            listOf(
                "h264:c2.qti.avc.decoder.low_latency",
                "h264:c2.qti.avc.decoder",
                "h264:c2.android.avc.decoder",
                "hevc:c2.qti.hevc.decoder",
            ),
            decoders,
        )
        assertEquals(
            listOf(
                "hevc:c2.qti.hevc.encoder",
                "av1:c2.vendor.av1.encoder",
            ),
            encoders,
        )
    }
}
