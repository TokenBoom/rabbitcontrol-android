package com.rabbitcontrol.android.core.session

import com.rabbitcontrol.android.core.nativebridge.DEFAULT_AUTO_START_BITRATE_BPS
import com.rabbitcontrol.android.core.nativebridge.DisplayConfigModel
import com.rabbitcontrol.android.core.nativebridge.NegotiatedStreamInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StillRefinementPolicyTest {
    @Test
    fun upgradeFromPausedOrWindowModePreservesManualAndAutoHighBitrate() {
        val manual60m = ActiveSessionState(
            mediaPaused = true,
            targetBitrateBps = 60_000_000,
            stillRefinementEnabled = false,
        )
        val manualBps = resolveEffectiveDesktopBitrateBps(manual60m, autoBitrateEnabled = false)
        assertEquals(60_000_000, manualBps)
        assertFalse(resolveStillRefinementEnabled(userOverride = false, prefEnabled = true, bitrateBps = manualBps))

        val auto36m = ActiveSessionState(
            mediaPaused = true,
            appliedAutoBitrateBps = 36_000_000,
            stillRefinementEnabled = false,
        )
        val autoBps = resolveEffectiveDesktopBitrateBps(auto36m, autoBitrateEnabled = true)
        assertEquals(36_000_000, autoBps)
        assertFalse(resolveStillRefinementEnabled(userOverride = false, prefEnabled = true, bitrateBps = autoBps))
    }

    @Test
    fun toolsOnlyUpgradeUsesKnownGeometryAndRespectsUserOverride() {
        val dc4k120 = DisplayConfigModel(
            width = 3840,
            height = 2160,
            fps = 120,
            nativeWidth = 3840,
            nativeHeight = 2160,
            maxFps = 120,
            presets = emptyList(),
        )
        val tools4k120 = ActiveSessionState(
            toolsOnly = true,
            displayConfig = dc4k120,
        )
        val bps4k120 = resolveEffectiveDesktopBitrateBps(tools4k120, autoBitrateEnabled = true)
        assertEquals(36_000_000, bps4k120)
        assertFalse(resolveStillRefinementEnabled(userOverride = false, prefEnabled = true, bitrateBps = bps4k120))
        assertTrue(resolveStillRefinementEnabled(userOverride = true, prefEnabled = true, bitrateBps = bps4k120))

        val tools1080p60 = ActiveSessionState(
            toolsOnly = true,
            negotiated = NegotiatedStreamInfo(
                width = 1920,
                height = 1080,
                fps = 60,
                bitrateBps = 10_000_000,
                backend = "mediacodec",
                watchOnly = false,
                transport = "UDP P2P",
                mtlsActive = true,
            ),
        )
        val bps1080p = resolveEffectiveDesktopBitrateBps(tools1080p60, autoBitrateEnabled = true)
        assertEquals(10_000_000, bps1080p)
        assertTrue(resolveStillRefinementEnabled(userOverride = false, prefEnabled = false, bitrateBps = bps1080p))
        assertFalse(resolveStillRefinementEnabled(userOverride = true, prefEnabled = false, bitrateBps = bps1080p))

        val watchOnlyFallback = ActiveSessionState(
            watchOnly = true,
            displayConfig = dc4k120,
        )
        assertEquals(
            DEFAULT_AUTO_START_BITRATE_BPS,
            resolveEffectiveDesktopBitrateBps(watchOnlyFallback, autoBitrateEnabled = true),
        )
    }
}
