package com.rabbitcontrol.android.core.session

import androidx.compose.runtime.Immutable
import com.rabbitcontrol.android.core.data.DeviceCredentialStore
import com.rabbitcontrol.android.core.data.SavedDeviceCredential
import com.rabbitcontrol.android.core.data.UnlockGate
import com.rabbitcontrol.android.core.nativebridge.PrivacyStateModel
import com.rabbitcontrol.android.core.nativebridge.TerminalLockStateModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

enum class AutoUnlockStage { Idle, NeedsAuth, Unlocking }

@Immutable
data class DesktopUnlockUiState(
    val stage: AutoUnlockStage = AutoUnlockStage.Idle,
    /** Names the confirmation being asked for while [stage] is [AutoUnlockStage.NeedsAuth]. */
    val authToken: Long = 0,
    /** Whether cancelling still stops the host from typing the password. */
    val canCancel: Boolean = false,
)

internal sealed interface DesktopUnlockNotice {
    data object AutoUnlocked : DesktopUnlockNotice
    data object Remembered : DesktopUnlockNotice

    /** The host rejected the saved password, which has been removed. */
    data object SavedPasswordInvalid : DesktopUnlockNotice
    data class Failed(val error: String?, val invalidPassword: Boolean, val retryAfterSecs: Int) : DesktopUnlockNotice
}

sealed interface PasswordCheck {
    data object Verified : PasswordCheck
    data class Rejected(val error: String?, val invalidPassword: Boolean = false) : PasswordCheck
    data object TimedOut : PasswordCheck
}

/** What the unlock rules need to know about the running session. */
internal data class DesktopUnlockInputs(
    val targetId: String,
    val watchOnly: Boolean,
    val surface: AutoUnlockSurface,
    val screen: HostScreenStateModel?,
    /** Null until the host has reported it on this connection. */
    val terminalLock: TerminalLockStateModel?,
    val privacy: PrivacyStateModel,
    val clientLocked: Boolean,
    val authenticated: Boolean,
)

/**
 * Unlocks the host's lock screen with its system password: automatically on connect for devices
 * that have it saved and switched on, or with what the user types. Passwords only travel inside
 * the session command and are never part of the published state.
 */
