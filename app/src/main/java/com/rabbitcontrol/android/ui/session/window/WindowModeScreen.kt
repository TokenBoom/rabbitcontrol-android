package com.rabbitcontrol.android.ui.session.window

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.data.TouchInputMode
import com.rabbitcontrol.android.core.input.PrecisionTouchLayer
import com.rabbitcontrol.android.core.input.RemoteInputRouter
import com.rabbitcontrol.android.core.input.ScancodeMapper
import com.rabbitcontrol.android.core.session.SessionStatus
import com.rabbitcontrol.android.core.session.window.RemoteWindow
import com.rabbitcontrol.android.core.session.window.RemoteWindowState
import com.rabbitcontrol.android.core.session.window.WindowAudioMode
import com.rabbitcontrol.android.core.session.window.WindowDisplayScheme
import com.rabbitcontrol.android.core.session.window.WindowModeManager
import com.rabbitcontrol.android.core.session.window.WindowModeParser
import com.rabbitcontrol.android.core.session.window.WindowModeState
import com.rabbitcontrol.android.core.video.NativeVideoStageView
import com.rabbitcontrol.android.session.Core
import com.rabbitcontrol.android.ui.components.RabbitDialog
import com.rabbitcontrol.android.ui.components.RabbitSwitchRow
import com.rabbitcontrol.android.ui.components.RabbitTextField
import com.rabbitcontrol.android.ui.components.RabbitToast
import com.rabbitcontrol.android.ui.session.SessionViewModel
import com.rabbitcontrol.android.ui.theme.LocalRabbitPalette
import com.rabbitcontrol.android.ui.theme.RabbitRadius
import com.rabbitcontrol.android.ui.theme.SessionPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Phone-first single-app window mode: one remote window fills the stage, a switcher strip lists the
 * shared windows, menus/popovers float over their parent, and the app picker adds more apps.
 */
