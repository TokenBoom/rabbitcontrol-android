package com.rabbitcontrol.android.core.data

import com.rabbitcontrol.android.core.nativebridge.RemoteDevice
import com.rabbitcontrol.android.core.session.SessionStatus
import com.rabbitcontrol.android.core.session.holdsRemoteSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DeviceSessionPresenceTest {

    private val selfId = "604928235"
    private val hostId = "209927249"

    private fun device(busy: Boolean, controllers: List<String> = emptyList()) = RemoteDevice(
        id = hostId,
        name = "MacBook Pro",
        os = "macos",
        online = true,
        busy = busy,
        disabled = false,
        activeControllerIds = controllers,
    )

    private val idle = LocalControlSession()
    private val controllingHost = LocalControlSession(targetId = hostId, active = true)

    @Test
    fun offlineDevicesCannotStartRemoteActionsEvenWhenBusy() {
        val offline = device(busy = true).copy(online = false)
        assertFalse(offline.canRemoteControl)
        assertFalse(offline.canWakeOnLan)

        val wakeable = offline.copy(wolCapable = true)
        assertFalse(wakeable.canRemoteControl)
        assertTrue(wakeable.canWakeOnLan)
        assertFalse(wakeable.copy(disabled = true).canWakeOnLan)

        val online = wakeable.copy(online = true)
        assertTrue(online.canRemoteControl)
        assertFalse(online.canWakeOnLan)
        assertFalse(online.copy(disabled = true).canRemoteControl)
        assertFalse(online.copy(allowRemoteControl = false).canRemoteControl)
    }

    @Test
    fun parsesActiveControllerIdsKeepingUnknownControllers() {
        val item = JSONObject(
            """
            {
              "device_id": "209927249",
              "in_session": true,
              "active_controllers": [
                { "session_id": "s-1", "controller_device_id": "604928235", "mode": "remote_control" },
                { "session_id": "s-2", "controller_device_id": "", "mode": "tools" },
                { "session_id": "s-3" }
              ]
            }
            """.trimIndent(),
        )
        assertEquals(listOf("604928235", "", ""), parseActiveControllerIds(item))
        assertEquals(emptyList<String>(), parseActiveControllerIds(JSONObject("""{"device_id":"1"}""")))
        assertEquals(emptyList<String>(), parseActiveControllerIds(JSONObject("""{"active_controllers":null}""")))
    }

    @Test
    fun holdsRemoteSessionOnlyForEstablishedSessions() {
        assertTrue(SessionStatus.Streaming.holdsRemoteSession())
        assertTrue(SessionStatus.Switching("route").holdsRemoteSession())
        assertTrue(SessionStatus.Reconnecting(1, 3, "lost").holdsRemoteSession())

        assertFalse(SessionStatus.Idle.holdsRemoteSession())
        assertFalse(SessionStatus.Connecting("endpoint", "...").holdsRemoteSession())
        assertFalse(SessionStatus.Error("failed").holdsRemoteSession())
        assertFalse(SessionStatus.Ended("ended").holdsRemoteSession())
    }

    @Test
    fun staleSelfControllerIsNotShownAsBusyOnceLocalSessionIsGone() {
        val stale = device(busy = true, controllers = listOf(selfId))

        assertFalse(stale.reconcileBusy(selfId, idle).busy)
        assertFalse(stale.reconcileBusy("604 928 235", idle).busy)
        assertFalse(stale.reconcileBusy(selfId, LocalControlSession(targetId = "111222333", active = true)).busy)
        assertFalse(stale.reconcileBusy(selfId, LocalControlSession(targetId = hostId, active = false)).busy)
    }

    @Test
    fun deviceControlledBySomeoneElseStaysBusy() {
        assertTrue(device(busy = true, controllers = listOf("111222333")).reconcileBusy(selfId, idle).busy)
        assertTrue(device(busy = true, controllers = listOf(selfId, "111222333")).reconcileBusy(selfId, idle).busy)
        assertTrue(device(busy = true, controllers = listOf("")).reconcileBusy(selfId, idle).busy)
        assertTrue(device(busy = true, controllers = emptyList()).reconcileBusy(selfId, idle).busy)
        assertTrue(device(busy = true, controllers = listOf(selfId)).reconcileBusy(null, idle).busy)
        assertTrue(device(busy = true, controllers = listOf(selfId)).reconcileBusy("", idle).busy)
    }

    @Test
    fun localSessionMakesDeviceBusyEvenWhenSnapshotIsStale() {
        assertTrue(device(busy = false).reconcileBusy(selfId, controllingHost).busy)
        assertTrue(device(busy = true, controllers = listOf(selfId)).reconcileBusy(selfId, controllingHost).busy)
        assertFalse(device(busy = false).reconcileBusy(selfId, idle).busy)
    }

    @Test
    fun reconcileBusyReturnsSameInstancesWhenNothingChanges() {
        val online = device(busy = false)
        val list = listOf(online)
        assertSame(online, online.reconcileBusy(selfId, idle))
        assertSame(list, list.reconcileBusy(selfId, idle))

        val reconciled = listOf(device(busy = true, controllers = listOf(selfId))).reconcileBusy(selfId, idle)
        assertFalse(reconciled.single().busy)
    }

    @Test
    fun refreshesOnceAfterLocalSessionChangeAndDoesNotPollWhenNothingIsBusy() = runTest {
        val states = MutableStateFlow(PresenceWatchState(enabled = true, anyBusy = false, local = controllingHost))
        var refreshes = 0
        val job = launch { watchDevicePresence(states) { refreshes += 1 } }
        runCurrent()
        advanceTimeBy(60_000)
        assertEquals("initial state must not trigger a refresh", 0, refreshes)

        states.value = states.value.copy(local = LocalControlSession(targetId = hostId, active = false))
        advanceTimeBy(PRESENCE_SETTLE_MS - 1)
        assertEquals(0, refreshes)
        advanceTimeBy(2)
        assertEquals(1, refreshes)

        advanceTimeBy(120_000)
        assertEquals(1, refreshes)
        job.cancel()
    }

    @Test
    fun pollsWithBackoffWhileAnyDeviceIsBusyAndStopsWhenCleared() = runTest {
        val states = MutableStateFlow(PresenceWatchState(enabled = true, anyBusy = false, local = idle))
        var refreshes = 0
        val job = launch { watchDevicePresence(states) { refreshes += 1 } }
        runCurrent()

        states.value = states.value.copy(anyBusy = true)
        runCurrent()
        advanceTimeBy(PRESENCE_POLL_MIN_MS + 1)
        assertEquals(1, refreshes)
        advanceTimeBy(PRESENCE_POLL_MIN_MS * 2)
        assertEquals(2, refreshes)
        advanceTimeBy(PRESENCE_POLL_MIN_MS * 4)
        assertEquals(3, refreshes)
        advanceTimeBy(PRESENCE_POLL_MAX_MS)
        assertEquals(4, refreshes)
        advanceTimeBy(PRESENCE_POLL_MAX_MS)
        assertEquals(5, refreshes)

        states.value = states.value.copy(anyBusy = false)
        advanceTimeBy(300_000)
        assertEquals(5, refreshes)
        job.cancel()
    }

    @Test
    fun doesNothingWhileDisabledAndCatchesUpWhenReEnabled() = runTest {
        val states = MutableStateFlow(PresenceWatchState(enabled = true, anyBusy = false, local = controllingHost))
        var refreshes = 0
        val job = launch { watchDevicePresence(states) { refreshes += 1 } }
        runCurrent()

        states.value = PresenceWatchState(enabled = false, anyBusy = true, local = idle)
        advanceTimeBy(300_000)
        assertEquals(0, refreshes)

        states.value = states.value.copy(enabled = true)
        advanceTimeBy(PRESENCE_SETTLE_MS + 1)
        assertEquals("session ended while disabled must be refreshed on re-enable", 1, refreshes)
        advanceTimeBy(PRESENCE_POLL_MIN_MS)
        assertEquals(2, refreshes)
        job.cancel()
    }

    @Test
    fun failingRefreshDoesNotStopTheWatcher() = runTest {
        val states = MutableStateFlow(PresenceWatchState(enabled = true, anyBusy = true, local = idle))
        var attempts = 0
        val job = launch {
            watchDevicePresence(states) {
                attempts += 1
                error("network down")
            }
        }
        runCurrent()
        advanceTimeBy(PRESENCE_POLL_MIN_MS * 3 + 2)
        assertEquals(2, attempts)
        assertTrue(job.isActive)
        job.cancel()
    }
}
