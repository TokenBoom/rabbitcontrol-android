package com.rabbitcontrol.android.ui.screens.detail

import com.rabbitcontrol.android.core.nativebridge.RemoteDevice
import com.rabbitcontrol.android.error.RcErrorCodes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTakeoverTest {
    private val device = RemoteDevice(
        id = "987654321",
        name = "Mac",
        os = "macos",
        online = true,
        busy = false,
        disabled = false,
    )

    @Test
    fun occupancyRejectionOffersTakeoverForOwnedDeviceEvenWhenPresenceIsStale() {
        assertTrue(canOfferSessionTakeover("signal.target_in_session", device, alreadyRequested = false))
    }

    @Test
    fun offlineDeviceCannotBeTakenOverEvenWithStaleBusyStatus() {
        val offline = device.copy(online = false, busy = true)
        assertFalse(canOfferSessionTakeover("signal.target_in_session", offline, alreadyRequested = false))
        assertFalse(canOfferSessionTakeover(RcErrorCodes.SIGNAL_PEER_BUSY, offline, alreadyRequested = false))
    }

    @Test
    fun legacyBusyRequiresEvidenceOfAnActiveSession() {
        val code = RcErrorCodes.SIGNAL_PEER_BUSY
        assertFalse(canOfferSessionTakeover(code, device, alreadyRequested = false))
        assertTrue(canOfferSessionTakeover(code, device.copy(busy = true), alreadyRequested = false))
    }

    @Test
    fun takeoverIsHiddenForGuestsDisabledControlAndRepeatedAttempts() {
        val code = "signal.target_in_session"
        assertFalse(canOfferSessionTakeover(code, null, alreadyRequested = false))
        assertFalse(canOfferSessionTakeover(code, device.copy(disabled = true), alreadyRequested = false))
        assertFalse(canOfferSessionTakeover(code, device.copy(allowRemoteControl = false), alreadyRequested = false))
        assertFalse(canOfferSessionTakeover(code, device, alreadyRequested = true))
    }
}
