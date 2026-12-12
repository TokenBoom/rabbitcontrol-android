package com.rabbitcontrol.android.core.session

import androidx.compose.runtime.Immutable
import org.json.JSONObject

/** `SessionUpdate::HostScreenState`; fields added in core v0.2.63 default to false/null for older hosts. */
@Immutable
data class HostScreenStateModel(
    val locked: Boolean = false,
    val captureSuspended: Boolean = false,
    val loginWindow: Boolean = false,
    val username: String? = null,
    val supportsDesktopUnlock: Boolean = false,
) {
    companion object {
        fun parse(data: JSONObject) = HostScreenStateModel(
            locked = data.optBoolean("locked", false),
            captureSuspended = data.optBoolean("capture_suspended", false),
            loginWindow = data.optBoolean("login_window", false),
            username = (data.opt("username") as? String)?.trim()?.takeIf { it.isNotEmpty() },
            supportsDesktopUnlock = data.optBoolean("supports_desktop_unlock", false),
        )
    }
}

/** `SessionUpdate::DesktopUnlockResult` (core v0.2.63). */
@Immutable
data class DesktopUnlockResultModel(
    val ok: Boolean,
    val alreadyUnlocked: Boolean,
    val invalidPassword: Boolean,
    val error: String?,
    val retryAfterSecs: Int,
) {
    companion object {
        fun parse(data: JSONObject) = DesktopUnlockResultModel(
            ok = data.optBoolean("ok", false),
            alreadyUnlocked = data.optBoolean("already_unlocked", false),
            invalidPassword = data.optBoolean("invalid_password", false),
            error = (data.opt("error") as? String)?.trim()?.takeIf { it.isNotEmpty() },
            retryAfterSecs = data.optInt("retry_after_secs", 0).coerceAtLeast(0),
        )
    }
}
