package com.rabbitcontrol.android.core.session

import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.error.RcUiError
import com.rabbitcontrol.android.core.error.RcUiErrorCodec
import com.rabbitcontrol.android.core.i18n.AppStrings
import com.rabbitcontrol.android.error.RcErrorCodes
import org.json.JSONObject

/** `SessionUpdate::Disconnected`, pushed right before `Ended` with takeover / busy / auto-reconnect hints. */
data class SessionDisconnectInfo(
    val preempted: Boolean,
    val busyControlled: Boolean,
    val autoReconnectEligible: Boolean,
    val uiError: RcUiError?,
) {
    val takeoverAvailable: Boolean
        get() = preempted || busyControlled

    companion object {
        fun parse(data: JSONObject) = SessionDisconnectInfo(
            preempted = data.optBoolean("preempted", false),
            busyControlled = data.optBoolean("busy_controlled", false),
            autoReconnectEligible = data.optBoolean("auto_reconnect_eligible", false),
            uiError = RcUiErrorCodec.fromJsonObject(data.optJSONObject("ui_error")),
        )
    }
}

/** Folds a preceding [SessionDisconnectInfo] into the `Ended` status (older hosts send only `Ended`). */
internal fun resolveEndedStatus(
    reason: String,
    recoverable: Boolean,
    uiError: RcUiError?,
    disconnect: SessionDisconnectInfo?,
): SessionStatus.Ended {
    if (disconnect == null) return SessionStatus.Ended(reason, recoverable, uiError)
    val fallbackCode = when {
        disconnect.preempted -> RcErrorCodes.SESSION_PREEMPTED
        disconnect.busyControlled -> RcErrorCodes.SIGNAL_TARGET_IN_SESSION
        else -> null
    }
    val resolvedError = uiError ?: disconnect.uiError ?: fallbackCode?.let { code ->
        RcUiErrorCodec.resolvePlatformError(
            code = code,
            fallbackMessage = if (disconnect.preempted) {
                AppStrings.get(R.string.session_preempted, "已被其他设备接管，当前会话已断开")
            } else {
                AppStrings.get(R.string.detail_busy_connection, "目标设备已有活跃的远程控制会话。")
            },
        )
    }
    return SessionStatus.Ended(
        reason = resolvedError?.message?.takeIf { it.isNotBlank() } ?: reason,
        recoverable = recoverable && disconnect.autoReconnectEligible,
        uiError = resolvedError,
        takeoverAvailable = disconnect.takeoverAvailable,
    )
}