@Composable
fun WindowModeScreen(viewModel: SessionViewModel, onExitSession: () -> Unit) {
    val wm by viewModel.windowModeState.collectAsStateWithLifecycle()
    val session by viewModel.sessionState.collectAsStateWithLifecycle()
    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val hostScreen by viewModel.hostScreenState.collectAsStateWithLifecycle()
    val manager = viewModel.windowMode
    val focused = wm.focusedWindow
    var pickerOpen by rememberSaveable { mutableStateOf(true) }
    var showAudio by remember { mutableStateOf(false) }
    var showKeyboard by remember { mutableStateOf(false) }
    var showUnlock by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    val connecting = session.status is SessionStatus.Connecting || session.status is SessionStatus.Reconnecting
    val showPicker = pickerOpen || wm.tabs.isEmpty()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(wm.tabs.isEmpty()) {
        if (wm.tabs.isNotEmpty()) pickerOpen = false
    }
    DisposableEffect(focused?.windowId) {
        RemoteInputRouter.windowTarget = focused?.windowId ?: 0
        onDispose { RemoteInputRouter.windowTarget = 0 }
    }
    LaunchedEffect(wm.error) {
        val err = wm.error
        if (err != null && !showPicker) {
            RabbitToast.error(err)
            manager.clearError()
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = wm.focusedWindow ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val staged = withContext(Dispatchers.IO) { stageForDrop(context, uri) }
            if (staged == null) {
                RabbitToast.error(context.getString(R.string.wm_err_drop_failed))
                return@launch
            }
            val err = withContext(Dispatchers.IO) { manager.dropFile(target, staged.first.absolutePath, staged.second) }
            if (err != null) RabbitToast.error(err)
        }
    }

    fun enterDesktop() {
        manager.closeAllApps()
        manager.reset()
    }

    BackHandler {
        when {
            showKeyboard -> showKeyboard = false
            pickerOpen && wm.tabs.isNotEmpty() -> pickerOpen = false
            else -> confirmExit = true
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(SessionPalette.canvas)) {
        Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            if (wm.tabs.isNotEmpty()) {
                WindowSwitcherBar(
                    state = wm,
                    onOpenPicker = { pickerOpen = true },
                    onFocus = manager::focusWindow,
                    onCloseWindow = manager::closeWindow,
                    onCloseApp = { manager.closeApp(it) },
                    menu = { dismiss ->
                        WindowMoreMenuItems(
                            state = wm,
                            focused = focused,
                            onDismiss = dismiss,
                            onFitToPhone = { stageW, stageH -> focused?.let { fitWindowToStage(manager, it, stageW, stageH) } },
                            onKeyboard = { showKeyboard = true },
                            onSendFile = { filePicker.launch(arrayOf("*/*")) },
                            onAudio = { showAudio = true },
                            onRescue = { manager.setDisplayScheme(WindowDisplayScheme.PhysicalScreen, rescueToMain = true) },
                            onEnterDesktop = ::enterDesktop,
                            onDisconnect = { confirmExit = true },
                        )
                    },
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (focused != null && !showPicker) {
                    key(focused.windowId) {
                        WindowStage(
                            window = focused,
                            state = wm,
                            touchMode = prefs.touchMode,
                            sensitivity = prefs.pointerSensitivity,
                            naturalScroll = prefs.naturalScroll,
                            watchOnly = session.watchOnly,
                        )
                    }
                    if (focused.state != RemoteWindowState.Normal) {
                        Text(
                            stringResource(R.string.wm_window_hidden),
                            color = SessionPalette.muted,
                            fontSize = 13.sp,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                }
                if (showPicker) {
                    WindowAppPicker(
                        state = wm,
                        deviceName = session.deviceName,
                        connecting = connecting,
                        onOpenApp = { app ->
                            val existing = wm.tabs.firstOrNull { it.appId == app.appId }
                            if (existing != null) {
                                manager.focusWindow(existing.windowId)
                                pickerOpen = false
                            } else {
                                manager.openApp(app.appId)
                            }
                        },
                        onCloseApp = { manager.closeApp(it.appId) },
                        onRefresh = manager::listApps,
                        onDisplayScheme = { manager.setDisplayScheme(it) },
                        onAudioSettings = { showAudio = true },
                        onEnterDesktop = ::enterDesktop,
                        onClose = { if (wm.tabs.isNotEmpty()) pickerOpen = false else confirmExit = true },
                    )
                }
                val notice = wm.notice
                androidx.compose.animation.AnimatedVisibility(
                    visible = notice != null,
                    enter = slideInVertically { -it } + fadeIn(),
                    exit = slideOutVertically { -it } + fadeOut(),
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                ) {
                    if (notice != null) {
                        NoticeBanner(
                            title = notice.title.ifBlank { wm.apps.firstOrNull { it.appId == notice.appId }?.name.orEmpty() },
                            body = listOfNotNull(notice.subtitle, notice.body.takeIf { it.isNotBlank() }).joinToString(" · "),
                            icon = wm.icons[notice.appId],
                            onClick = {
                                val target = notice.windowId?.takeIf { id -> wm.tabs.any { it.windowId == id } }
                                    ?: wm.tabs.firstOrNull { it.appId == notice.appId }?.windowId
                                target?.let(manager::focusWindow)
                                pickerOpen = false
                                manager.dismissNotice()
                            },
                        )
                    }
                }
                if (hostScreen?.locked == true && hostScreen?.supportsDesktopUnlock == true && !session.watchOnly) {
                    LockedBanner(
                        onUnlock = { showUnlock = true },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
                    )
                }
                wm.drop?.let { drop ->
                    DropProgressBanner(
                        fileName = drop.fileName,
                        progress = if (drop.totalBytes > 0) drop.transferredBytes.toFloat() / drop.totalBytes else null,
                        finished = drop.finished,
                        error = drop.error,
                        onCancel = manager::cancelDrop,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp),
                    )
                }
            }
            AnimatedVisibility(visible = showKeyboard && focused != null) {
                WindowKeyboardBar(
                    viewModel = viewModel,
                    unicode = wm.caps?.supportsUnicodeText == true,
                    windowId = focused?.windowId ?: 0,
                    onText = { text -> focused?.let { manager.sendText(it.windowId, text) } },
                    onClose = { showKeyboard = false },
                )
            }
        }
    }

    if (showAudio) {
        AudioSettingsDialog(
            state = wm,
            onApply = { enabled, mute, mode -> manager.setAudio(enabled, mute, mode) },
            onDismiss = { showAudio = false },
        )
    }
    if (showUnlock) {
        DesktopUnlockDialog(
            username = hostScreen?.username,
            onSubmit = { pw -> viewModel.unlockDesktop(pw, hostScreen?.username) },
            onDismiss = { showUnlock = false },
        )
    }
    if (confirmExit) {
        RabbitDialog(
            title = stringResource(R.string.wm_exit_title),
            message = stringResource(R.string.wm_exit_message),
            confirmLabel = stringResource(R.string.wm_disconnect),
            dismissLabel = stringResource(R.string.common_cancel),
            destructive = true,
            darkSessionStyle = true,
            onDismissRequest = { confirmExit = false },
            onConfirm = {
                confirmExit = false
                manager.closeAllApps()
                manager.reset()
                viewModel.disconnect(lockRemote = false)
                onExitSession()
            },
        )
    }
}

/** Resizes the remote window so its aspect matches the phone stage while keeping its area. */
private fun fitWindowToStage(manager: WindowModeManager, window: RemoteWindow, stageW: Int, stageH: Int) {
    if (!window.resizable || stageW <= 0 || stageH <= 0) {
        RabbitToast.info(com.rabbitcontrol.android.core.i18n.AppStrings.get(R.string.wm_not_resizable, "该窗口不支持调整大小"))
        return
    }
    val area = (window.relW.coerceAtLeast(1) * window.relH.coerceAtLeast(1)).toDouble()
    val ratio = stageW.toDouble() / stageH.toDouble()
    val h = sqrt(area / ratio)
    val w = h * ratio
    manager.resizeWindow(window.windowId, w.roundToInt(), h.roundToInt())
}

private fun stageForDrop(context: android.content.Context, uri: Uri): Pair<File, String>? = runCatching {
    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }?.replace('/', '_')?.takeIf { it.isNotBlank() } ?: "file"
    val dir = File(context.cacheDir, "window-drop").apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() }
    val out = File(dir, name)
    context.contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } } ?: return null
    out to name
}.getOrNull()

