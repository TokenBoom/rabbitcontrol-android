package com.rabbitcontrol.android.core.session

import com.rabbitcontrol.android.core.nativebridge.DisplayConfigModel
import com.rabbitcontrol.android.core.nativebridge.NegotiatedStreamInfo
import com.rabbitcontrol.android.error.RcErrorAction
import com.rabbitcontrol.android.error.RcErrorCodes
import com.rabbitcontrol.android.error.RcErrorPresentation
import com.rabbitcontrol.android.error.RcErrorSeverity
import com.rabbitcontrol.android.error.RcUiError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionCleanupStateTest {

    private val sampleNegotiated = NegotiatedStreamInfo(
        width = 1920,
        height = 1080,
        fps = 60,
        bitrateBps = 8_000_000,
        backend = "mediacodec",
        watchOnly = false,
        transport = "UDP P2P",
        mtlsActive = true,
    )

    private val sampleDisplayConfig = DisplayConfigModel(
        width = 1920,
        height = 1080,
        fps = 60,
        nativeWidth = 2560,
        nativeHeight = 1440,
        maxFps = 120,
        presets = emptyList(),
        adaptiveReason = "bandwidth",
        requestedWidth = 1920,
        requestedHeight = 1080,
        requestedFps = 60,
    )

    private val sampleUiError = RcUiError(
        code = RcErrorCodes.NETWORK_P2P_FAILED,
        title = "P2P 直连打洞失败",
        message = "双方 NAT 环境受限，无法建立 UDP P2P 直连通道。",
        suggestion = "建议保持路由模式为「自动」以便回退到安全中继，或开启路由器 UPnP。",
        severity = RcErrorSeverity.ERROR,
        presentation = RcErrorPresentation.MODAL,
        action = RcErrorAction.RETRY,
        retryable = true,
    )

    @Test
    fun shouldDisconnectOnBackMatchesNonStreamingLifecycleStates() {
        assertTrue(SessionStatus.Connecting("connecting", "Connecting").shouldDisconnectOnBack())
        assertTrue(SessionStatus.Switching("Switching").shouldDisconnectOnBack())
        assertTrue(SessionStatus.Reconnecting(1, 3, "Reconnecting").shouldDisconnectOnBack())
        assertTrue(SessionStatus.Error("Failed").shouldDisconnectOnBack())
        assertTrue(SessionStatus.Ended("Ended").shouldDisconnectOnBack())

        assertFalse(SessionStatus.Streaming.shouldDisconnectOnBack())
        assertFalse(SessionStatus.Idle.shouldDisconnectOnBack())
    }

    @Test
    fun endingSessionClearsNegotiatedStreamAndAdaptiveDisplayFields() {
        val initial = ActiveSessionState(
            targetId = "209927249",
            deviceName = "Mac Studio",
            deviceOs = "macos",
            status = SessionStatus.Streaming,
            negotiated = sampleNegotiated,
            targetBitrateBps = 12_000_000,
            appliedAutoBitrateBps = 8_000_000,
            displayConfig = sampleDisplayConfig,
            firstFrameSeen = true,
        )

        val ended = initial.withClearedSession(
            SessionStatus.Ended(sampleUiError.message, false, sampleUiError),
        )

        assertEquals("209927249", ended.targetId)
        assertEquals("Mac Studio", ended.deviceName)
        assertEquals(SessionStatus.Ended(sampleUiError.message, false, sampleUiError), ended.status)
        assertNull(ended.negotiated)
        assertNull(ended.targetBitrateBps)
        assertNull(ended.appliedAutoBitrateBps)
        assertFalse(ended.firstFrameSeen)
        assertEquals(0, ended.displayConfig?.maxFps)
        assertNull(ended.displayConfig?.adaptiveReason)
        assertEquals(0, ended.displayConfig?.requestedWidth)
        assertEquals(0, ended.displayConfig?.requestedHeight)
        assertEquals(0, ended.displayConfig?.requestedFps)
    }

    @Test
    fun isDeviceActivelyConnectedRequiresStreamingTargetWithMedia() {
        val streaming = ActiveSessionState(
            targetId = "209927249",
            status = SessionStatus.Streaming,
            negotiated = sampleNegotiated,
            toolsOnly = false,
            mediaPaused = false,
        )

        assertTrue(streaming.isDeviceActivelyConnected("209927249"))
        assertFalse(streaming.isDeviceActivelyConnected("111222333"))
        assertFalse(streaming.copy(toolsOnly = true).isDeviceActivelyConnected("209927249"))
        assertFalse(streaming.copy(mediaPaused = true).isDeviceActivelyConnected("209927249"))
        assertFalse(streaming.copy(negotiated = null).isDeviceActivelyConnected("209927249"))
        assertFalse(streaming.copy(status = SessionStatus.Ended("Ended")).isDeviceActivelyConnected("209927249"))
        assertFalse(streaming.copy(status = SessionStatus.Error("Error")).isDeviceActivelyConnected("209927249"))
        assertFalse(streaming.copy(status = SessionStatus.Idle).isDeviceActivelyConnected("209927249"))
        assertFalse(streaming.copy(status = SessionStatus.Connecting("connecting", "...")).isDeviceActivelyConnected("209927249"))
    }

    @Test
    fun desktopEntryResumesVideoOnlyForLiveSessionsWithoutVideo() {
        val streaming = ActiveSessionState(status = SessionStatus.Streaming)
        val toolsOnly = streaming.copy(toolsOnly = true)
        assertTrue(toolsOnly.needsDesktopMedia())
        assertTrue(streaming.copy(mediaPaused = true).needsDesktopMedia())
        assertFalse(streaming.needsDesktopMedia())
        assertFalse(toolsOnly.copy(status = SessionStatus.Connecting("connecting", "Connecting")).needsDesktopMedia())
        assertFalse(toolsOnly.copy(status = SessionStatus.Ended("Ended")).needsDesktopMedia())
    }

    @Test
    fun firstFrameGateAppliesOnlyToActiveDesktopStreamingBeforeFirstFrame() {
        val streaming = ActiveSessionState(
            status = SessionStatus.Streaming,
            firstFrameSeen = false,
            toolsOnly = false,
            mediaPaused = false,
        )

        assertTrue(streaming.isWaitingForFirstFrame())
        assertFalse(streaming.copy(firstFrameSeen = true).isWaitingForFirstFrame())
        assertFalse(streaming.copy(toolsOnly = true).isWaitingForFirstFrame())
        assertFalse(streaming.copy(mediaPaused = true).isWaitingForFirstFrame())
        assertFalse(streaming.copy(status = SessionStatus.Connecting("connecting", "Connecting")).isWaitingForFirstFrame())
        assertFalse(streaming.copy(status = SessionStatus.Switching("Switching")).isWaitingForFirstFrame())
        assertFalse(streaming.copy(status = SessionStatus.Reconnecting(1, 3, "Reconnecting")).isWaitingForFirstFrame())
        assertFalse(streaming.copy(status = SessionStatus.Ended("Ended")).isWaitingForFirstFrame())
        assertFalse(streaming.copy(status = SessionStatus.Error("Error")).isWaitingForFirstFrame())
        assertFalse(streaming.copy(status = SessionStatus.Idle).isWaitingForFirstFrame())
    }

    @Test
    fun formatSessionErrorDetailFormatsNonEmptyTechnicalFields() {
        assertNull(formatSessionErrorDetail(null))

        val blankErr = sampleUiError.copy(code = " ", status = null, detail = "  ")
        assertNull(formatSessionErrorDetail(blankErr))

        val withDetail = sampleUiError.copy(
            detail = "LAN direct probe timed out (300ms); TCP P2P coord timeout (4000ms)",
        )
        assertEquals(
            "code: network.p2p_failed\ndetail: LAN direct probe timed out (300ms); TCP P2P coord timeout (4000ms)",
            formatSessionErrorDetail(withDetail),
        )

        val withStatusAndDetail = sampleUiError.copy(
            status = 504,
            detail = "tcp_punch_coord timeout",
        )
        assertEquals(
            "code: network.p2p_failed\nstatus: 504\ndetail: tcp_punch_coord timeout",
            formatSessionErrorDetail(withStatusAndDetail),
        )
    }
}
