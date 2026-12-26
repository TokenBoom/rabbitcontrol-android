package com.rabbitcontrol.android.ui.screens.detail

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.data.AppLockStore
import com.rabbitcontrol.android.core.nativebridge.RemoteDevice
import com.rabbitcontrol.android.ui.components.RabbitDialog
import com.rabbitcontrol.android.ui.components.RabbitSwitchRow
import com.rabbitcontrol.android.ui.components.RabbitTextField
import com.rabbitcontrol.android.ui.components.RabbitToast
import com.rabbitcontrol.android.ui.components.passUnlockGate
import com.rabbitcontrol.android.ui.theme.LocalRabbitPalette
import com.rabbitcontrol.android.ui.theme.RabbitRadius
import org.koin.compose.koinInject

/** The host's saved system login password and whether it unlocks the lock screen on connect. */
@Composable
internal fun DevicePasswordSection(device: RemoteDevice, viewModel: DeviceDetailViewModel) {
    val palette = LocalRabbitPalette.current
    val appLockStore: AppLockStore = koinInject()
    val appLock by appLockStore.state.collectAsStateWithLifecycle()
    val savedKeys by viewModel.savedPasswordKeys.collectAsStateWithLifecycle()
    val autoUnlockKeys by viewModel.autoUnlockKeys.collectAsStateWithLifecycle()
    val key = viewModel.credentialKey(device.id) ?: return
    val hasSaved = key in savedKeys
    // An Android host has no lock screen to unlock remotely. A password saved earlier can still be removed.
    if (device.os.equals("android", ignoreCase = true) && !hasSaved) return

    val activity = LocalActivity.current as? FragmentActivity
    val promptTitle = stringResource(R.string.unlock_prompt_title)
    val promptSubtitle = stringResource(R.string.unlock_prompt_manage, device.name)
    val clearedMessage = stringResource(R.string.detail_cleared_os_password)
    var editing by remember { mutableStateOf(false) }
    fun guarded(action: () -> Unit) {
        activity?.passUnlockGate(appLock, promptTitle, promptSubtitle, action)
    }

    Column {
        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = palette.line, thickness = 1.dp)
        RabbitSwitchRow(
            title = stringResource(R.string.detail_auto_unlock),
            subtitle = stringResource(R.string.detail_auto_unlock_sub),
            checked = key in autoUnlockKeys,
            onCheckedChange = { on ->
                when {
                    !on -> viewModel.setAutoUnlock(device.id, false)
                    hasSaved -> guarded { viewModel.setAutoUnlock(device.id, true) }
                    else -> guarded { editing = true }
                }
            },
        )
        HorizontalDivider(color = palette.line, thickness = 1.dp)
        Spacer(modifier = Modifier.height(8.dp))
        PasswordRow(
            icon = Icons.Rounded.Password,
            label = stringResource(if (hasSaved) R.string.detail_change_os_password else R.string.detail_set_os_password),
            trailing = if (hasSaved) stringResource(R.string.detail_os_password_saved) else null,
            onClick = { guarded { editing = true } },
        )
        if (hasSaved) {
            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(color = palette.line, thickness = 1.dp)
            Spacer(modifier = Modifier.height(8.dp))
            PasswordRow(
                icon = Icons.Rounded.DeleteOutline,
                label = stringResource(R.string.detail_clear_os_password),
                onClick = {
                    viewModel.clearSavedPassword(device.id)
                    RabbitToast.info(clearedMessage)
                },
            )
        }
    }

    if (editing) DevicePasswordDialog(device.id, hasSaved, viewModel, onDismiss = { editing = false })
}

@Composable
private fun PasswordRow(icon: ImageVector, label: String, trailing: String? = null, onClick: () -> Unit) {
    val palette = LocalRabbitPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 44.dp)
            .clip(RoundedCornerShape(RabbitRadius.Sm))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
    ) {
        Icon(icon, null, tint = palette.muted, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(10.dp))
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = palette.text, modifier = Modifier.weight(1f))
        if (trailing != null) {
            Text(trailing, fontSize = 13.sp, color = palette.muted)
            Spacer(modifier = Modifier.width(4.dp))
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = palette.muted)
    }
}

@Composable
private fun DevicePasswordDialog(
    deviceId: String,
    replacing: Boolean,
    viewModel: DeviceDetailViewModel,
    onDismiss: () -> Unit,
) {
    val palette = LocalRabbitPalette.current
    val saving by viewModel.savingPassword.collectAsStateWithLifecycle()
    val error by viewModel.passwordError.collectAsStateWithLifecycle()
    var password by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { viewModel.clearPasswordError() }
    RabbitDialog(
        title = stringResource(if (replacing) R.string.detail_change_os_password else R.string.detail_set_os_password),
        message = stringResource(R.string.detail_os_password_hint),
        confirmLabel = stringResource(R.string.common_save),
        dismissLabel = stringResource(R.string.common_cancel),
        confirmEnabled = password.isNotEmpty() && !saving,
        onDismissRequest = { if (!saving) onDismiss() },
        onConfirm = { viewModel.saveSystemPassword(deviceId, password, onSaved = onDismiss) },
    ) {
        RabbitTextField(
            value = password,
            onValueChange = { password = it },
            placeholder = stringResource(R.string.term_unlock_pw_hint),
            isPassword = true,
            modifier = Modifier.fillMaxWidth(),
        )
        val note = if (saving) stringResource(R.string.detail_os_password_checking) else error
        if (note != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(note, fontSize = 12.sp, color = if (saving) palette.muted else palette.danger)
        }
    }
}