internal class DesktopUnlockController(
    private val credentials: DeviceCredentialStore,
    private val scope: CoroutineScope,
    /** Sends a session command. Throws when core rejects it. */
    private val send: (JSONObject) -> Unit,
    /** Null unless a session is streaming. */
    private val inputs: () -> DesktopUnlockInputs?,
    private val gate: () -> UnlockGate,
    /** Whether the loaded core forwards `cancel_desktop_unlock` and `verify_system_password`. */
    private val bridged: () -> Boolean,
    private val peerVerifiesPasswords: () -> Boolean,
    private val notify: (DesktopUnlockNotice) -> Unit,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val machine = AutoDesktopUnlockMachine(0)
    private var pendingAuth: AutoUnlockAttempt? = null
    private var manualInFlight = false
    private var savedInFlight = false
    private var remember: SavedDeviceCredential? = null
    private var cooldownUntilMs = 0L

    // The host answers every request, cancelled or timed out ones included. Their replies must not
    // be taken for the answer to a later one.
    private var orphanedResults = 0
    private var orphanedChecks = 0
    private var check: CompletableDeferred<PasswordCheck>? = null

    private val _state = MutableStateFlow(DesktopUnlockUiState())
    val state: StateFlow<DesktopUnlockUiState> = _state.asStateFlow()

    @Synchronized
    fun onSessionOpened() {
        dropInFlight()
        machine.resetForNewSession(machine.handleGen + 1)
        cooldownUntilMs = 0
        publish()
    }

    /** Same session on a new connection. A lock the user asked for stays in force. */
    @Synchronized
    fun onReconnected() {
        dropInFlight()
        machine.onReconnected(machine.handleGen + 1)
        publish()
    }

    @Synchronized
    fun onSessionClosed() {
        dropInFlight()
        machine.onCancel()
        publish()
    }

    @Synchronized
    fun onUserLockedRemoteScreen() {
        machine.onUserLockedRemoteScreen()
        publish()
    }

    /** Call whenever the session, the host's lock state, App Lock or the saved credentials change. */
    @Synchronized
    fun evaluate() {
        val input = inputs() ?: return
        val attempt = machine.evaluate(context(input, credentials.hasPassword(input.targetId)))
        if (attempt != null) {
            when (gate()) {
                UnlockGate.Open -> dispatch(attempt, input.targetId)
                UnlockGate.AskUser -> pendingAuth = attempt
                UnlockGate.Unavailable -> machine.onDispatchAborted(attempt)
            }
        }
        publish()
    }

    /** The user's answer to the confirmation named by [DesktopUnlockUiState.authToken]. */
    @Synchronized
    fun onUserAuth(token: Long, granted: Boolean) {
        val attempt = pendingAuth?.takeIf { it.seq == token } ?: return
        pendingAuth = null
        val target = inputs()?.targetId
        if (granted && target != null) dispatch(attempt, target) else machine.onDispatchAborted(attempt)
        publish()
    }

    @Synchronized
    fun cancelAuto() {
        pendingAuth = null
        if (machine.onCancel().sendWireCancel) {
            orphanedResults++
            if (bridged()) runCatching { send(JSONObject().put("type", "cancel_desktop_unlock")) }
        }
        publish()
    }

    /** Sends what the user typed. With [remember] it is saved once the host has accepted it. */
    @Synchronized
    fun unlock(password: String, username: String?, remember: Boolean): Boolean {
        val input = inputs() ?: return false
        if (password.isEmpty() || input.watchOnly || !sendUnlock(input, password, username)) return false
        manualInFlight = true
        savedInFlight = false
        this.remember = SavedDeviceCredential(password, username).takeIf { remember }
        publish()
        return true
    }

    /** Sends the saved password on request. The caller has already passed the [UnlockGate]. */
    fun unlockWithSaved() {
        val target = synchronized(this) { inputs()?.targetId } ?: return
        scope.launch {
            val credential = credentials.load(target)
            synchronized(this@DesktopUnlockController) {
                val input = inputs()?.takeIf { it.targetId == target && !it.watchOnly }
                if (credential == null || input == null || !sendUnlock(input, credential.password, credential.username)) {
                    notify(DesktopUnlockNotice.Failed(null, invalidPassword = false, retryAfterSecs = 0))
                    return@launch
                }
                manualInFlight = true
                savedInFlight = true
                remember = null
                publish()
            }
        }
    }

    @Synchronized
    fun onUnlockResult(result: DesktopUnlockResultModel) {
        val disposition = machine.onUnlockResult(result.ok, result.alreadyUnlocked, result.invalidPassword)
        cooldownUntilMs = if (result.ok) 0 else nowMs() + result.retryAfterSecs * 1000L
        if (!disposition.wasAuto && orphanedResults > 0) {
            orphanedResults--
            publish()
            return
        }
        val expected = disposition.wasAuto || manualInFlight
        val usedSaved = disposition.wasAuto || savedInFlight
        val typed = remember.takeIf { !disposition.wasAuto }
        if (!disposition.wasAuto) {
            manualInFlight = false
            savedInFlight = false
            remember = null
        }
        val target = inputs()?.targetId
        when {
            // "Already unlocked" means the host never checked the password, so it is not kept.
            // The keystore can be slow, and this runs on the thread that delivers session updates.
            result.ok && !result.alreadyUnlocked && typed != null && target != null -> scope.launch {
                if (credentials.save(target, typed.password, typed.username)) {
                    credentials.setAutoUnlock(target, true)
                    notify(DesktopUnlockNotice.Remembered)
                }
            }
            result.ok -> if (disposition.wasAuto && !result.alreadyUnlocked) notify(DesktopUnlockNotice.AutoUnlocked)
            usedSaved && result.invalidPassword && target != null -> {
                credentials.clear(target)
                notify(DesktopUnlockNotice.SavedPasswordInvalid)
            }
            expected -> notify(
                DesktopUnlockNotice.Failed(result.error, result.invalidPassword, result.retryAfterSecs),
            )
        }
        publish()
    }

    /**
     * Asks the host of the running session whether [password] is its login password, without
     * touching the lock screen. Null when no session to [deviceId] can do that.
     */
    suspend fun verifyOnline(deviceId: String, password: String): PasswordCheck? {
        val waiter = synchronized(this) {
            val input = inputs() ?: return null
            val sameDevice = credentials.keyOf(deviceId)?.let { it == credentials.keyOf(input.targetId) } == true
            if (!sameDevice || input.watchOnly || !bridged() || !peerVerifiesPasswords()) return null
            if (check != null) return PasswordCheck.Rejected(null)
            val command = JSONObject().put("type", "verify_system_password").put("password", password)
            input.screen?.username?.let { command.put("username", it) }
            runCatching { send(command) }.onFailure { return PasswordCheck.Rejected(it.message) }
            CompletableDeferred<PasswordCheck>().also { check = it }
        }
        return withTimeoutOrNull(VERIFY_TIMEOUT_MS) { waiter.await() } ?: synchronized(this) {
            if (check === waiter) {
                check = null
                orphanedChecks++
            }
            PasswordCheck.TimedOut
        }
    }

    @Synchronized
    fun onVerifyResult(ok: Boolean, invalidPassword: Boolean, error: String?) {
        if (orphanedChecks > 0) {
            orphanedChecks--
            return
        }
        check?.complete(if (ok) PasswordCheck.Verified else PasswordCheck.Rejected(error, invalidPassword))
        check = null
    }

    private fun dispatch(attempt: AutoUnlockAttempt, targetId: String) {
        scope.launch {
            val credential = credentials.load(targetId)
            synchronized(this@DesktopUnlockController) {
                val input = inputs()?.takeIf { it.targetId == targetId }
                val sent = credential != null && input != null &&
                    machine.tryCommitDispatch(attempt, context(input, hasSavedPassword = true)) &&
                    sendUnlock(input, credential.password, credential.username)
                if (!sent) machine.onDispatchAborted(attempt)
                publish()
            }
        }
    }

    private fun sendUnlock(input: DesktopUnlockInputs, password: String, username: String?): Boolean {
        val command = JSONObject().put("type", "desktop_unlock").put("password", password)
        (username ?: input.screen?.username)?.trim()?.takeIf { it.isNotEmpty() }?.let { command.put("username", it) }
        // A privacy curtain cannot cover a lock screen, so the host raises it right after unlocking.
        val privacy = input.privacy
        if (privacy.supported && (privacy.mode == "privacy" || privacy.mode == "black")) {
            command.put("privacyAfterUnlock", JSONObject().put("mode", privacy.mode).put("preset", privacy.preset))
        }
        return runCatching { send(command) }.isSuccess
    }

    private fun context(input: DesktopUnlockInputs, hasSavedPassword: Boolean): AutoUnlockContext {
        val screen = input.screen
        // Older hosts send no HostScreenState while unlocked, only an open terminal lock.
        val unlockedByOlderHost = screen == null && input.terminalLock?.let { !it.required && it.unlocked } == true
        return AutoUnlockContext(
            clientLocked = input.clientLocked,
            authenticated = input.authenticated,
            watchOnly = input.watchOnly,
            surface = input.surface,
            screenStateConfirmed = screen != null || unlockedByOlderHost,
            screenLocked = screen?.locked == true,
            loginWindow = screen?.loginWindow == true,
            supportsDesktopUnlock = screen?.supportsDesktopUnlock == true,
            autoUnlockEnabled = credentials.isAutoUnlockEnabled(input.targetId),
            hasSavedPassword = hasSavedPassword,
            manualInFlight = manualInFlight,
            cooldownActive = nowMs() < cooldownUntilMs,
        )
    }

    private fun dropInFlight() {
        pendingAuth = null
        manualInFlight = false
        savedInFlight = false
        remember = null
        orphanedResults = 0
        orphanedChecks = 0
        check?.complete(PasswordCheck.Rejected(null))
        check = null
    }

    private fun publish() {
        if (!machine.inFlight) pendingAuth = null
        val stage = when {
            !machine.inFlight -> AutoUnlockStage.Idle
            pendingAuth != null -> AutoUnlockStage.NeedsAuth
            else -> AutoUnlockStage.Unlocking
        }
        _state.value = DesktopUnlockUiState(
            stage = stage,
            authToken = pendingAuth?.seq ?: 0,
            canCancel = machine.phase == AutoUnlockPhase.AwaitingHostResult && bridged(),
        )
    }

    private companion object {
        const val VERIFY_TIMEOUT_MS = 8_000L
    }
}
