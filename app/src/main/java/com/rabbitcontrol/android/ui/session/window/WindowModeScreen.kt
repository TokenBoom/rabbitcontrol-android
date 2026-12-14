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
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.data.TouchInputMode
import com.rabbitcontrol.android.core.input.PrecisionTouchLayer
import com.rabbitcontrol.android.core.input.RemoteInputRouter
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
import com.rabbitcontrol.android.ui.theme.RabbitRadius
import com.rabbitcontrol.android.ui.theme.SessionPalette
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Phone-first single-app window mode: one remote window fills the stage, a switcher dialog lists the
 * shared windows, menus/popovers float over their parent, and the app picker adds more apps.
 */
@Composable
fun WindowModeScreen(viewModel: SessionViewModel, onExitSession: () -> Unit, appLocked: Boolean = false) {
    val wm by viewModel.windowModeState.collectAsStateWithLifecycle()
    val session by viewModel.sessionState.collectAsStateWithLifecycle()
    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val hostScreen by viewModel.hostScreenState.collectAsStateWithLifecycle()
    val manager = viewModel.windowMode
    val focused = wm.focusedWindow
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val portrait = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
    val device = session.targetId
    val store = remember { context.getSharedPreferences("window_shelf", android.content.Context.MODE_PRIVATE) }
    var shelf by remember(device) { mutableStateOf(AppShelf.load(store, device)) }
    fun save(next: AppShelf) {
        shelf = next
        next.save(store, device)
    }
    var pickerOpen by rememberSaveable(device) { mutableStateOf(true) }
    var pending by remember(device) { mutableStateOf<String?>(null) }
    var retry by remember(device) { mutableStateOf<String?>(null) }
    var showAudio by remember { mutableStateOf(false) }
    var showUnlock by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    var switcher by remember { mutableStateOf(false) }
    var filterApp by remember { mutableStateOf<String?>(null) }
    var more by remember(focused?.windowId) { mutableStateOf(false) }
    val connecting = session.status is SessionStatus.Connecting || session.status is SessionStatus.Reconnecting
    val showPicker = pickerOpen || wm.tabs.isEmpty()
    val editors = remember(device) { mutableMapOf<Int, WindowEditor>() }
    val views = remember(device) { mutableMapOf<Int, WindowViewport>() }
    val editor = focused?.let { editors.getOrPut(it.windowId) { WindowEditor() } }
    val viewport = focused?.let { views.getOrPut(it.windowId) { WindowViewport() } }
    var resumed by remember { mutableStateOf(false) }
    val canControl = resumed && !appLocked && session.status is SessionStatus.Streaming &&
        !session.watchOnly && hostScreen?.locked != true
    val blocked = showPicker || showAudio || switcher || more || showUnlock || confirmExit
    val enabled = canControl && focused?.isVisible == true
    var showKeyboard by remember(focused?.windowId, enabled, blocked) { mutableStateOf(false) }
    val terminal = focused?.let { isTerminalApp(it.appId) } == true
    var hidden by remember(focused?.windowId, blocked) { mutableStateOf(false) }
    val rootView = LocalView.current
    fun closeKeyboard() {
        ViewCompat.getWindowInsetsController(rootView)?.hide(WindowInsetsCompat.Type.ime())
        showKeyboard = false
    }
    val live = showKeyboard && editor?.live == true
    val enterPref = "hideOnEnter:$device:${focused?.appId}"
    val input = remember(focused?.windowId, enabled, blocked, enterPref, rootView) {
        if (!enabled || blocked) null else WindowInput(
            focused.windowId,
            allowed = {
                val active = viewModel.sessionState.value
                val current = manager.state.value
                resumed && active.status is SessionStatus.Streaming && !active.watchOnly &&
                    viewModel.hostScreenState.value?.locked != true && current.active &&
                    current.focusedWindowId == focused.windowId && current.focusedWindow?.isVisible == true
            },
            text = manager::sendText,
            key = RemoteInputRouter::windowKey,
            onHideKeyboard = {
                if (showKeyboard) {
                    hidden = true
                    closeKeyboard()
                }
            },
        ).apply { hideOnEnter = store.getBoolean(enterPref, false) }
    }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    DisposableEffect(input) { onDispose { input?.close() } }
    DisposableEffect(input, showKeyboard, live) {
        viewModel.windowKeyHandler = if (input != null && (!showKeyboard || live)) input::dispatch else null
        onDispose {
            viewModel.windowKeyHandler = null
            input?.release()
        }
    }
    LaunchedEffect(wm.windows, session.status) {
        val ids = wm.tabs.mapTo(mutableSetOf()) { it.windowId }
        if (session.status is SessionStatus.Ended || session.status is SessionStatus.Error) ids.clear()
        editors.keys.retainAll(ids)
        views.keys.retainAll(ids)
    }
    fun focus(id: Int) {
        val tab = manager.state.value.tabs.firstOrNull { it.windowId == id } ?: return
        input?.release()
        manager.focusWindow(id)
        save(shelf.opened(tab.appId))
        switcher = false
        pickerOpen = false
        pending = null
        manager.clearError()
    }
    fun select(appId: String) {
        if (pending != null || !canControl) return
        val tabs = manager.state.value.tabs.filter { it.appId == appId }
        when (tabs.size) {
            0 -> {
                retry = appId
                pending = appId
                manager.openApp(appId)
            }
            1 -> focus(tabs.first().windowId)
            else -> {
                filterApp = appId
                switcher = true
            }
        }
    }
    LaunchedEffect(pending, wm.openingApps, wm.windows, wm.error, canControl) {
        if (!canControl) return@LaunchedEffect
        val id = pending ?: return@LaunchedEffect
        val current = manager.state.value
        if (id in current.openingApps) return@LaunchedEffect
        if (current.error != null) pending = null
        else if (current.tabs.any { it.appId == id }) {
            pending = null
            select(id)
        }
    }
    var touching by remember { mutableStateOf(false) }
    val autoHide = !portrait && !blocked && !showKeyboard && !touching && !hidden && resumed
    LaunchedEffect(autoHide, focused?.windowId) {
        if (autoHide) {
            delay(6000)
            hidden = true
        }
    }

    LaunchedEffect(wm.error) {
        val err = wm.error
        if (err != null && !showPicker) {
            RabbitToast.error(err)
            manager.clearError()
        }
    }

    var dropTarget by remember { mutableStateOf<RemoteWindow?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = dropTarget ?: return@rememberLauncherForActivityResult
        dropTarget = null
        if (wm.focusedWindowId != target.windowId || session.watchOnly || hostScreen?.locked == true ||
            session.status !is SessionStatus.Streaming) return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val staged = withContext(Dispatchers.IO) { stageForDrop(context, uri) }
            if (staged == null) {
                RabbitToast.error(context.getString(R.string.wm_err_drop_failed))
                return@launch
            }
            if (manager.state.value.focusedWindowId != target.windowId || viewModel.hostScreenState.value?.locked == true ||
                viewModel.sessionState.value.watchOnly || viewModel.sessionState.value.status !is SessionStatus.Streaming) return@launch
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
            showKeyboard -> closeKeyboard()
            pickerOpen && wm.tabs.isNotEmpty() -> { pending = null; pickerOpen = false }
            else -> confirmExit = true
        }
    }

    val controls: @Composable () -> Unit = {
        WindowControls(
            state = wm, portrait = portrait, collapsed = hidden, enabled = enabled,
            restore = viewport?.original != null, touchMode = prefs.touchMode, more = more,
            onMore = { more = it }, onReveal = { hidden = false }, onApps = { pickerOpen = true },
            onSwitch = { filterApp = null; switcher = true },
            onKeyboard = { viewport?.beginTyping(terminal); showKeyboard = true },
            onFit = {
                if (focused != null && viewport != null && enabled) {
                    val old = viewport.original
                    if (old != null) {
                        manager.resizeWindow(focused.windowId, old.width, old.height)
                        viewport.original = null
                    } else if (focused.relW > 0 && focused.relH > 0 && viewport.full != IntSize.Zero) {
                        viewport.original = IntSize(focused.relW, focused.relH)
                        fitWindowToStage(manager, focused, viewport.full.width, viewport.full.height)
                    }
                }
            },
            onTouch = viewModel::setTouchMode,
            onSendFile = { dropTarget = focused; filePicker.launch(arrayOf("*/*")) },
            onSettings = { showAudio = true },
            onRescue = { manager.setDisplayScheme(WindowDisplayScheme.PhysicalScreen, rescueToMain = true) },
            onDesktop = ::enterDesktop, onDisconnect = { confirmExit = true },
        )
    }

    Box(Modifier.fillMaxSize().background(SessionPalette.canvas).pointerInput(Unit) {
        try {
            awaitPointerEventScope {
                while (true) touching = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
            }
        } finally { touching = false }
    }) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (focused != null && viewport != null && !showPicker) {
                    key(focused.windowId) {
                        WindowStage(
                            window = focused,
                            state = wm,
                            touchMode = prefs.touchMode,
                            sensitivity = prefs.pointerSensitivity,
                            naturalScroll = prefs.naturalScroll,
                            watchOnly = !enabled || blocked,
                            typing = showKeyboard,
                            viewport = viewport,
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
                        shelf = shelf,
                        onPin = { id ->
                            save(shelf.toggle(id))
                            RabbitToast.info(context.getString(if (id in shelf.pinned) R.string.wm_pin else R.string.wm_unpin))
                        },
                        onOpenApp = { select(it.appId) },
                        canOpen = canControl && pending == null,
                        onRefresh = manager::listApps,
                        onRetry = { retry?.let { select(it) } ?: manager.listApps() },
                        onSettings = { showAudio = true },
                        onEnterDesktop = ::enterDesktop,
                        onClose = {
                            pending = null
                            if (wm.tabs.isNotEmpty()) pickerOpen = false else confirmExit = true
                        },
                    )
                } else if (!portrait && !showKeyboard) controls()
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
                                target?.let(::focus)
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
                        onCancel = { manager.cancelDrop()?.let(RabbitToast::info) },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp),
                    )
                }
            }
            if (!showPicker && portrait && !showKeyboard) controls()
            if (showKeyboard && editor != null && input != null) {
                key(input) {
                    WindowKeyboard(
                        editor, input, wm.caps?.supportsUnicodeText == true, terminal,
                        onHideOnEnterChange = { enabled ->
                            input.hideOnEnter = enabled
                            store.edit().putBoolean(enterPref, enabled).apply()
                        },
                        onClose = ::closeKeyboard,
                    )
                }
            }
        }
    }

    if (switcher) WindowSwitcher(
        state = wm, appId = filterApp, canControl = canControl, onDismiss = { switcher = false },
        onFocus = ::focus, onClose = manager::closeWindow, onStop = { manager.closeApp(it) },
    )
    if (showAudio) {
        AudioSettingsDialog(
            state = wm,
            onApply = { enabled, mute, mode, scheme ->
                if (scheme != wm.displayScheme && canControl) manager.setDisplayScheme(scheme)
                if (wm.caps?.supportsAppAudio == true) manager.setAudio(enabled, mute, mode)
            },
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
    val area = window.relW.coerceAtLeast(1).toDouble() * window.relH.coerceAtLeast(1)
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

@Composable
private fun WindowStage(
    window: RemoteWindow,
    state: WindowModeState,
    touchMode: TouchInputMode,
    sensitivity: Float,
    naturalScroll: Boolean,
    watchOnly: Boolean,
    typing: Boolean,
    viewport: WindowViewport,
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
            stage?.let {
                viewport.zoom = it.zoomScale
                viewport.panX = it.panX
                viewport.panY = it.panY
            }
            if (attachedStream != 0) runCatching { Core.attachWindowSurface(attachedStream, null) }
        }
    }
    Box(Modifier.fillMaxSize().windowViewport(viewport, typing, stage)) {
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
                view.post { view.setZoomAndPan(viewport.zoom, viewport.panX, viewport.panY) }
                val wid = window.windowId
                val touch = PrecisionTouchLayer(
                    context = ctx,
                    stageProvider = { view },
                    trackpadOnly = false,
                    onMove = { nx, ny ->
                        viewport.cursor = nx to ny
                        RemoteInputRouter.windowMove(wid, nx, ny)
                    },
                    onButton = { btn, pressed ->
                        if (pressed && btn == 0) viewport.point = viewport.cursor
                        RemoteInputRouter.windowButton(wid, btn, pressed)
                    },
                    onWheel = { delta, horiz -> RemoteInputRouter.windowWheel(wid, delta, horiz) },
                )
                touch.tag = TOUCH_TAG
                touch.directTouchOffset = false
                touch.syncNormalizedPosition(viewport.cursor.first, viewport.cursor.second)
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
    if (typing) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
            val visible = constraints.maxHeight
            Box(Modifier.width(36.dp).height(76.dp).background(SessionPalette.chrome.copy(alpha = .72f),
                RoundedCornerShape(14.dp)).pointerInput(stage, visible) {
                detectVerticalDragGestures { change, dy ->
                    change.consume()
                    val (x, y) = viewport.anchor
                    val anchor = stage?.mapNormalizedToViewPoint(x, y)?.second ?: return@detectVerticalDragGestures
                    viewport.pan(dy, visible, anchor)
                }
            }, contentAlignment = Alignment.Center) {
                Text("↕", color = SessionPalette.text, fontSize = 21.sp)
            }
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
                    tag = TOUCH_TAG
                    directTouchOffset = false
                    inputMode = TouchInputMode.DirectTouch
                    this.watchOnly = watchOnly
                }
                view.addView(touch, android.widget.FrameLayout.LayoutParams(-1, -1))
                view
            },
            update = { view ->
                (view.findViewWithTag<android.view.View>(TOUCH_TAG) as? PrecisionTouchLayer)?.watchOnly = watchOnly
            },
            modifier = Modifier.fillMaxSize(),
        )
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
    onApply: (Boolean, Boolean, WindowAudioMode, WindowDisplayScheme) -> Unit,
    onDismiss: () -> Unit,
) {
    var scheme by remember { mutableStateOf(state.displayScheme) }
    var enabled by remember { mutableStateOf(state.audioEnabled) }
    var mute by remember { mutableStateOf(state.muteHost) }
    var systemMix by remember { mutableStateOf(state.audioMode == WindowAudioMode.SystemMix) }
    RabbitDialog(
        title = stringResource(R.string.wm_settings),
        confirmLabel = stringResource(R.string.common_confirm),
        dismissLabel = stringResource(R.string.common_cancel),
        darkSessionStyle = true,
        onDismissRequest = onDismiss,
        onConfirm = {
            onApply(enabled, mute, if (systemMix) WindowAudioMode.SystemMix else WindowAudioMode.SharedAppsOnly, scheme)
            onDismiss()
        },
    ) {
        if (state.caps?.supportsVirtualDisplay == true) {
            SchemeSegment(scheme, { scheme = it }, Modifier.fillMaxWidth())
        }
        if (state.caps?.supportsAppAudio != true) return@RabbitDialog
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