private var lastStageSize = 0 to 0

@Composable
private fun WindowStage(
    window: RemoteWindow,
    state: WindowModeState,
    touchMode: TouchInputMode,
    sensitivity: Float,
    naturalScroll: Boolean,
    watchOnly: Boolean,
) {
    var stage by remember { mutableStateOf<NativeVideoStageView?>(null) }
    var layoutTick by remember { mutableIntStateOf(0) }
    val streamId by rememberUpdatedState(window.streamId)
    val scale = window.scaleFactor / 100f
    LaunchedEffect(stage, window.contentWidth, window.contentHeight, window.scaleFactor) {
        stage?.updateStreamGeometry(
            (window.contentWidth * scale).roundToInt().coerceAtLeast(2),
            (window.contentHeight * scale).roundToInt().coerceAtLeast(2),
            60,
        )
    }
    var attachedStream by remember { mutableIntStateOf(0) }
    var surfaceRef by remember { mutableStateOf<android.view.Surface?>(null) }
    LaunchedEffect(window.streamId, surfaceRef) {
        val surface = surfaceRef
        if (attachedStream != 0 && attachedStream != window.streamId) {
            runCatching { Core.attachWindowSurface(attachedStream, null) }
            attachedStream = 0
        }
        if (surface != null && surface.isValid && window.streamId in 1..255 && attachedStream != window.streamId) {
            runCatching { Core.attachWindowSurface(window.streamId, surface) }
            attachedStream = window.streamId
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (attachedStream != 0) runCatching { Core.attachWindowSurface(attachedStream, null) }
        }
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        lastStageSize = with(density) { maxWidth.toPx().roundToInt() to maxHeight.toPx().roundToInt() }
        AndroidView(
            factory = { ctx ->
                lateinit var view: NativeVideoStageView
                view = NativeVideoStageView(
                    context = ctx,
                    onSurfaceReady = { surfaceRef = it },
                    onSurfaceLost = {
                        surfaceRef = null
                        if (attachedStream != 0) runCatching { Core.attachWindowSurface(attachedStream, null) }
                        attachedStream = 0
                    },
                )
                view.onZoomChanged = { layoutTick++ }
                val wid = window.windowId
                val touch = PrecisionTouchLayer(
                    context = ctx,
                    stageProvider = { view },
                    trackpadOnly = false,
                    onMove = { nx, ny -> RemoteInputRouter.windowMove(wid, nx, ny) },
                    onButton = { btn, pressed -> RemoteInputRouter.windowButton(wid, btn, pressed) },
                    onWheel = { delta, horiz -> RemoteInputRouter.windowWheel(wid, delta, horiz) },
                )
                touch.tag = TOUCH_TAG
                view.addView(touch, android.widget.FrameLayout.LayoutParams(-1, -1))
                stage = view
                view
            },
            update = { view ->
                (view.findViewWithTag<android.view.View>(TOUCH_TAG) as? PrecisionTouchLayer)?.let { layer ->
                    layer.inputMode = touchMode
                    layer.sensitivity = sensitivity
                    layer.naturalScroll = naturalScroll
                    layer.watchOnly = watchOnly
                }
                view.setCursorVisibility(!watchOnly && touchMode == TouchInputMode.Trackpad)
            },
            modifier = Modifier.fillMaxSize(),
        )
        val parentStage = stage
        if (parentStage != null) {
            @Suppress("UNUSED_EXPRESSION") layoutTick
            state.floatingChildren(window.windowId).forEach { child ->
                key(child.windowId) {
                    FloatingWindowLayer(child = child, parent = window, parentStage = parentStage, watchOnly = watchOnly)
                }
            }
        }
        if (streamId !in 1..255) {
            CircularProgressIndicator(
                color = SessionPalette.accent,
                strokeWidth = 2.dp,
                modifier = Modifier.align(Alignment.Center).size(28.dp),
            )
        }
    }
}

