package com.rabbitcontrol.android.ui.session

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.data.AppLockStore
import com.rabbitcontrol.android.core.data.DeviceCredentialStore
import com.rabbitcontrol.android.core.data.UnlockGate
import com.rabbitcontrol.android.core.session.AutoUnlockStage
import com.rabbitcontrol.android.ui.components.RabbitDialog
import com.rabbitcontrol.android.ui.components.RabbitTextField
import com.rabbitcontrol.android.ui.components.confirmUser
import com.rabbitcontrol.android.ui.components.passUnlockGate
import com.rabbitcontrol.android.ui.theme.RabbitRadius
import com.rabbitcontrol.android.ui.theme.SessionPalette
import org.koin.compose.koinInject

/**
 * Progress of the automatic unlock. It also runs the confirmation the unlock waits for when no App
 * Lock guards the saved password.
 */
@Composable
internal fun AutoUnlockBanner(viewModel: SessionViewModel, modifier: Modifier = Modifier) {
    val unlock by viewModel.desktopUnlock.collectAsStateWithLifecycle()
    val session by viewModel.sessionState.collectAsStateWithLifecycle()
    val activity = LocalActivity.current as? FragmentActivity
    if (unlock.stage == AutoUnlockStage.NeedsAuth) {
        val title = stringResource(R.string.unlock_prompt_title)
        val subtitle = stringResource(R.string.unlock_prompt_auto, session.deviceName.ifBlank { session.targetId })
        DisposableEffect(unlock.authToken) {
            val token = unlock.authToken
            val prompt = activity?.let { confirmUser(it, title, subtitle) { ok -> viewModel.confirmAutoUnlock(token, ok) } }
            if (prompt == null) viewModel.confirmAutoUnlock(token, false)
            onDispose { prompt?.cancelAuthentication() }
        }
    }
    if (unlock.stage == AutoUnlockStage.Idle) return
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(RabbitRadius.Pill))
            .background(SessionPalette.chromeElevated)
            .border(1.dp, SessionPalette.borderSubtle, RoundedCornerShape(RabbitRadius.Pill))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(color = SessionPalette.accentText, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            stringResource(
                if (unlock.stage == AutoUnlockStage.NeedsAuth) R.string.unlock_auto_confirm else R.string.unlock_auto_banner,
            ),
            color = SessionPalette.text,
            fontSize = 13.sp,
        )
        if (unlock.canCancel) {
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                stringResource(R.string.common_cancel),
                color = SessionPalette.accentText,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(onClick = viewModel::cancelAutoUnlock),
            )
        }
    }
}

/** Unlocks the host with a typed password, or with the saved one. */
@Composable
internal fun DesktopUnlockDialog(viewModel: SessionViewModel, onDismiss: () -> Unit) {
    val credentials: DeviceCredentialStore = koinInject()
    val appLockStore: AppLockStore = koinInject()
    val session by viewModel.sessionState.collectAsStateWithLifecycle()
    val screen by viewModel.hostScreenState.collectAsStateWithLifecycle()
    val saved by credentials.saved.collectAsStateWithLifecycle()
    val appLock by appLockStore.state.collectAsStateWithLifecycle()
    val activity = LocalActivity.current as? FragmentActivity
    val guarded = remember(activity, appLock.enabled) {
        activity != null && UnlockGate.of(activity, appLock) != UnlockGate.Unavailable
    }
    val hasSaved = credentials.keyOf(session.targetId)?.let { it in saved } == true
    val promptTitle = stringResource(R.string.unlock_prompt_title)
    val promptSubtitle = stringResource(R.string.unlock_prompt_auto, session.deviceName.ifBlank { session.targetId })
    var password by remember { mutableStateOf("") }
    var rememberPassword by remember { mutableStateOf(false) }
    RabbitDialog(
        title = stringResource(R.string.wm_unlock_title),
        message = screen?.username?.let { stringResource(R.string.wm_unlock_user, it) },
        confirmLabel = stringResource(R.string.wm_unlock),
        dismissLabel = stringResource(R.string.common_cancel),
        confirmEnabled = password.isNotEmpty(),
        darkSessionStyle = true,
        onDismissRequest = onDismiss,
        onConfirm = {
            viewModel.unlockDesktop(password, screen?.username, rememberPassword && guarded)
            onDismiss()
        },
    ) {
        Column {
            RabbitTextField(
                value = password,
                onValueChange = { password = it },
                placeholder = stringResource(R.string.term_unlock_pw_hint),
                isPassword = true,
                modifier = Modifier.fillMaxWidth(),
            )
            // Without App Lock or a screen lock nothing would guard the saved password.
            if (guarded) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { rememberPassword = !rememberPassword },
                ) {
                    Checkbox(
                        checked = rememberPassword,
                        onCheckedChange = { rememberPassword = it },
                        colors = CheckboxDefaults.colors(
                            checkedColor = SessionPalette.accent,
                            uncheckedColor = SessionPalette.muted,
                        ),
                    )
                    Text(stringResource(R.string.unlock_remember), color = SessionPalette.text, fontSize = 13.sp)
                }
            }
            if (hasSaved && guarded) {
                Text(
                    stringResource(R.string.unlock_use_saved),
                    color = SessionPalette.accentText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(RabbitRadius.Sm))
                        .clickable {
                            activity?.passUnlockGate(appLock, promptTitle, promptSubtitle) {
                                viewModel.unlockDesktopWithSavedPassword()
                                onDismiss()
                            }
                        }
                        .padding(vertical = 8.dp),
                )
            }
        }
    }
}
