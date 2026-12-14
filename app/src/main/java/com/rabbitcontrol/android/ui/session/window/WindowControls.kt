package com.rabbitcontrol.android.ui.session.window

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.data.TouchInputMode
import com.rabbitcontrol.android.core.session.window.*
import com.rabbitcontrol.android.ui.session.SidebarRevealHandles
import com.rabbitcontrol.android.ui.theme.SessionPalette as P

@Composable
internal fun WindowControls(
    state: WindowModeState, portrait: Boolean, collapsed: Boolean, enabled: Boolean,
    restore: Boolean, touchMode: TouchInputMode, more: Boolean, onMore: (Boolean) -> Unit,
    onReveal: () -> Unit, onApps: () -> Unit, onSwitch: () -> Unit, onKeyboard: () -> Unit,
    onFit: () -> Unit, onTouch: (TouchInputMode) -> Unit, onSendFile: () -> Unit,
    onSettings: () -> Unit, onRescue: () -> Unit, onDesktop: () -> Unit, onDisconnect: () -> Unit,
) {
    val chrome = Modifier.clip(RoundedCornerShape(18.dp)).background(P.chromeElevated.copy(alpha = .89f))
        .border(1.dp, P.borderSubtle, RoundedCornerShape(18.dp)).padding(3.dp)
    val left: @Composable () -> Unit = {
        Tool(Icons.Rounded.Apps, R.string.wm_apps, onClick = onApps)
        Tool(Icons.Rounded.FilterNone, R.string.wm_switch, unread = state.badges.isNotEmpty(), onClick = onSwitch)
    }
    val right: @Composable () -> Unit = {
        Tool(Icons.Rounded.Keyboard, R.string.wm_keyboard, enabled, primary = true, onClick = onKeyboard)
        Tool(if (restore) Icons.Rounded.Restore else Icons.Rounded.AspectRatio,
            if (restore) R.string.wm_restore else R.string.wm_fit,
            enabled && (restore || state.focusedWindow?.resizable == true), onClick = onFit)
        Box {
            Tool(Icons.Rounded.MoreHoriz, R.string.wm_more) { onMore(true) }
            DropdownMenu(expanded = more, onDismissRequest = { onMore(false) }, containerColor = P.chromeElevated) {
                @Composable fun item(id: Int, action: () -> Unit) {
                    DropdownMenuItem(text = { Text(stringResource(id), color = P.text) },
                        onClick = { onMore(false); action() })
                }
                val next = if (touchMode == TouchInputMode.DirectTouch) TouchInputMode.Trackpad else TouchInputMode.DirectTouch
                item(next.labelRes) { onTouch(next) }
                if (enabled && state.caps?.supportsFileDrop == true) item(R.string.wm_send_file, onSendFile)
                if (state.caps?.supportsAppAudio == true || state.caps?.supportsVirtualDisplay == true)
                    item(R.string.wm_settings, onSettings)
                if (enabled && state.displayScheme == WindowDisplayScheme.VirtualDisplay)
                    item(R.string.wm_rescue_windows, onRescue)
                HorizontalDivider(color = P.border)
                item(R.string.wm_enter_desktop, onDesktop)
                item(R.string.wm_disconnect, onDisconnect)
            }
        }
    }
    if (portrait) {
        Row(Modifier.fillMaxWidth().background(P.chrome).navigationBarsPadding().padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceEvenly) {
            left()
            right()
        }
    } else Box(Modifier.fillMaxSize().padding(horizontal = 6.dp)) {
        if (collapsed) {
            SidebarRevealHandles(onReveal)
            if (enabled) Box(Modifier.align(Alignment.BottomEnd).padding(bottom = 10.dp).then(chrome)) {
                Tool(Icons.Rounded.Keyboard, R.string.wm_keyboard, primary = true, onClick = onKeyboard)
            }
        } else {
            Column(Modifier.align(Alignment.CenterStart).then(chrome)) { left() }
            Column(Modifier.align(Alignment.CenterEnd).then(chrome).verticalScroll(rememberScrollState())) { right() }
        }
    }
}

@Composable
private fun Tool(icon: ImageVector, label: Int, enabled: Boolean = true, primary: Boolean = false,
                 unread: Boolean = false, onClick: () -> Unit) {
    val color = when {
        !enabled -> P.muted.copy(alpha = .5f)
        primary -> P.accentText
        else -> P.text
    }
    Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
        .background(if (primary) P.accent.copy(alpha = .16f) else Color.Transparent)
        .clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(22.dp), tint = color)
            Text(stringResource(label), color = color, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 1)
        }
        if (unread) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(7.dp).background(P.danger, CircleShape))
    }
}

@Composable
internal fun WindowSwitcher(
    state: WindowModeState, appId: String?, canControl: Boolean, onDismiss: () -> Unit,
    onFocus: (Int) -> Unit, onClose: (Int) -> Unit, onStop: (String) -> Unit,
) {
    val tabs = state.tabs.filter { appId == null || it.appId == appId }
    LaunchedEffect(tabs.isEmpty()) { if (tabs.isEmpty()) onDismiss() }
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(P.chromeElevated).padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.wm_windows), Modifier.weight(1f).padding(start = 6.dp), color = P.text, fontSize = 17.sp)
                IconButton(onDismiss) { Icon(Icons.Rounded.Close, stringResource(R.string.common_close), tint = P.muted) }
            }
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                items(tabs, key = { it.windowId }) { tab ->
                    val name = state.apps.firstOrNull { it.appId == tab.appId }?.name ?: tab.appId
                    val active = tab.windowId == state.focusedWindowId
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
                        .background(if (active) P.accent.copy(alpha = .18f) else P.surface)
                        .clickable { onFocus(tab.windowId) }.padding(start = 10.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(state.liveIcons[tab.windowId] ?: state.icons[tab.appId], Modifier.size(32.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 9.dp)) {
                            Text(tab.title.ifBlank { name }, color = P.text, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                            Text(name, color = P.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (active) Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = P.accentText)
                        else if (tab.appId in state.badges) Icon(Icons.Rounded.Circle,
                            stringResource(R.string.wm_unread), Modifier.size(8.dp), tint = P.dangerText)
                        if (canControl) Box {
                            var menu by remember { mutableStateOf(false) }
                            IconButton({ menu = true }) {
                                Icon(Icons.Rounded.MoreVert, stringResource(R.string.wm_more), tint = P.muted)
                            }
                            DropdownMenu(menu, { menu = false }, containerColor = P.surfaceActive) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.wm_stop_sharing_app, name), color = P.text) },
                                    onClick = { menu = false; onStop(tab.appId) })
                                DropdownMenuItem(text = { Text(stringResource(R.string.wm_close_window), color = P.dangerText) },
                                    onClick = { menu = false; onClose(tab.windowId) })
                            }
                        }
                    }
                }
            }
        }
    }
}
