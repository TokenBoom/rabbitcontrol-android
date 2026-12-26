package com.rabbitcontrol.android.core.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ported from core's `auto_unlock_tests.rs`, so the Kotlin machine keeps the same rules. */
class AutoDesktopUnlockMachineTest {
    private val locked = AutoUnlockContext(
        clientLocked = false,
        authenticated = true,
        watchOnly = false,
        surface = AutoUnlockSurface.Desktop,
        screenStateConfirmed = true,
        screenLocked = true,
        loginWindow = false,
        supportsDesktopUnlock = true,
        autoUnlockEnabled = true,
        hasSavedPassword = true,
        manualInFlight = false,
        cooldownActive = false,
    )

    @Test fun unconfirmedInitialScreenStateDoesNotLatchSeenUnlocked() {
        val m = AutoDesktopUnlockMachine(1)
        // Before the first HostScreenState the default "not locked" must not count as seen unlocked.
        assertNull(m.evaluate(locked.copy(screenStateConfirmed = false, screenLocked = false)))
        assertEquals(1L, m.evaluate(locked)?.handleGen)
    }

    @Test fun triggersOnceOnLockedDesktopAndWindowModeButNotToolsOnly() {
        val m = AutoDesktopUnlockMachine(1)
        val tools = locked.copy(surface = AutoUnlockSurface.ToolsOnly)
        assertNull(m.evaluate(tools))
        assertFalse(m.inFlight)
        // An unlocked screen seen from a headless tools session does not block a later desktop view.
        assertNull(m.evaluate(tools.copy(screenLocked = false)))

        val window = locked.copy(surface = AutoUnlockSurface.WindowMode)
        val attempt = m.evaluate(window)!!
        assertEquals(1L, attempt.handleGen)
        assertTrue(attempt.seq > 0)
        assertEquals(AutoUnlockPhase.LoadingCredential, m.phase)
        assertTrue(m.tryCommitDispatch(attempt, window))
        assertEquals(AutoUnlockPhase.AwaitingHostResult, m.phase)
        assertNull(m.evaluate(window))
    }

    @Test fun manualTypoDuringCredentialLoadNeverDeletesSavedPassword() {
        val m = AutoDesktopUnlockMachine(1)
        val attempt = m.evaluate(locked)!!
        val typo = m.onUnlockResult(ok = false, alreadyUnlocked = false, invalidPassword = true)
        assertFalse(typo.wasAuto)
        assertFalse(typo.deleteSavedPassword)
        assertEquals(AutoUnlockPhase.LoadingCredential, m.phase)

        // A manual unlock that succeeds voids the pending automatic one.
        val manual = m.onUnlockResult(ok = true, alreadyUnlocked = false, invalidPassword = false)
        assertFalse(manual.wasAuto)
        assertFalse(manual.deleteSavedPassword)
        assertEquals(AutoUnlockPhase.Idle, m.phase)
        assertFalse(m.tryCommitDispatch(attempt, locked))
    }

    @Test fun neverReunlocksAfterMidSessionLockOrExplicitLockScreen() {
        // The host was seen unlocked and then locked itself.
        val m = AutoDesktopUnlockMachine(1)
        assertNull(m.evaluate(locked.copy(screenLocked = false)))
        assertNull(m.evaluate(locked))

        // The user locked the host. A reconnect must not undo that, a new session may.
        val m2 = AutoDesktopUnlockMachine(1)
        m2.onUserLockedRemoteScreen()
        assertNull(m2.evaluate(locked))
        m2.onReconnected(2)
        assertNull(m2.evaluate(locked))
        m2.resetForNewSession(3)
        assertEquals(3L, m2.evaluate(locked)?.handleGen)
    }

    @Test fun invalidPasswordAfterCommitDeletesSavedPasswordAndPreventsRetryLoop() {
        val m = AutoDesktopUnlockMachine(7)
        val attempt = m.evaluate(locked)!!
        assertTrue(m.tryCommitDispatch(attempt, locked))
        val result = m.onUnlockResult(ok = false, alreadyUnlocked = false, invalidPassword = true)
        assertTrue(result.wasAuto)
        assertTrue(result.deleteSavedPassword)
        assertFalse(m.inFlight)
        assertNull(m.evaluate(locked))
    }

    @Test fun nonPasswordFailureKeepsSavedPasswordIntact() {
        val m = AutoDesktopUnlockMachine(1)
        val attempt = m.evaluate(locked)!!
        assertTrue(m.tryCommitDispatch(attempt, locked))
        val result = m.onUnlockResult(ok = false, alreadyUnlocked = false, invalidPassword = false)
        assertTrue(result.wasAuto)
        assertFalse(result.deleteSavedPassword)
        assertFalse(m.inFlight)
        assertNull(m.evaluate(locked))
    }

    @Test fun cancelDistinguishesPreDispatchAndWireCancelAndGuardsAba() {
        val m = AutoDesktopUnlockMachine(1)
        val first = m.evaluate(locked)!!
        // Cancelled while the credential is still being read: nothing reached the host.
        val early = m.onCancel()
        assertTrue(early.wasInFlight)
        assertFalse(early.sendWireCancel)
        assertFalse(m.inFlight)
        assertFalse(m.tryCommitDispatch(first, locked))
        assertFalse(m.onDispatchAborted(first))

        // Cancelled after dispatch: the host has to be told.
        m.onReconnected(2)
        val second = m.evaluate(locked)!!
        assertEquals(2L, second.handleGen)
        assertTrue(m.tryCommitDispatch(second, locked))
        val late = m.onCancel()
        assertTrue(late.wasInFlight)
        assertTrue(late.sendWireCancel)
        assertFalse(m.inFlight)

        // The app locked while the credential was loading.
        m.onReconnected(3)
        val third = m.evaluate(locked)!!
        assertFalse(m.tryCommitDispatch(third, locked.copy(clientLocked = true)))
        assertTrue(m.onDispatchAborted(third))
        assertFalse(m.inFlight)
    }

    @Test fun everySecurityGateBlocksTheAttempt() {
        val gates = mapOf(
            "clientLocked" to locked.copy(clientLocked = true),
            "unauthenticated" to locked.copy(authenticated = false),
            "watchOnly" to locked.copy(watchOnly = true),
            "unconfirmed" to locked.copy(screenStateConfirmed = false),
            "loginWindow" to locked.copy(loginWindow = true),
            "unsupported" to locked.copy(supportsDesktopUnlock = false),
            "disabled" to locked.copy(autoUnlockEnabled = false),
            "noSavedPassword" to locked.copy(hasSavedPassword = false),
            "manualInFlight" to locked.copy(manualInFlight = true),
            "cooldown" to locked.copy(cooldownActive = true),
        )
        for ((name, ctx) in gates) {
            assertNull("gate $name must block auto-unlock", AutoDesktopUnlockMachine(1).evaluate(ctx))
        }
        assertNotNull(AutoDesktopUnlockMachine(1).evaluate(locked))
    }
}
