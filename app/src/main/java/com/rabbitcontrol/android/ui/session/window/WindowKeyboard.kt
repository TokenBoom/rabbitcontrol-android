package com.rabbitcontrol.android.ui.session.window

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.input.ImeInputBridge
import com.rabbitcontrol.android.core.input.ScancodeMapper as Scan
import com.rabbitcontrol.android.ui.components.RabbitToast
import com.rabbitcontrol.android.ui.theme.SessionPalette as P

@Composable
internal fun WindowKeyboard(
    editor: WindowEditor,
    input: WindowInput,
    unicode: Boolean,
    terminal: Boolean,
    onHideOnEnterChange: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    var expanded by remember { mutableStateOf(false) }
    var shortcuts by remember { mutableStateOf(false) }
    var command by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val imeHeight = WindowInsets.ime.getBottom(density)
    // Xiaomi floating keyboards report just the navigation strip as an IME inset.
    val floating = imeHeight in 1..with(density) { 80.dp.roundToPx() }
    var seenIme by remember { mutableStateOf(false) }
    // Compose tears down the old InputConnection after the native editor takes focus.
    // Ignore that transient hide and re-request the IME once its animation finishes.
    var switching by remember { mutableStateOf(false) }
    LaunchedEffect(imeHeight > 0, editor.live, switching) {
        if (switching) return@LaunchedEffect
        if (imeHeight > 0) seenIme = true
        else if (seenIme) {
            kotlinx.coroutines.delay(180)
            onClose()
        }
    }
    fun insert(value: String): Boolean {
        if (input.insert(value, unicode)) return true
        RabbitToast.info(context.getString(if (unicode) R.string.wm_failed else R.string.wm_ascii))
        return false
    }

    BoxWithConstraints(Modifier.fillMaxWidth().background(P.chromeElevated).padding(horizontal = 6.dp)) {
        val besideIme = floating && maxWidth >= 600.dp
        val live = editor.live
        val barWidth = if (besideIme) maxWidth * .52f else maxWidth
        val narrow = barWidth < 365.dp
        val compact = maxHeight < 220.dp || (terminal && maxWidth >= 600.dp)
        val inlineKeys = terminal && !expanded && !shortcuts && barWidth >= 580.dp
        val fieldLimit = when {
            expanded -> (maxHeight - 44.dp).coerceAtLeast(36.dp)
            compact -> 36.dp
            else -> 80.dp
        }
        Column(Modifier.fillMaxWidth(if (besideIme) .52f else 1f)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                KeyChip(stringResource(if (live) R.string.wm_live else R.string.wm_edit) + " ▾", active = live) {
                    if (editor.value.composition != null) {
                        RabbitToast.info(context.getString(R.string.wm_compose))
                    } else {
                        command = false
                        expanded = false
                        switching = true
                        editor.live = !live
                    }
                }
                Spacer(Modifier.width(4.dp))
                if (inlineKeys) {
                    KeyChip("Esc") { input.tap(Scan.SC_ESC) }
                    KeyChip("Tab") { input.tap(Scan.SC_TAB) }
                    KeyChip("↑") { input.tap(Scan.SC_UP) }
                    KeyChip("↓") { input.tap(Scan.SC_DOWN) }
                    Spacer(Modifier.width(5.dp))
                }
                if (live) {
                    val bridge = remember(input, unicode) {
                        ImeInputBridge(
                            context, input::dispatch, { input.tap(it) }, {}, {}, {},
                            onWindowCommit = { text ->
                                val mapped = text.singleOrNull()?.let(Scan::asciiToScancode)
                                when {
                                    command && mapped != null -> input.tap(mapped.first, Scan.SC_LEFT_GUI)
                                    text == "\n" || text == "\r" -> input.tap(Scan.SC_ENTER)
                                    !insert(text) -> {
                                        val draft = editor.value.text + text
                                        editor.value = TextFieldValue(draft, TextRange(draft.length))
                                        editor.live = false
                                    }
                                }
                                command = false
                            },
                        )
                    }
                    AndroidView(factory = { bridge }, modifier = Modifier.size(1.dp))
                    LaunchedEffect(bridge) {
                        withFrameNanos { }
                        bridge.showSoftKeyboard()
                        if (switching) {
                            kotlinx.coroutines.delay(300)
                            bridge.showSoftKeyboard()
                            kotlinx.coroutines.delay(220)
                            switching = false
                        }
                    }
                    Text(stringResource(if (input.hideOnEnter) R.string.wm_live_hide_on_enter else R.string.wm_live_hint), color = P.muted, fontSize = 13.sp,
                        modifier = Modifier.weight(1f).clickable { bridge.showSoftKeyboard() }.padding(8.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    LaunchedEffect(Unit) {
                        focus.requestFocus()
                        keyboard?.show()
                        if (switching) {
                            kotlinx.coroutines.delay(250)
                            switching = false
                        }
                    }
                    BasicTextField(
                        value = editor.value,
                        onValueChange = { editor.value = it },
                        modifier = Modifier.weight(1f).heightIn(min = 36.dp, max = fieldLimit)
                            .then(if (expanded) Modifier.height(fieldLimit) else Modifier)
                            .clip(RoundedCornerShape(11.dp)).background(P.surfaceActive)
                            .padding(horizontal = 9.dp, vertical = 5.dp).focusRequester(focus),
                        textStyle = TextStyle(color = P.text, fontSize = 15.sp, lineHeight = 21.sp),
                        cursorBrush = SolidColor(P.accent),
                        maxLines = if (expanded) Int.MAX_VALUE else if (compact) 1 else 3,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.None),
                        decorationBox = { inner ->
                            Box(contentAlignment = if (expanded) Alignment.TopStart else Alignment.CenterStart) {
                                if (editor.value.text.isEmpty()) Text(
                                    stringResource(when {
                                        terminal -> R.string.wm_terminal_hint
                                        narrow || besideIme -> R.string.wm_draft
                                        else -> R.string.wm_write_hint
                                    }),
                                    color = P.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                inner()
                            }
                        },
                    )
                    IconButton(onClick = { expanded = !expanded; shortcuts = false }, modifier = Modifier.size(36.dp)) {
                        Icon(if (expanded) Icons.Rounded.CloseFullscreen else Icons.Rounded.OpenInFull,
                            stringResource(if (expanded) R.string.wm_collapse else R.string.wm_expand),
                            tint = P.muted, modifier = Modifier.size(18.dp))
                    }
                    KeyChip(stringResource(R.string.wm_write), active = true, enabled = editor.value.text.isNotEmpty()) {
                        if (editor.value.composition != null) RabbitToast.info(context.getString(R.string.wm_compose))
                        else if (editor.write(::insert)) {
                            expanded = false
                            shortcuts = false
                        }
                    }
                }
                KeyChip(if (narrow) "↵" else stringResource(R.string.wm_enter),
                    description = stringResource(R.string.wm_enter)) {
                    if (!editor.enter { input.tap(Scan.SC_ENTER) }) {
                        RabbitToast.info(context.getString(if (editor.value.composition != null)
                            R.string.wm_compose else R.string.wm_write_first))
                    }
                }
                if (!expanded) IconButton(onClick = {
                    shortcuts = !shortcuts
                    command = false
                }, modifier = Modifier.size(36.dp)) {
                    Icon(if (shortcuts) Icons.Rounded.ExpandLess else Icons.Rounded.MoreHoriz,
                        stringResource(R.string.wm_shortcuts), tint = if (shortcuts) P.accentText else P.text)
                }
                IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.KeyboardHide, stringResource(R.string.wm_collapse), tint = P.text)
                }
            }
            if (shortcuts && !expanded) Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    Modifier.clip(RoundedCornerShape(9.dp))
                        .background(if (input.hideOnEnter) P.accent else P.surface)
                        .toggleable(input.hideOnEnter, role = Role.Switch, onValueChange = onHideOnEnterChange)
                        .height(36.dp).padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        if (input.hideOnEnter) Icons.Rounded.ToggleOn else Icons.Rounded.ToggleOff,
                        contentDescription = null, tint = if (input.hideOnEnter) P.text else P.muted,
                    )
                    Text(stringResource(R.string.wm_hide_on_enter), fontSize = 13.sp, color = P.text)
                }
                if (!live && editor.canRestore) KeyChip(stringResource(R.string.wm_recover)) { editor.restore() }
                KeyChip("Esc") { input.tap(Scan.SC_ESC) }
                KeyChip("Tab") { input.tap(Scan.SC_TAB) }
                if (live) KeyChip("⌘", active = command) { command = !command }
                for ((label, code) in listOf("←" to Scan.SC_LEFT, "↑" to Scan.SC_UP,
                    "↓" to Scan.SC_DOWN, "→" to Scan.SC_RIGHT, "⌫" to Scan.SC_BACKSPACE)) {
                    KeyChip(label) {
                        input.tap(code, if (command) Scan.SC_LEFT_GUI else 0)
                        command = false
                    }
                }
                for ((label, code) in listOf(R.string.wm_select to 0x1E, R.string.wm_copy to 0x2E,
                    R.string.wm_paste to 0x2F, R.string.wm_undo to 0x2C)) {
                    KeyChip("⌘ " + stringResource(label)) {
                        command = false
                        input.tap(code, Scan.SC_LEFT_GUI)
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyChip(label: String, active: Boolean = false, enabled: Boolean = true, description: String = label, onTap: () -> Unit) {
    Box(
        Modifier.semantics { contentDescription = description }.clip(RoundedCornerShape(9.dp))
            .background(if (active && enabled) P.accent else P.surface)
            .clickable(enabled = enabled, onClick = onTap)
            .height(36.dp).widthIn(min = 40.dp).padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 13.sp, color = if (enabled) P.text else P.muted, maxLines = 1)
    }
}
