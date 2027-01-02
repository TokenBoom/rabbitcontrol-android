package com.rabbitcontrol.android.core.error

import com.rabbitcontrol.android.error.RcErrorAction
import com.rabbitcontrol.android.error.RcErrorCodes
import com.rabbitcontrol.android.error.RcErrorPresentation
import com.rabbitcontrol.android.error.RcErrorSeverity
import com.rabbitcontrol.android.ui.components.RcErrorHub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RcUiErrorCodecTest {

    @Test
    fun parseJson_parsesFullSpecPayloadAndResolvesAlias() {
        val raw = """
            {
              "code": "token_expired",
              "title": "Session Expired",
              "message": "Your login token has expired.",
              "suggestion": "Sign in again to continue.",
              "severity": "warning",
              "presentation": "banner",
              "action": "relogin",
              "retryable": true,
              "status": 401,
              "detail": "jwt exp=1700000000"
            }
        """.trimIndent()

        val ui = RcUiErrorCodec.parseJson(raw)
        assertNotNull(ui)
        assertEquals(RcErrorCodes.AUTH_TOKEN_EXPIRED, ui!!.code)
        assertEquals("Session Expired", ui.title)
        assertEquals("Your login token has expired.", ui.message)
        assertEquals("Sign in again to continue.", ui.suggestion)
        assertEquals(RcErrorSeverity.WARNING, ui.severity)
        assertEquals(RcErrorPresentation.BANNER, ui.presentation)
        assertEquals(RcErrorAction.RELOGIN, ui.action)
        assertTrue(ui.retryable)
        assertEquals(401, ui.status)
        assertEquals("jwt exp=1700000000", ui.detail)
    }

    @Test
    fun parseJson_unknownEnumsFallbackSafelyAndRejectsNonJson() {
        assertNull(RcUiErrorCodec.parseJson("plain error message"))
        assertNull(RcUiErrorCodec.parseJson("""{"code":""}"""))

        val ui = RcUiErrorCodec.parseJson(
            """
            {
              "code": "RC_SESSION_HANDSHAKE_TIMEOUT",
              "title": "Timeout",
              "message": "",
              "severity": "weird_level",
              "presentation": "unknown_surface",
              "action": "mystery_action"
            }
            """.trimIndent(),
        )
        assertNotNull(ui)
        assertEquals("Timeout", ui!!.message)
        assertEquals(RcErrorSeverity.ERROR, ui.severity)
        assertEquals(RcErrorPresentation.TOAST, ui.presentation)
        assertEquals(RcErrorAction.NONE, ui.action)
        assertFalse(ui.retryable)
    }

    @Test
    fun fromThrowable_extractsStructuredJsonAndFallback() {
        val rawJson = """
            {
              "code": "tool.forbidden",
              "title": "Permission Denied",
              "message": "File transfer disabled by remote host.",
              "suggestion": "Ask remote owner to enable file transfer.",
              "severity": "warning",
              "presentation": "toast",
              "action": "none"
            }
        """.trimIndent()

        val fromJsonErr = RcUiErrorCodec.fromThrowable(RuntimeException(rawJson))
        assertEquals(RcErrorCodes.TOOL_FORBIDDEN, fromJsonErr.code)
        assertEquals("File transfer disabled by remote host.", fromJsonErr.message)

        val wrapped = RcUiErrorException(fromJsonErr)
        assertEquals(fromJsonErr, RcUiErrorCodec.fromThrowable(wrapped))

        val plainFallback = RcUiErrorCodec.fromThrowable(
            IllegalStateException("socket closed"),
            fallbackCode = RcErrorCodes.SIGNAL_SERVER_SHUTDOWN,
            fallbackMessage = "Disconnected",
        )
        assertEquals(RcErrorCodes.SIGNAL_SERVER_SHUTDOWN, plainFallback.code)
        assertEquals("Disconnected", plainFallback.message)
        assertEquals("socket closed", plainFallback.detail)
    }

    @Test
    fun inlineValidation_buildsInlineValidationError() {
        val ui = RcUiErrorCodec.inlineValidation("Port out of range")
        assertEquals(RcErrorCodes.VALIDATION_INVALID_INPUT, ui.code)
        assertEquals(RcErrorSeverity.WARNING, ui.severity)
        assertEquals(RcErrorPresentation.INLINE, ui.presentation)
        assertEquals("Port out of range", ui.message)
    }

    @Test
    fun encoderInitFailureIsBannerRetryNotProjectionPermission() {
        val ui = RcUiErrorCodec.resolvePlatformError(
            code = "hardware_encoder_init_failed",
            detail = "codec=hevc: configure failed",
            fallbackMessage = "硬件视频编码器初始化失败",
        )
        assertEquals(RcErrorCodes.CODEC_ENCODER_INIT_FAILED, ui.code)
        assertEquals(RcErrorPresentation.BANNER, ui.presentation)
        assertEquals(RcErrorAction.RETRY, ui.action)
        assertEquals("codec=hevc: configure failed", ui.detail)
    }

    @Test
    fun peerCertExpired_parsesDistinctlyFromLocalCertExpired() {
        assertEquals("1.0.4", RcErrorCodes.SPEC_VERSION)
        assertEquals(RcErrorCodes.PKI_PEER_CERT_EXPIRED, RcErrorCodes.resolveWireAlias("peer_cert_expired"))
        assertEquals(RcErrorCodes.PKI_PEER_CERT_EXPIRED, RcErrorCodes.resolveWireAlias("pki.peer_cert_expired"))

        val peerRaw = """
            {
              "code": "peer_cert_expired",
              "title": "对端设备证书已过期",
              "message": "远端设备的 mTLS 证书已超出有效期，无法通过安全握手。",
              "suggestion": "请在被控端点击「设置 → 安全 → 立即续签」或重启被控端服务以刷新证书，并确认两端系统时钟准确。",
              "severity": "warning",
              "presentation": "modal",
              "action": "retry",
              "retryable": true,
              "detail": "peer certificate expired"
            }
        """.trimIndent()
        val peerUi = RcUiErrorCodec.fromThrowable(RuntimeException(peerRaw))
        assertEquals(RcErrorCodes.PKI_PEER_CERT_EXPIRED, peerUi.code)
        assertEquals("对端设备证书已过期", peerUi.title)
        assertEquals("远端设备的 mTLS 证书已超出有效期，无法通过安全握手。", peerUi.message)
        assertEquals(RcErrorSeverity.WARNING, peerUi.severity)
        assertEquals(RcErrorPresentation.MODAL, peerUi.presentation)
        assertEquals(RcErrorAction.RETRY, peerUi.action)
        assertTrue(peerUi.retryable)

        val localRaw = """
            {
              "code": "pki.cert_expired",
              "title": "设备证书已过期",
              "message": "本机设备 mTLS 证书已超出有效期，无法通过安全握手。",
              "suggestion": "请检查本机系统时钟是否准确，并重新登录以续签设备证书。",
              "severity": "warning",
              "presentation": "banner",
              "action": "relogin",
              "retryable": false
            }
        """.trimIndent()
        val localUi = RcUiErrorCodec.fromThrowable(RuntimeException(localRaw))
        assertEquals(RcErrorCodes.PKI_CERT_EXPIRED, localUi.code)
        assertEquals("设备证书已过期", localUi.title)
        assertEquals(RcErrorPresentation.BANNER, localUi.presentation)
        assertEquals(RcErrorAction.RELOGIN, localUi.action)
        assertFalse(localUi.retryable)

        RcErrorHub.dismissModal()
        RcErrorHub.dismissBanner()
        try {
            RcErrorHub.present(peerUi)
            assertEquals(RcErrorCodes.PKI_PEER_CERT_EXPIRED, RcErrorHub.modal.value?.error?.code)
            assertEquals("对端设备证书已过期", RcErrorHub.modal.value?.error?.title)
            assertNull(RcErrorHub.banner.value)

            RcErrorHub.present(localUi)
            assertEquals(RcErrorCodes.PKI_CERT_EXPIRED, RcErrorHub.banner.value?.error?.code)
            assertEquals("设备证书已过期", RcErrorHub.banner.value?.error?.title)
        } finally {
            RcErrorHub.dismissModal()
            RcErrorHub.dismissBanner()
        }
    }
}
