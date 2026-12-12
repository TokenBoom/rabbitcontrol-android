package com.rabbitcontrol.android.core.session

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class HostScreenStateTest {

    @Test
    fun parsesLegacyHostScreenStateWithoutV063Fields() {
        assertEquals(
            HostScreenStateModel(locked = true, captureSuspended = true),
            HostScreenStateModel.parse(JSONObject("""{"locked":true,"capture_suspended":true}""")),
        )
    }

    @Test
    fun parsesV063HostScreenStateFields() {
        assertEquals(
            HostScreenStateModel(locked = true, loginWindow = false, username = "alice", supportsDesktopUnlock = true),
            HostScreenStateModel.parse(
                JSONObject("""{"locked":true,"capture_suspended":false,"login_window":false,"username":" alice ","supports_desktop_unlock":true}"""),
            ),
        )
        assertEquals(null, HostScreenStateModel.parse(JSONObject("""{"locked":false,"username":null}""")).username)
    }

    @Test
    fun parsesDesktopUnlockResult() {
        assertEquals(
            DesktopUnlockResultModel(ok = false, alreadyUnlocked = false, invalidPassword = true, error = "密码错误", retryAfterSecs = 30),
            DesktopUnlockResultModel.parse(
                JSONObject("""{"ok":false,"already_unlocked":false,"invalid_password":true,"error":"密码错误","retry_after_secs":30}"""),
            ),
        )
        assertEquals(
            DesktopUnlockResultModel(ok = true, alreadyUnlocked = true, invalidPassword = false, error = null, retryAfterSecs = 0),
            DesktopUnlockResultModel.parse(JSONObject("""{"ok":true,"already_unlocked":true,"error":null}""")),
        )
    }
}
