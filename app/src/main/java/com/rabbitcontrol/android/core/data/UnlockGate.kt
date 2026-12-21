package com.rabbitcontrol.android.core.data

import android.content.Context
import androidx.biometric.BiometricManager

/** Who may use a saved device password without typing it. */
enum class UnlockGate {
    /** App Lock is on, and being in the app means it was passed. */
    Open,

    /** No App Lock: the user confirms with biometrics or the device credential each time. */
    AskUser,

    /** Neither is set up, so saved passwords stay unused. */
    Unavailable;

    companion object {
        /** The one combination with a device-credential fallback that every supported API level accepts. */
        const val AUTHENTICATORS =
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL

        fun of(context: Context, appLock: AppLockUiState): UnlockGate = when {
            appLock.enabled -> Open
            BiometricManager.from(context).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS -> AskUser
            else -> Unavailable
        }
    }
}
