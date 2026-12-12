package com.rabbitcontrol.android.core.session

import com.rabbitcontrol.android.error.RcErrorCodes
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionDisconnectTest {

    @Test
    fun endedWithoutDisconnectIsUnchanged() {
        val ended = resolveEndedStatus("bye", recoverable = true, uiError = null, disconnect = null)
        assertEquals(SessionStatus.Ended("bye", true, null), ended)
    }

    @Test
    fun preemptedSessionOffersTakeoverAndBlocksAutoReconnect() {
        val info = SessionDisconnectInfo.parse(JSONObject("""{"reason":"x","preempted":true,"auto_reconnect_eligible":false}"""))
        val ended = resolveEndedStatus("peer closed", recoverable = true, uiError = null, disconnect = info)
        assertTrue(ended.takeoverAvailable)
        assertFalse(ended.recoverable)
        assertEquals(RcErrorCodes.SESSION_PREEMPTED, ended.uiError?.code)
        assertEquals("已被其他设备接管，当前会话已断开", ended.reason)
    }

    @Test
    fun busyTargetUsesTargetInSessionAndKeepsEligibleReconnect() {
        val busy = SessionDisconnectInfo.parse(JSONObject("""{"reason":"x","busy_controlled":true}"""))
        val ended = resolveEndedStatus("busy", recoverable = true, uiError = null, disconnect = busy)
        assertTrue(ended.takeoverAvailable)
        assertFalse(ended.recoverable)
        assertEquals(RcErrorCodes.SIGNAL_TARGET_IN_SESSION, ended.uiError?.code)

        val network = SessionDisconnectInfo.parse(JSONObject("""{"reason":"x","auto_reconnect_eligible":true}"""))
        val dropped = resolveEndedStatus("timeout", recoverable = true, uiError = null, disconnect = network)
        assertFalse(dropped.takeoverAvailable)
        assertTrue(dropped.recoverable)
        assertNull(dropped.uiError)
        assertEquals("timeout", dropped.reason)
    }
}