private const val TOUCH_TAG = "rc-window-touch"

/** Menus, popovers and sheets rendered above their parent window at the host-reported offset. */
@Composable
private fun FloatingWindowLayer(child: RemoteWindow, parent: RemoteWindow, parentStage: NativeVideoStageView, watchOnly: Boolean) {
    val placement = WindowModeParser.placement(child, parent) ?: return
    val (left, top) = parentStage.mapNormalizedToViewPoint((placement.left * 65535).roundToInt(), (placement.top * 65535).roundToInt())
    val (right, bottom) = parentStage.mapNormalizedToViewPoint(
        ((placement.left + placement.width) * 65535).roundToInt(),
        ((placement.top + placement.height) * 65535).roundToInt(),
    )
    val density = LocalDensity.current
    var attached by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        onDispose { if (attached != 0) runCatching { Core.attachWindowSurface(attached, null) } }
    }
    Box(
        modifier = Modifier
            .offset { IntOffset(left.roundToInt(), top.roundToInt()) }
            .size(with(density) { (right - left).coerceAtLeast(1f).toDp() }, with(density) { (bottom - top).coerceAtLeast(1f).toDp() }),
    ) {
        AndroidView(
            factory = { ctx ->
                lateinit var view: NativeVideoStageView
                view = NativeVideoStageView(
                    context = ctx,
                    onSurfaceReady = { surface ->
                        if (child.streamId in 1..255) {
                            runCatching { Core.attachWindowSurface(child.streamId, surface) }
                            attached = child.streamId
                        }
                    },
                    onSurfaceLost = {
                        if (attached != 0) runCatching { Core.attachWindowSurface(attached, null) }
                        attached = 0
                    },
                )
                view.surfaceView.setZOrderMediaOverlay(true)
                view.setCursorVisibility(false)
                view.updateStreamGeometry(child.contentWidth.coerceAtLeast(2), child.contentHeight.coerceAtLeast(2), 60)
                val wid = child.windowId
                val touch = PrecisionTouchLayer(
                    context = ctx,
                    stageProvider = { view },
                    trackpadOnly = false,
                    onMove = { nx, ny -> RemoteInputRouter.windowMove(wid, nx, ny) },
                    onButton = { btn, pressed -> RemoteInputRouter.windowButton(wid, btn, pressed) },
                    onWheel = { delta, horiz -> RemoteInputRouter.windowWheel(wid, delta, horiz) },
                ).apply {
                    inputMode = TouchInputMode.DirectTouch
                    this.watchOnly = watchOnly
                }
                view.addView(touch, android.widget.FrameLayout.LayoutParams(-1, -1))
                view
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WindowSwitcherBar(
    state: WindowModeState,
    onOpenPicker: () -> Unit,
    onFocus: (Int) -> Unit,
    onCloseWindow: (Int) -> Unit,
    onCloseApp: (String) -> Unit,
    menu: @Composable (dismiss: () -> Unit) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(SessionPalette.chrome)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onOpenPicker, modifier = Modifier.size(44.dp)) {
            Icon(Icons.Rounded.Apps, stringResource(R.string.wm_title), tint = SessionPalette.text)
        }
        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(state.tabs, key = { it.windowId }) { tab ->
                var tabMenu by remember { mutableStateOf(false) }
                val selected = tab.windowId == state.focusedWindowId
                val appName = state.apps.firstOrNull { it.appId == tab.appId }?.name ?: tab.appId
                Box {
                    Row(
                        modifier = Modifier
                            .widthIn(max = 200.dp)
                            .clip(RoundedCornerShape(RabbitRadius.Md))
                            .background(if (selected) SessionPalette.surfaceActive else SessionPalette.surface)
                            .border(1.dp, if (selected) SessionPalette.accent else SessionPalette.border, RoundedCornerShape(RabbitRadius.Md))
                            .combinedClickable(onClick = { onFocus(tab.windowId) }, onLongClick = { tabMenu = true })
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon(state.liveIcons[tab.windowId] ?: state.icons[tab.appId], Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            tab.title.ifBlank { appName },
                            color = if (tab.state == RemoteWindowState.Normal) SessionPalette.text else SessionPalette.muted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (state.badges.containsKey(tab.appId) && !selected) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(SessionPalette.danger))
                        }
                    }
                    DropdownMenu(expanded = tabMenu, onDismissRequest = { tabMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.wm_close_window)) },
                            onClick = { tabMenu = false; onCloseWindow(tab.windowId) },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.wm_stop_sharing_app, appName)) },
                            onClick = { tabMenu = false; onCloseApp(tab.appId) },
                        )
                    }
                }
            }
        }
        Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Rounded.MoreVert, stringResource(R.string.wm_more), tint = SessionPalette.text)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                menu { menuOpen = false }
            }
        }
    }
}

