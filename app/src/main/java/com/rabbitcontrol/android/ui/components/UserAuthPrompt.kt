package com.rabbitcontrol.android.ui.components

import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.data.AppLockUiState
import com.rabbitcontrol.android.core.data.UnlockGate
import com.rabbitcontrol.android.core.i18n.AppStrings

/** Asks the user to confirm with biometrics or the device credential. Anything but success is a "no". */
internal fun confirmUser(
    activity: FragmentActivity,
    title: String,
    subtitle: String,
    onResult: (Boolean) -> Unit,
): BiometricPrompt {
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult(true)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onResult(false)
        },
    )
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setSubtitle(subtitle)
        .setAllowedAuthenticators(UnlockGate.AUTHENTICATORS)
        .build()
    runCatching { prompt.authenticate(info) }.onFailure { onResult(false) }
    return prompt
}

/** Runs [onGranted] once the user has passed whatever guards the saved device passwords. */
internal fun FragmentActivity.passUnlockGate(
    appLock: AppLockUiState,
    title: String,
    subtitle: String,
    onGranted: () -> Unit,
) {
    when (UnlockGate.of(this, appLock)) {
        UnlockGate.Open -> onGranted()
        UnlockGate.AskUser -> confirmUser(this, title, subtitle) { if (it) onGranted() }
        UnlockGate.Unavailable -> RabbitToast.warning(
            AppStrings.get(R.string.unlock_gate_unavailable, "请先设置手机锁屏或开启应用锁，再保存和使用设备密码"),
        )
    }
}
