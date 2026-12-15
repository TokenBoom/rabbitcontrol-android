package com.rabbitcontrol.android.core.nativebridge

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlignedModelsParsingTest {
    @Test
    fun parsesTerminalLockStateAndUnlockResult() {
        val lockJson = JSONObject()
            .put("required", true)
            .put("unlocked", false)
            .put("username", "alice")
            .put("retry_after_secs", 12)
        val lock = parseTerminalLockState(lockJson)
        assertTrue(lock.required)
        assertFalse(lock.unlocked)
        assertEquals("alice", lock.username)
        assertEquals(12, lock.retryAfterSecs)

        val unlockJson = JSONObject()
            .put("ok", false)
            .put("error", "Authentication failed")
            .put("retry_after_secs", 5)
        val res = parseTerminalUnlockResult(unlockJson)
        assertFalse(res.ok)
        assertEquals("Authentication failed", res.error)
        assertEquals(5, res.retryAfterSecs)
    }

    @Test
    fun parsesHostVersionRemoteUpdateProgressAndCertStatus() {
        val hv = parseRemoteHostVersion(
            JSONObject()
                .put("version", "0.3.0")
                .put("arch", "arm64")
                .put("os", "macos")
                .put("updateCapable", true)
                .put("isOwnerSession", true)
                .put("serviceInstalled", false),
        )
        assertNotNull(hv)
        assertEquals("0.3.0", hv!!.version)
        assertTrue(hv.isOwnerSession)
        assertTrue(hv.updateCapable)

        val prog = parseRemoteUpdateProgress(
            JSONObject()
                .put("stage", "downloading")
                .put("progressPct", 42)
                .put("downloadedBytes", 1024L)
                .put("totalBytes", 2048L)
                .put("targetVersion", "0.3.1")
                .put("message", "Downloading"),
        )
        assertNotNull(prog)
        assertEquals("downloading", prog!!.stage)
        assertEquals(42, prog.progressPct)

        val cert = parseDeviceCertStatus(
            JSONObject()
                .put("valid", true)
                .put("serialHex", "abcd")
                .put("fingerprintSha256", "deadbeef")
                .put("expiresAtUnixSec", 1800000000L)
                .put("needsRenewal", false),
        )
        assertTrue(cert.valid)
        assertEquals("abcd", cert.serialHex)
        assertEquals("deadbeef", cert.fingerprintSha256)
        assertFalse(cert.needsRenewal)
    }

    @Test
    fun displayConfigMatchesLogicalHidpiPresetsSeparatelyFromPhysicalStream() {
        val hidpiPreset = DisplayPresetModel(1512, 982, "1512 × 982 (HiDPI)", isNative = true, isHidpi = true)
        val loDpiPreset = DisplayPresetModel(1512, 982, "1512 × 982", isNative = false, isHidpi = false)
        val altPreset = DisplayPresetModel(1920, 1200, "1920 × 1200", isNative = false, isHidpi = false)
        val dc = DisplayConfigModel(
            width = 3024,
            height = 1964,
            fps = 60,
            nativeWidth = 1512,
            nativeHeight = 982,
            maxFps = 120,
            presets = listOf(altPreset, hidpiPreset, loDpiPreset),
            displayWidth = 1512,
            displayHeight = 982,
            displayHidpi = true,
        )

        assertEquals(1512, dc.activeLogicalWidth())
        assertEquals(982, dc.activeLogicalHeight())
        assertTrue(dc.isPresetActive(hidpiPreset))
        assertFalse(dc.isPresetActive(loDpiPreset))
        assertFalse(dc.isPresetActive(altPreset))
        assertEquals("1512×982 HiDPI (3024×1964)", dc.formattedResolutionLabel())

        val legacyDc = DisplayConfigModel(
            width = 1920,
            height = 1200,
            fps = 60,
            nativeWidth = 1920,
            nativeHeight = 1200,
            maxFps = 120,
            presets = listOf(altPreset, hidpiPreset),
        )
        assertEquals(1920, legacyDc.activeLogicalWidth())
        assertEquals(1200, legacyDc.activeLogicalHeight())
        assertTrue(legacyDc.isPresetActive(altPreset))
        assertEquals("1920×1200", legacyDc.formattedResolutionLabel())
    }

    @Test
    fun recommendedAutoBitrateMatchesV0215TiersAndHudLabelFallback() {
        assertEquals(10_000_000, recommendedAutoBitrateBps(1920, 1080, 60)) // 124M px/s
        assertEquals(14_000_000, recommendedAutoBitrateBps(1920, 1200, 90)) // 207M px/s
        assertEquals(16_000_000, recommendedAutoBitrateBps(3024, 1964, 60)) // 356M px/s
        assertEquals(24_000_000, recommendedAutoBitrateBps(3840, 2160, 60)) // 497M px/s
        assertEquals(36_000_000, recommendedAutoBitrateBps(3840, 2160, 120)) // 995M px/s

        assertEquals(30_000_000, STILL_REFINE_DEFAULT_OFF_BITRATE_BPS)
        assertTrue(defaultStillRefinementForBitrate(10_000_000))
        assertTrue(defaultStillRefinementForBitrate(29_999_999))
        assertFalse(defaultStillRefinementForBitrate(30_000_000))
        assertFalse(defaultStillRefinementForBitrate(36_000_000))

        val hudWithLabel = HudSnapshotModel(
            resolution = "2774x1802",
            displayWidth = 1512,
            displayHeight = 982,
            displayHidpi = true,
            resolutionLabel = "1512×982 HiDPI (2774x1802)",
        )
        assertEquals("1512×982 HiDPI (2774x1802)", hudWithLabel.effectiveResolutionLabel)

        val hudLegacy = HudSnapshotModel(resolution = "1920x1080")
        assertEquals("1920x1080", hudLegacy.effectiveResolutionLabel)
    }

    @Test
    fun parseDisplayConfigHandlesLegacyAndAdaptiveFields() {
        val legacyJson = JSONObject()
            .put("width", 1920)
            .put("height", 1080)
            .put("fps", 60)
            .put("native_width", 1920)
            .put("native_height", 1080)
            .put("max_fps", 120)
        val legacyDc = parseDisplayConfig(legacyJson)
        assertNull(legacyDc.adaptiveReason)
        assertEquals(0, legacyDc.requestedWidth)
        assertEquals(0, legacyDc.requestedHeight)
        assertEquals(0, legacyDc.requestedFps)
        assertNull(legacyDc.adaptiveNoticeKey())
        assertFalse(legacyDc.hasAdaptiveDownscaledStream())
        assertEquals(60, legacyDc.effectiveRequestedFps())

        val fpsOverloadJson = JSONObject()
            .put("width", 2560)
            .put("height", 1440)
            .put("fps", 60)
            .put("native_width", 2560)
            .put("native_height", 1440)
            .put("max_fps", 120)
            .put("adaptive_reason", "encode_overload_fps")
            .put("requested_width", 2560)
            .put("requested_height", 1440)
            .put("requested_fps", 120)
        val fpsOverloadDc = parseDisplayConfig(fpsOverloadJson)
        assertEquals("encode_overload_fps", fpsOverloadDc.adaptiveReason)
        assertEquals(120, fpsOverloadDc.requestedFps)
        assertEquals(120, fpsOverloadDc.effectiveRequestedFps())
        assertEquals("encode_overload_fps|60|2560|1440", fpsOverloadDc.adaptiveNoticeKey())
        assertFalse(fpsOverloadDc.hasAdaptiveDownscaledStream())

        val resOverloadJson = JSONObject()
            .put("width", 1920)
            .put("height", 1080)
            .put("fps", 60)
            .put("native_width", 2560)
            .put("native_height", 1440)
            .put("max_fps", 120)
            .put("adaptive_reason", "encode_overload_res")
            .put("requested_width", 2560)
            .put("requested_height", 1440)
            .put("requested_fps", 60)
            .put(
                "presets",
                JSONArray()
                    .put(JSONObject().put("width", 2560).put("height", 1440).put("label", "2560 × 1440").put("is_native", true).put("is_hidpi", false))
                    .put(JSONObject().put("width", 1920).put("height", 1080).put("label", "1920 × 1080").put("is_native", false).put("is_hidpi", false)),
            )
        val resOverloadDc = parseDisplayConfig(resOverloadJson)
        assertTrue(resOverloadDc.hasAdaptiveDownscaledStream())
        assertEquals(2560, resOverloadDc.activeLogicalWidth())
        assertEquals(1440, resOverloadDc.activeLogicalHeight())
        assertTrue(resOverloadDc.isPresetActive(resOverloadDc.presets[0]))
        assertFalse(resOverloadDc.isPresetActive(resOverloadDc.presets[1]))
        assertEquals("2560×1440", resOverloadDc.formattedResolutionLabel())
    }

    @Test
    fun diagnosticsFieldsAreOptionalAndPreserveSoftwareEncoding() {
        val stream = parseNegotiatedStreamInfo(
            JSONObject().put("local_ip", "192.0.2.10").put("remote_ip", "2001:db8::1"),
        )
        assertEquals("192.0.2.10", stream.localIp)
        assertEquals("2001:db8::1", stream.remoteIp)
        val legacyStream = parseNegotiatedStreamInfo(JSONObject().put("local_ip", JSONObject.NULL))
        assertNull(legacyStream.localIp)
        assertNull(legacyStream.remoteIp)

        val display = parseDisplayConfig(
            JSONObject().put("capture_backend", "SCK").put("encoder_hardware", false),
        )
        assertEquals("SCK", display.captureBackend)
        assertEquals(false, display.encoderHardware)
        assertEquals(true, parseDisplayConfig(JSONObject().put("encoder_hardware", true)).encoderHardware)
        val legacyDisplay = parseDisplayConfig(JSONObject())
        assertNull(legacyDisplay.captureBackend)
        assertNull(legacyDisplay.encoderHardware)
    }

    @Test
    fun buildFpsMenuOptionsRespectsDisplayCapAndNonStandardRefreshRates() {
        val uncapped = buildFpsMenuOptions(currentFps = 60, maxFps = 0)
        assertEquals(listOf(30, 60, 90, 120, 144), uncapped.map { it.fps })
        assertTrue(uncapped.all { it.enabled })
        assertEquals(60, uncapped.first { it.selected }.fps)

        val capped60 = buildFpsMenuOptions(currentFps = 60, maxFps = 60)
        assertEquals(listOf(30, 60), capped60.filter { it.enabled }.map { it.fps })
        assertEquals(listOf(90, 120, 144), capped60.filterNot { it.enabled }.map { it.fps })
        assertEquals(60, capped60.first { it.selected }.fps)

        for (nonStandardCap in listOf(75, 110, 200)) {
            val opts = buildFpsMenuOptions(currentFps = nonStandardCap, maxFps = nonStandardCap)
            assertTrue("cap=$nonStandardCap must appear in FPS options", opts.any { it.fps == nonStandardCap && it.enabled && it.selected })
            assertTrue(opts.filter { it.fps > nonStandardCap }.all { !it.enabled })
            assertTrue(opts.filter { it.fps <= nonStandardCap }.all { it.enabled })
        }

        // Closest enabled option with smaller tie-breaker (45 is equidistant from 30 and 60 -> 30)
        val midAdaptive = buildFpsMenuOptions(currentFps = 45, maxFps = 75)
        assertEquals(30, midAdaptive.first { it.selected }.fps)
    }
}