@Composable
private fun WindowMoreMenuItems(
    state: WindowModeState,
    focused: RemoteWindow?,
    onDismiss: () -> Unit,
    onFitToPhone: (Int, Int) -> Unit,
    onKeyboard: () -> Unit,
    onSendFile: () -> Unit,
    onAudio: () -> Unit,
    onRescue: () -> Unit,
    onEnterDesktop: () -> Unit,
    onDisconnect: () -> Unit,
) {
    fun item(label: String, enabled: Boolean = true, action: () -> Unit): @Composable () -> Unit = {
        DropdownMenuItem(text = { Text(label) }, enabled = enabled, onClick = { onDismiss(); action() })
    }
    if (focused != null) {
        item(stringResource(R.string.wm_fit_phone), focused.resizable) { onFitToPhone(lastStageSize.first, lastStageSize.second) }()
        item(stringResource(R.string.wm_keyboard)) { onKeyboard() }()
        if (state.caps?.supportsFileDrop == true) item(stringResource(R.string.wm_send_file)) { onSendFile() }()
    }
    if (state.caps?.supportsAppAudio == true) item(stringResource(R.string.wm_audio_settings)) { onAudio() }()
    if (state.displayScheme == WindowDisplayScheme.VirtualDisplay) item(stringResource(R.string.wm_rescue_windows)) { onRescue() }()
    HorizontalDivider()
    item(stringResource(R.string.wm_enter_desktop)) { onEnterDesktop() }()
    item(stringResource(R.string.wm_disconnect)) { onDisconnect() }()
}

