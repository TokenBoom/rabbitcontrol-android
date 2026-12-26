package com.rabbitcontrol.android.core.session

internal enum class AutoUnlockSurface(val eligible: Boolean) {
    Desktop(true),
    WindowMode(true),

    /** Files, terminal and port mapping only. The physical desktop must stay untouched. */
    ToolsOnly(false),
}

internal enum class AutoUnlockPhase { Idle, LoadingCredential, AwaitingHostResult }

internal data class AutoUnlockContext(
    val clientLocked: Boolean,
    val authenticated: Boolean,
    val watchOnly: Boolean,
    val surface: AutoUnlockSurface,
    /** False until the host has reported its lock state, so the default is not taken for "unlocked". */
    val screenStateConfirmed: Boolean,
    val screenLocked: Boolean,
    val loginWindow: Boolean,
    val supportsDesktopUnlock: Boolean,
    val autoUnlockEnabled: Boolean,
    val hasSavedPassword: Boolean,
    val manualInFlight: Boolean,
    val cooldownActive: Boolean,
)

/** Identifies one automatic attempt. A stale one never dispatches. */
internal data class AutoUnlockAttempt(val handleGen: Long, val seq: Long)

internal data class AutoUnlockCancel(val wasInFlight: Boolean, val sendWireCancel: Boolean)

internal data class AutoUnlockDisposition(val wasAuto: Boolean, val deleteSavedPassword: Boolean)

/**
 * Kotlin mirror of core's `AutoDesktopUnlockMachine` (v0.2.94), which the JNI bridge does not
 * expose. It unlocks at most once per connection, and only a lock screen the session started on.
 */
internal class AutoDesktopUnlockMachine(handleGen: Long) {
    var handleGen = handleGen
        private set
    var phase = AutoUnlockPhase.Idle
        private set
    private var seq = 0L
    private var activeSeq = 0L
    private var seenUnlockedOnDesktop = false
    private var userLockedInSession = false
    private var attemptedForGen = false

    val inFlight get() = phase != AutoUnlockPhase.Idle

    fun resetForNewSession(handleGen: Long) {
        onReconnected(handleGen)
        userLockedInSession = false
    }

    /** A reconnect may find the host locked again, but never overrides a lock the user asked for. */
    fun onReconnected(nextHandleGen: Long) {
        handleGen = nextHandleGen
        seenUnlockedOnDesktop = false
        attemptedForGen = false
        invalidate()
    }

    fun onUserLockedRemoteScreen() {
        userLockedInSession = true
        invalidate()
    }

    fun onCancel(): AutoUnlockCancel {
        val before = phase
        attemptedForGen = true
        invalidate()
        return AutoUnlockCancel(
            wasInFlight = before != AutoUnlockPhase.Idle,
            sendWireCancel = before == AutoUnlockPhase.AwaitingHostResult,
        )
    }

    fun evaluate(ctx: AutoUnlockContext): AutoUnlockAttempt? {
        if (ctx.surface.eligible && ctx.screenStateConfirmed && !ctx.screenLocked && !ctx.loginWindow) {
            seenUnlockedOnDesktop = true
            if (inFlight) invalidate()
            return null
        }
        if (!ctx.allows() || !ctx.hasSavedPassword || seenUnlockedOnDesktop || attemptedForGen || inFlight) return null
        attemptedForGen = true
        phase = AutoUnlockPhase.LoadingCredential
        activeSeq = ++seq
        return AutoUnlockAttempt(handleGen, activeSeq)
    }

    /** Re-checks the gates once the credential is in hand. Only then may the request be sent. */
    fun tryCommitDispatch(attempt: AutoUnlockAttempt, ctx: AutoUnlockContext): Boolean {
        val valid = isCurrent(attempt) && phase == AutoUnlockPhase.LoadingCredential && ctx.allows()
        if (valid) phase = AutoUnlockPhase.AwaitingHostResult
        return valid
    }

    /** The attempt stays counted, so a failed read does not retry in a loop. */
    fun onDispatchAborted(attempt: AutoUnlockAttempt): Boolean {
        if (!isCurrent(attempt) || !inFlight) return false
        phase = AutoUnlockPhase.Idle
        activeSeq = 0
        return true
    }

    /**
     * A result belongs to the automatic attempt only while its request is on the wire. One that
     * arrives during the credential load answers a password the user typed.
     */
    fun onUnlockResult(ok: Boolean, alreadyUnlocked: Boolean, invalidPassword: Boolean): AutoUnlockDisposition {
        val unlocked = ok || alreadyUnlocked
        val wasAuto = phase == AutoUnlockPhase.AwaitingHostResult
        if (wasAuto) {
            phase = AutoUnlockPhase.Idle
            activeSeq = 0
        } else if (unlocked && phase == AutoUnlockPhase.LoadingCredential) {
            invalidate()
        }
        if (unlocked) {
            seenUnlockedOnDesktop = true
            userLockedInSession = false
        }
        return AutoUnlockDisposition(wasAuto, deleteSavedPassword = wasAuto && !ok && invalidPassword)
    }

    private fun AutoUnlockContext.allows() =
        !clientLocked && authenticated && !watchOnly && surface.eligible && screenStateConfirmed && screenLocked &&
            !loginWindow && supportsDesktopUnlock && autoUnlockEnabled && !userLockedInSession && !manualInFlight &&
            !cooldownActive

    private fun isCurrent(attempt: AutoUnlockAttempt) =
        attempt.handleGen == handleGen && attempt.seq == activeSeq && attempt.seq != 0L

    private fun invalidate() {
        phase = AutoUnlockPhase.Idle
        seq++
        activeSeq = 0
    }
}
