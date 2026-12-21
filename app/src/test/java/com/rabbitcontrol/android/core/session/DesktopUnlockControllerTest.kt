package com.rabbitcontrol.android.core.session

import com.rabbitcontrol.android.core.data.DeviceCredentialStore
import com.rabbitcontrol.android.core.data.FakeBox
import com.rabbitcontrol.android.core.data.MemoryStore
import com.rabbitcontrol.android.core.data.UnlockGate
import com.rabbitcontrol.android.core.nativebridge.PrivacyStateModel
import com.rabbitcontrol.android.core.nativebridge.TerminalLockStateModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DesktopUnlockControllerTest {
    private val device = "604928235"
    private val credentials = DeviceCredentialStore(MemoryStore(), FakeBox("new"), MemoryStore(), FakeBox("old"))
    private val sent = mutableListOf<JSONObject>()
    private val notices = mutableListOf<DesktopUnlockNotice>()
    private val lockedScreen = HostScreenStateModel(locked = true, username = "alice", supportsDesktopUnlock = true)
    private var inputs: DesktopUnlockInputs? = DesktopUnlockInputs(
        targetId = device,
        watchOnly = false,
        surface = AutoUnlockSurface.Desktop,
        screen = lockedScreen,
        terminalLock = null,
        privacy = PrivacyStateModel(),
        clientLocked = false,
        authenticated = true,
    )
    private var gate = UnlockGate.Open
    private var bridged = false
    private var peerVerifies = false
    private var sendError: String? = null
    private var now = 1_000_000L
    private val controller = DesktopUnlockController(
        credentials = credentials,
        scope = CoroutineScope(UnconfinedTestDispatcher()),
        send = { command -> sendError?.let(::error); sent += command },
        inputs = { inputs },
        gate = { gate },
        bridged = { bridged },
        peerVerifiesPasswords = { peerVerifies },
        notify = { notices += it },
        nowMs = { now },
    )

    private fun savedWithSwitchOn(password: String = "hunter2", username: String? = null) {
        credentials.save(device, password, username)
        credentials.setAutoUnlock(device, true)
    }

    private fun connect() {
        controller.onSessionOpened()
        controller.evaluate()
    }

    private fun result(
        ok: Boolean,
        alreadyUnlocked: Boolean = false,
        invalidPassword: Boolean = false,
        error: String? = null,
        retryAfterSecs: Int = 0,
    ) = controller.onUnlockResult(DesktopUnlockResultModel(ok, alreadyUnlocked, invalidPassword, error, retryAfterSecs))

    private fun screen(update: HostScreenStateModel?) {
        inputs = inputs!!.copy(screen = update)
        controller.evaluate()
    }

    private val stage get() = controller.state.value.stage
    private val types get() = sent.map { it.getString("type") }

    @Test fun unlocksOnceOnConnectWithTheSavedPassword() {
        savedWithSwitchOn()
        connect()
        assertEquals(listOf("desktop_unlock"), types)
        assertEquals("hunter2", sent[0].getString("password"))
        assertEquals("alice", sent[0].getString("username"))
        assertFalse(sent[0].has("privacyAfterUnlock"))
        assertEquals(AutoUnlockStage.Unlocking, stage)
        assertFalse(controller.state.value.canCancel)

        controller.evaluate()
        result(ok = true)
        screen(lockedScreen.copy(locked = false))
        assertEquals(1, sent.size)
        assertEquals(listOf<DesktopUnlockNotice>(DesktopUnlockNotice.AutoUnlocked), notices)
        assertEquals(AutoUnlockStage.Idle, stage)
        assertTrue(credentials.hasPassword(device))
    }

    @Test fun theSavedUsernameWinsOverTheOneTheHostShows() {
        savedWithSwitchOn(username = "bob")
        connect()
        assertEquals("bob", sent[0].getString("username"))
    }

    @Test fun staysOutWithoutTheSwitchThePasswordOrADesktopToUnlock() {
        connect()
        credentials.save(device, "hunter2")
        connect()
        credentials.setAutoUnlock(device, true)
        inputs = inputs!!.copy(surface = AutoUnlockSurface.ToolsOnly)
        connect()
        inputs = inputs!!.copy(surface = AutoUnlockSurface.Desktop, clientLocked = true)
        connect()
        inputs = inputs!!.copy(clientLocked = false, watchOnly = true)
        connect()
        inputs = null
        connect()
        assertTrue(sent.isEmpty())
        assertEquals(AutoUnlockStage.Idle, stage)
    }

    @Test fun aPasswordTheHostRejectsIsRemovedAndNotTriedAgain() {
        savedWithSwitchOn()
        connect()
        result(ok = false, invalidPassword = true)
        assertEquals(listOf<DesktopUnlockNotice>(DesktopUnlockNotice.SavedPasswordInvalid), notices)
        assertFalse(credentials.hasPassword(device))
        assertFalse(credentials.isAutoUnlockEnabled(device))
        controller.evaluate()
        assertEquals(1, sent.size)
        assertEquals(AutoUnlockStage.Idle, stage)
    }

    @Test fun otherFailuresKeepThePasswordAndRespectTheCooldown() {
        savedWithSwitchOn()
        connect()
        result(ok = false, error = "busy", retryAfterSecs = 30)
        assertEquals(listOf<DesktopUnlockNotice>(DesktopUnlockNotice.Failed("busy", false, 30)), notices)
        assertTrue(credentials.hasPassword(device))

        controller.onReconnected()
        controller.evaluate()
        assertEquals(1, sent.size)
        now += 30_000
        controller.evaluate()
        assertEquals(2, sent.size)
    }

    @Test fun withoutAppLockTheUserConfirmsBeforeThePasswordIsRead() {
        savedWithSwitchOn()
        gate = UnlockGate.AskUser
        connect()
        val token = controller.state.value.authToken
        assertEquals(AutoUnlockStage.NeedsAuth, stage)
        assertTrue(token > 0)
        controller.onUserAuth(token + 1, granted = true)
        assertTrue(sent.isEmpty())
        controller.onUserAuth(token, granted = true)
        assertEquals(listOf("desktop_unlock"), types)
        assertEquals(AutoUnlockStage.Unlocking, stage)
    }

    @Test fun aDeclinedConfirmationIsNotAskedAgainOnThisConnection() {
        savedWithSwitchOn()
        gate = UnlockGate.AskUser
        connect()
        controller.onUserAuth(controller.state.value.authToken, granted = false)
        controller.evaluate()
        assertTrue(sent.isEmpty())
        assertEquals(AutoUnlockStage.Idle, stage)
        assertTrue(credentials.hasPassword(device))
    }

    @Test fun savedPasswordsStayUnusedWhenNothingGuardsThem() {
        savedWithSwitchOn()
        gate = UnlockGate.Unavailable
        connect()
        assertTrue(sent.isEmpty())
        assertEquals(AutoUnlockStage.Idle, stage)
    }

    @Test fun cancellingTellsTheHostAndItsLateAnswerTouchesNothing() {
        savedWithSwitchOn()
        bridged = true
        connect()
        assertTrue(controller.state.value.canCancel)
        controller.cancelAuto()
        assertEquals(listOf("desktop_unlock", "cancel_desktop_unlock"), types)
        assertEquals(AutoUnlockStage.Idle, stage)

        // The user types a password before the cancelled request's answer arrives.
        assertTrue(controller.unlock("typed", null, remember = true))
        result(ok = false, invalidPassword = true)
        assertTrue(notices.isEmpty())
        assertEquals("hunter2", credentials.load(device)?.password)

        result(ok = true)
        assertEquals(listOf<DesktopUnlockNotice>(DesktopUnlockNotice.Remembered), notices)
        assertEquals("typed", credentials.load(device)?.password)
    }

    @Test fun anOlderCoreCannotStopTheHostSoNoCancelIsOffered() {
        savedWithSwitchOn()
        connect()
        assertFalse(controller.state.value.canCancel)
        controller.cancelAuto()
        assertEquals(listOf("desktop_unlock"), types)
        result(ok = true)
        assertTrue(notices.isEmpty())
    }

    @Test fun cancellingTheConfirmationSendsNothing() {
        savedWithSwitchOn()
        bridged = true
        gate = UnlockGate.AskUser
        connect()
        controller.cancelAuto()
        assertTrue(sent.isEmpty())
        assertEquals(AutoUnlockStage.Idle, stage)
        // No request went out, so the next answer is not an orphan.
        assertTrue(controller.unlock("typed", null, remember = false))
        result(ok = false, invalidPassword = true)
        assertEquals(listOf<DesktopUnlockNotice>(DesktopUnlockNotice.Failed(null, true, 0)), notices)
    }

    @Test fun rememberKeepsOnlyAPasswordTheHostChecked() {
        connect()
        assertTrue(controller.unlock("wrong", null, remember = true))
        result(ok = false, invalidPassword = true)
        assertFalse(credentials.hasPassword(device))

        assertTrue(controller.unlock("unchecked", null, remember = true))
        result(ok = true, alreadyUnlocked = true)
        assertFalse(credentials.hasPassword(device))

        assertTrue(controller.unlock("right", "carol", remember = true))
        result(ok = true)
        assertEquals("right", credentials.load(device)?.password)
        assertEquals("carol", credentials.load(device)?.username)
        assertTrue(credentials.isAutoUnlockEnabled(device))
        assertEquals(
            listOf(DesktopUnlockNotice.Failed(null, true, 0), DesktopUnlockNotice.Remembered),
            notices,
        )

        assertTrue(controller.unlock("other", null, remember = false))
        result(ok = true)
        assertEquals("right", credentials.load(device)?.password)
    }

    @Test fun theAutomaticAnswerDoesNotVouchForATypedPassword() {
        savedWithSwitchOn()
        connect()
        assertTrue(controller.unlock("typed", null, remember = true))
        result(ok = true)
        assertEquals("hunter2", credentials.load(device)?.password)
        // By now the host is unlocked, so it answers the typed request without checking it.
        result(ok = true, alreadyUnlocked = true)
        assertEquals("hunter2", credentials.load(device)?.password)
        assertEquals(listOf<DesktopUnlockNotice>(DesktopUnlockNotice.AutoUnlocked), notices)
    }

    @Test fun manualUnlockNeedsAControllableSessionAndAPassword() {
        assertFalse(controller.unlock("", null, remember = false))
        inputs = inputs!!.copy(watchOnly = true)
        assertFalse(controller.unlock("pw", null, remember = false))
        inputs = null
        assertFalse(controller.unlock("pw", null, remember = false))
        inputs = DesktopUnlockInputs(device, false, AutoUnlockSurface.Desktop, lockedScreen, null, PrivacyStateModel(), false, true)
        sendError = "当前无活动会话"
        assertFalse(controller.unlock("pw", null, remember = true))
        assertTrue(sent.isEmpty())
        // Nothing was sent, so an answer that shows up belongs to nobody.
        result(ok = true)
        assertFalse(credentials.hasPassword(device))
        assertTrue(notices.isEmpty())
    }

    @Test fun usingTheSavedPasswordOnRequestRemovesItWhenRejected() {
        credentials.save(device, "stale")
        connect()
        controller.unlockWithSaved()
        assertEquals("stale", sent.single().getString("password"))
        result(ok = false, invalidPassword = true)
        assertEquals(listOf<DesktopUnlockNotice>(DesktopUnlockNotice.SavedPasswordInvalid), notices)
        assertFalse(credentials.hasPassword(device))
    }

    @Test fun aTypoWhileTheConfirmationIsPendingKeepsTheSavedPassword() {
        savedWithSwitchOn()
        gate = UnlockGate.AskUser
        connect()
        val token = controller.state.value.authToken
        assertTrue(controller.unlock("typo", null, remember = false))
        result(ok = false, invalidPassword = true)
        assertEquals("hunter2", credentials.load(device)?.password)
        assertEquals(AutoUnlockStage.NeedsAuth, stage)

        // Typing the right one makes the pending automatic attempt pointless.
        assertTrue(controller.unlock("hunter2", null, remember = false))
        result(ok = true)
        assertEquals(AutoUnlockStage.Idle, stage)
        controller.onUserAuth(token, granted = true)
        assertEquals(2, sent.size)
    }

    @Test fun anActivePrivacyCurtainIsRaisedAgainAfterTheUnlock() {
        savedWithSwitchOn()
        inputs = inputs!!.copy(privacy = PrivacyStateModel(mode = "privacy", preset = "preset-2"))
        connect()
        val privacy = sent[0].getJSONObject("privacyAfterUnlock")
        assertEquals("privacy", privacy.getString("mode"))
        assertEquals("preset-2", privacy.getString("preset"))

        inputs = inputs!!.copy(privacy = PrivacyStateModel(mode = "black", supported = false))
        assertTrue(controller.unlock("pw", null, remember = false))
        assertFalse(sent[1].has("privacyAfterUnlock"))
    }

    @Test fun aLockTheUserAskedForSurvivesReconnectsButNotANewSession() {
        savedWithSwitchOn()
        controller.onSessionOpened()
        controller.onUserLockedRemoteScreen()
        controller.evaluate()
        controller.onReconnected()
        controller.evaluate()
        assertTrue(sent.isEmpty())
        connect()
        assertEquals(1, sent.size)
    }

    @Test fun aHostThatLocksMidSessionIsLeftLocked() {
        savedWithSwitchOn()
        controller.onSessionOpened()
        screen(lockedScreen.copy(locked = false))
        screen(lockedScreen)
        assertTrue(sent.isEmpty())

        // Older hosts report an open terminal lock instead of an unlocked screen.
        controller.onSessionOpened()
        inputs = inputs!!.copy(terminalLock = TerminalLockStateModel(required = false, unlocked = true))
        screen(null)
        screen(lockedScreen)
        assertTrue(sent.isEmpty())

        // Before either report arrives nothing is known, and a locked screen is a first sighting.
        controller.onSessionOpened()
        inputs = inputs!!.copy(terminalLock = null)
        screen(null)
        screen(lockedScreen)
        assertEquals(1, sent.size)
    }

    @Test fun aSessionThatEndsWhileUnlockingLeavesNoBannerBehind() {
        savedWithSwitchOn()
        connect()
        controller.onSessionClosed()
        assertEquals(DesktopUnlockUiState(), controller.state.value)
        result(ok = false, invalidPassword = true)
        assertTrue(credentials.hasPassword(device))
        assertTrue(notices.isEmpty())
    }

    @Test fun onlyALiveSessionToTheSameDeviceCanCheckAPassword() = runTest {
        assertNull(controller.verifyOnline(device, "pw"))
        bridged = true
        assertNull(controller.verifyOnline(device, "pw"))
        peerVerifies = true
        assertNull(controller.verifyOnline("123456789", "pw"))
        inputs = inputs!!.copy(watchOnly = true)
        assertNull(controller.verifyOnline(device, "pw"))
        inputs = null
        assertNull(controller.verifyOnline(device, "pw"))
        assertTrue(sent.isEmpty())
    }

    @Test fun theHostAnswersAPasswordCheck() = runTest {
        bridged = true
        peerVerifies = true
        val accepted = async(UnconfinedTestDispatcher(testScheduler)) { controller.verifyOnline("604-928-235", "pw") }
        assertEquals(listOf("verify_system_password"), types)
        assertEquals("pw", sent[0].getString("password"))
        assertEquals("alice", sent[0].getString("username"))
        // One check at a time.
        assertEquals(PasswordCheck.Rejected(null), controller.verifyOnline(device, "other"))
        controller.onVerifyResult(ok = true, invalidPassword = false, error = null)
        assertEquals(PasswordCheck.Verified, accepted.await())

        val refused = async(UnconfinedTestDispatcher(testScheduler)) { controller.verifyOnline(device, "bad") }
        controller.onVerifyResult(ok = false, invalidPassword = true, error = "wrong")
        assertEquals(PasswordCheck.Rejected("wrong", invalidPassword = true), refused.await())

        sendError = "unsupported"
        assertEquals(PasswordCheck.Rejected("unsupported"), controller.verifyOnline(device, "pw"))
    }

    @Test fun aCheckThatTimesOutDoesNotAnswerTheNextOne() = runTest {
        bridged = true
        peerVerifies = true
        val slow = async(UnconfinedTestDispatcher(testScheduler)) { controller.verifyOnline(device, "first") }
        advanceTimeBy(8_001)
        assertEquals(PasswordCheck.TimedOut, slow.await())

        val next = async(UnconfinedTestDispatcher(testScheduler)) { controller.verifyOnline(device, "second") }
        controller.onVerifyResult(ok = true, invalidPassword = false, error = null)
        assertFalse(next.isCompleted)
        controller.onVerifyResult(ok = false, invalidPassword = true, error = null)
        assertEquals(PasswordCheck.Rejected(null, invalidPassword = true), next.await())
    }

    @Test fun aReconnectEndsAPendingCheck() = runTest {
        bridged = true
        peerVerifies = true
        val pending = async(UnconfinedTestDispatcher(testScheduler)) { controller.verifyOnline(device, "pw") }
        controller.onReconnected()
        assertEquals(PasswordCheck.Rejected(null), pending.await())
    }
}