@Composable
private fun WindowKeyboardBar(
    viewModel: SessionViewModel,
    unicode: Boolean,
    windowId: Int,
    onText: (String) -> Unit,
    onClose: () -> Unit,
) {
    var buffer by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(windowId) {
        focusRequester.requestFocus()
        keyboard?.show()
    }
    val gui = ScancodeMapper.MOD_LEFT_GUI
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(SessionPalette.chromeElevated)
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = buffer,
                onValueChange = { next ->
                    when {
                        next.length > buffer.length && next.startsWith(buffer) -> {
                            val added = next.substring(buffer.length)
                            if (unicode) onText(added) else viewModel.sendAsciiText(added)
                        }
                        next.length < buffer.length && buffer.startsWith(next) ->
                            repeat(buffer.length - next.length) { viewModel.tapKey(ScancodeMapper.SC_BACKSPACE) }
                    }
                    buffer = if (next.length > 64) "" else next
                },
                textStyle = TextStyle(color = SessionPalette.text, fontSize = 15.sp),
                cursorBrush = SolidColor(SessionPalette.accent),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    viewModel.tapKey(ScancodeMapper.SC_ENTER)
                    buffer = ""
                }),
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(RabbitRadius.Md))
                    .background(SessionPalette.surface)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .focusRequester(focusRequester),
                decorationBox = { inner ->
                    Box {
                        if (buffer.isEmpty()) Text(stringResource(R.string.wm_keyboard_hint), color = SessionPalette.muted, fontSize = 14.sp)
                        inner()
                    }
                },
            )
            IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Rounded.Close, stringResource(R.string.common_close), tint = SessionPalette.muted)
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                "Esc" to { viewModel.tapKey(ScancodeMapper.SC_ESC) },
                "Tab" to { viewModel.tapKey(ScancodeMapper.SC_TAB) },
                "⏎" to { viewModel.tapKey(ScancodeMapper.SC_ENTER) },
                "⌫" to { viewModel.tapKey(ScancodeMapper.SC_BACKSPACE) },
                "←" to { viewModel.tapKey(ScancodeMapper.SC_LEFT) },
                "↑" to { viewModel.tapKey(ScancodeMapper.SC_UP) },
                "↓" to { viewModel.tapKey(ScancodeMapper.SC_DOWN) },
                "→" to { viewModel.tapKey(ScancodeMapper.SC_RIGHT) },
                "⌘C" to { viewModel.sendKeyCombo(0x2E, gui) },
                "⌘V" to { viewModel.sendKeyCombo(0x2F, gui) },
                "⌘A" to { viewModel.sendKeyCombo(0x1E, gui) },
                "⌘Z" to { viewModel.sendKeyCombo(0x2C, gui) },
                "⌘W" to { viewModel.sendKeyCombo(0x11, gui) },
            ).forEach { (label, action) ->
                Text(
                    label,
                    color = SessionPalette.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(RabbitRadius.Sm))
                        .background(SessionPalette.surface)
                        .clickable(onClick = action)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun NoticeBanner(title: String, body: String, icon: ByteArray?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .widthIn(max = 480.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(RabbitRadius.Lg))
            .background(SessionPalette.chromeElevated)
            .border(1.dp, SessionPalette.borderSubtle, RoundedCornerShape(RabbitRadius.Lg))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(icon, Modifier.size(32.dp))
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = SessionPalette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (body.isNotBlank()) {
                Text(body, color = SessionPalette.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun LockedBanner(onUnlock: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(RabbitRadius.Pill))
            .background(SessionPalette.chromeElevated)
            .border(1.dp, SessionPalette.borderSubtle, RoundedCornerShape(RabbitRadius.Pill))
            .clickable(onClick = onUnlock)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Lock, null, tint = SessionPalette.warning, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(stringResource(R.string.wm_host_locked), color = SessionPalette.text, fontSize = 13.sp)
        Spacer(modifier = Modifier.width(8.dp))
        Text(stringResource(R.string.wm_unlock), color = SessionPalette.accentText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun DropProgressBanner(
    fileName: String,
    progress: Float?,
    finished: Boolean,
    error: String?,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .padding(horizontal = 12.dp)
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(RabbitRadius.Lg))
            .background(SessionPalette.chromeElevated)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    error != null -> stringResource(R.string.wm_drop_failed, fileName)
                    finished -> stringResource(R.string.wm_drop_done, fileName)
                    else -> stringResource(R.string.wm_drop_sending, fileName)
                },
                color = if (error != null) SessionPalette.dangerText else SessionPalette.text,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Close, stringResource(R.string.common_close), tint = SessionPalette.muted, modifier = Modifier.size(16.dp))
            }
        }
        if (!finished) {
            if (progress != null) {
                LinearProgressIndicator(progress = { progress }, color = SessionPalette.accent, trackColor = SessionPalette.border, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(color = SessionPalette.accent, trackColor = SessionPalette.border, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun AudioSettingsDialog(
    state: WindowModeState,
    onApply: (Boolean, Boolean, WindowAudioMode) -> Unit,
    onDismiss: () -> Unit,
) {
    var enabled by remember { mutableStateOf(state.audioEnabled) }
    var mute by remember { mutableStateOf(state.muteHost) }
    var systemMix by remember { mutableStateOf(state.audioMode == WindowAudioMode.SystemMix) }
    RabbitDialog(
        title = stringResource(R.string.wm_audio_settings),
        confirmLabel = stringResource(R.string.common_confirm),
        dismissLabel = stringResource(R.string.common_cancel),
        darkSessionStyle = true,
        onDismissRequest = onDismiss,
        onConfirm = {
            onApply(enabled, mute, if (systemMix) WindowAudioMode.SystemMix else WindowAudioMode.SharedAppsOnly)
            onDismiss()
        },
    ) {
        RabbitSwitchRow(title = stringResource(R.string.wm_audio_play), checked = enabled, onCheckedChange = { enabled = it })
        RabbitSwitchRow(
            title = stringResource(R.string.wm_audio_system_mix),
            subtitle = stringResource(R.string.wm_audio_system_mix_sub),
            checked = systemMix,
            onCheckedChange = { systemMix = it },
        )
        RabbitSwitchRow(title = stringResource(R.string.wm_audio_mute_host), checked = mute, onCheckedChange = { mute = it })
    }
}

@Composable
private fun DesktopUnlockDialog(username: String?, onSubmit: (String) -> Unit, onDismiss: () -> Unit) {
    var password by remember { mutableStateOf("") }
    RabbitDialog(
        title = stringResource(R.string.wm_unlock_title),
        message = username?.let { stringResource(R.string.wm_unlock_user, it) },
        confirmLabel = stringResource(R.string.wm_unlock),
        dismissLabel = stringResource(R.string.common_cancel),
        confirmEnabled = password.isNotEmpty(),
        darkSessionStyle = true,
        onDismissRequest = onDismiss,
        onConfirm = {
            onSubmit(password)
            onDismiss()
        },
    ) {
        RabbitTextField(
            value = password,
            onValueChange = { password = it },
            placeholder = stringResource(R.string.wm_unlock_password_hint),
            isPassword = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
