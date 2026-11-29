package com.rabbitcontrol.android.core.nativebridge

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
}
