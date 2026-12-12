package com.rabbitcontrol.android.ui.session

import android.content.res.Configuration
import android.view.MotionEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rabbitcontrol.android.error.RcErrorCodes
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.data.ConnectionModePref
import com.rabbitcontrol.android.core.data.DeviceToolKind
import com.rabbitcontrol.android.core.data.OrientationPreference
import com.rabbitcontrol.android.core.data.PortraitLayoutMode
import com.rabbitcontrol.android.core.data.QuickActionKind
import com.rabbitcontrol.android.core.data.TouchInputMode
import com.rabbitcontrol.android.core.input.ImeInputBridge
import com.rabbitcontrol.android.core.input.PrecisionTouchLayer
import com.rabbitcontrol.android.core.input.ScancodeMapper
import com.rabbitcontrol.android.core.nativebridge.DisplayConfigModel
import com.rabbitcontrol.android.core.nativebridge.HudSnapshotModel
import com.rabbitcontrol.android.core.nativebridge.MediaDiagnosticsModel
import com.rabbitcontrol.android.core.nativebridge.NegotiatedStreamInfo
import com.rabbitcontrol.android.core.nativebridge.formatVideoCodecLabel
import com.rabbitcontrol.android.core.session.NetworkDiagnosticsFormatter
import com.rabbitcontrol.android.core.session.NetworkDiagnosticsModel
import com.rabbitcontrol.android.core.session.SessionStatus
import com.rabbitcontrol.android.core.session.formatSessionErrorDetail
import com.rabbitcontrol.android.core.session.isWaitingForFirstFrame
import com.rabbitcontrol.android.core.session.shouldDisconnectOnBack
import com.rabbitcontrol.android.core.video.NativeVideoStageView
import com.rabbitcontrol.android.session.Core
import com.rabbitcontrol.android.ui.components.RabbitDialog
import com.rabbitcontrol.android.ui.components.RcErrorHub
import com.rabbitcontrol.android.ui.theme.RabbitElevation
import com.rabbitcontrol.android.ui.theme.RabbitRadius
import com.rabbitcontrol.android.ui.theme.SessionPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

private data class EditingSlotTarget(
    val side: SidebarSide,
    val index: Int,
)

@Composable
fun DesktopSessionScreen(
    viewModel: SessionViewModel,
    onOpenTool: (DeviceToolKind) -> Unit,
    onExitSession: () -> Unit,
) {
    val state by viewModel.sessionState.collectAsStateWithLifecycle()
    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val stickyMods by viewModel.stickyModifiers.collectAsStateWithLifecycle()
    val keyboardMode by viewModel.keyboardMode.collectAsStateWithLifecycle()
    val keyboardBarVisible = keyboardMode != RemoteKeyboardMode.Hidden
    val drawerOpen by viewModel.drawerOpen.collectAsStateWithLifecycle()
    val sidebarConfig by viewModel.sidebarConfig.collectAsStateWithLifecycle()
    val keymapState by viewModel.keymapState.collectAsStateWithLifecycle()
    val keymapEditing by viewModel.keymapEditing.collectAsStateWithLifecycle()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(SessionPalette.canvas),
    ) {
        val isPortrait = maxHeight >= maxWidth
        val isTabletDevice = LocalConfiguration.current.smallestScreenWidthDp >= 600
        val screenWidthPx = constraints.maxWidth.toFloat()
        val pxPerDp = if (maxWidth.value > 0f) screenWidthPx / maxWidth.value else 1f
        val screenHeightPx = constraints.maxHeight.toFloat()
        val isMacTarget = remember(state.deviceOs) { ScancodeMapper.isMacOsTarget(state.deviceOs) }
        var virtualKbdDockedTop by remember { mutableStateOf(false) }
        var virtualKbdOffsetX by remember { mutableFloatStateOf(0f) }
        var virtualKbdOffsetY by remember { mutableFloatStateOf(0f) }

    val streamW = state.displayConfig?.width ?: state.negotiated?.width ?: 1920
    val streamH = state.displayConfig?.height ?: state.negotiated?.height ?: 1080
    val isRemoteVertical = streamH > streamW
    val usePortraitTrackpad = when (prefs.portraitLayoutMode) {
        PortraitLayoutMode.Auto -> !isRemoteVertical && !isTabletDevice
        PortraitLayoutMode.Fullscreen -> false
        PortraitLayoutMode.SplitTrackpad -> true
    }

    var stageRef by remember { mutableStateOf<NativeVideoStageView?>(null) }
    var overlayTouchRef by remember { mutableStateOf<PrecisionTouchLayer?>(null) }
    var bottomTrackpadRef by remember { mutableStateOf<PrecisionTouchLayer?>(null) }
    var imeBridgeRef by remember { mutableStateOf<ImeInputBridge?>(null) }
    var zoomScale by remember { mutableFloatStateOf(1f) }

    val modes = remember(isPortrait, state.watchOnly, state.targetId, sidebarConfig, usePortraitTrackpad) { MouseModeState() }
    val rightClickModHeld = modes.active == QuickActionKind.HoldRightClick
    val dragModHeld = modes.active == QuickActionKind.HoldDrag

    // Sync stream geometry & user touch prefs directly to native views without Compose recomposition
    LaunchedEffect(stageRef, state.negotiated, state.displayConfig) {
        val w = state.displayConfig?.width ?: state.negotiated?.width ?: 1920
        val h = state.displayConfig?.height ?: state.negotiated?.height ?: 1080
        val fps = state.displayConfig?.fps ?: state.negotiated?.fps ?: 120
        stageRef?.updateStreamGeometry(w, h, fps)
    }

    // Collected outside composition: smart-mode cursor shape changes must not recompose the session screen.
    LaunchedEffect(stageRef) {
        val stage = stageRef ?: return@LaunchedEffect
        viewModel.remoteCursorShape.collect { shape -> stage.applyRemoteCursorShape(shape) }
    }

    LaunchedEffect(stageRef, overlayTouchRef, bottomTrackpadRef, prefs, state.watchOnly, rightClickModHeld, dragModHeld) {
        stageRef?.setCursorVisibility(!state.watchOnly && prefs.touchMode == TouchInputMode.Trackpad)
        listOfNotNull(overlayTouchRef, bottomTrackpadRef).forEach { layer ->
            layer.inputMode = prefs.touchMode
            layer.sensitivity = prefs.pointerSensitivity
            layer.naturalScroll = prefs.naturalScroll
            layer.directTouchOffset = prefs.directTouchOffset
            layer.watchOnly = state.watchOnly
            layer.rightClickModifierHeld = rightClickModHeld
            layer.dragModifierHeld = dragModHeld
        }
    }

    LaunchedEffect(isPortrait) {
        stageRef?.resetZoom()
        zoomScale = 1f
    }
    LaunchedEffect(isPortrait, virtualKbdDockedTop, keyboardMode) {
        virtualKbdOffsetX = 0f
        virtualKbdOffsetY = 0f
    }

    // Idle dimming for the edge-snapped micro-pill (when sidebars are hidden)
    var lastPillTouchMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var pillDimmed by remember { mutableStateOf(false) }
    LaunchedEffect(lastPillTouchMs, drawerOpen) {
        pillDimmed = false
        if (!drawerOpen) {
            delay(3200L)
            pillDimmed = true
        }
    }
    val pillAlpha by animateFloatAsState(targetValue = if (pillDimmed) 0.38f else 0.95f, label = "pillAlpha")

    val firstFrameOverlayDismissed by viewModel.firstFrameOverlayDismissed.collectAsStateWithLifecycle()
    val waitingForFirstFrame = state.isWaitingForFirstFrame()
    LaunchedEffect(waitingForFirstFrame, state.targetId) {
        if (!waitingForFirstFrame) {
            viewModel.resetFirstFrameOverlayDismissed()
        }
    }
    var firstFrameSlow by remember { mutableStateOf(false) }
    LaunchedEffect(waitingForFirstFrame, firstFrameOverlayDismissed, state.targetId) {
        firstFrameSlow = false
        if (waitingForFirstFrame && !firstFrameOverlayDismissed) {
            delay(5000L)
            firstFrameSlow = true
        }
    }
    val showFirstFrameOverlay = waitingForFirstFrame && !firstFrameOverlayDismissed

    var passwordInput by remember { mutableStateOf("") }
    var dragLocked by remember { mutableStateOf(false) }
    fun releaseMouse() {
        modes.clear()
        overlayTouchRef?.cancelGesture()
        bottomTrackpadRef?.cancelGesture()
        if (dragLocked) {
            dragLocked = false
            stageRef?.setDragIndicator(false)
            Core.sendMouseButton(0, false)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { releaseMouse() }
    LaunchedEffect(isPortrait, state.watchOnly, state.status is SessionStatus.Streaming, sidebarConfig, usePortraitTrackpad) {
        releaseMouse()
    }
    var disconnectConfirm by remember { mutableStateOf(false) }
    val leaveSession = {
        viewModel.disconnect(false)
        onExitSession()
    }
    BackHandler(
        enabled = !disconnectConfirm &&
            (drawerOpen || state.status is SessionStatus.Streaming || state.status.shouldDisconnectOnBack()),
    ) {
        when {
            drawerOpen -> viewModel.setDrawerOpen(false)
            modes.active != null || dragLocked -> releaseMouse()
            showFirstFrameOverlay -> leaveSession()
            state.status is SessionStatus.Streaming -> disconnectConfirm = true
            else -> leaveSession()
        }
    }
    var initialControlTab by remember { mutableStateOf(ControlPanelTab.Controls) }
    var editingSlotTarget by remember { mutableStateOf<EditingSlotTarget?>(null) }
    var showGestureGuideOverride by remember { mutableStateOf(false) }

    val showGestureGuide = showGestureGuideOverride ||
        (!sidebarConfig.gestureGuideSeen &&
            state.status is SessionStatus.Streaming &&
            state.firstFrameSeen &&
            (isPortrait || sidebarConfig.showLandscapeSidebars))

    fun openControlPanel(tab: ControlPanelTab = ControlPanelTab.Controls) {
        releaseMouse()
        initialControlTab = tab
        viewModel.setDrawerOpen(true)
    }

    LaunchedEffect(keyboardMode) {
        when (keyboardMode) {
            RemoteKeyboardMode.SystemIme -> imeBridgeRef?.showSoftKeyboard()
            RemoteKeyboardMode.Hidden, RemoteKeyboardMode.VirtualFull -> imeBridgeRef?.hideSoftKeyboard()
        }
    }

    fun toggleKeyboardAndIme() {
        viewModel.toggleKeyboardBar()
    }

    fun handleQuickAction(kind: QuickActionKind) {
        when (kind) {
            QuickActionKind.ZoomIn -> zoomScale = stageRef?.stepZoomIn() ?: zoomScale
            QuickActionKind.ZoomOut -> zoomScale = stageRef?.stepZoomOut() ?: zoomScale
            QuickActionKind.ResetZoom -> {
                stageRef?.resetZoom()
                zoomScale = 1f
            }
            QuickActionKind.LocateCursor -> {
                viewModel.setDrawerOpen(false)
                stageRef?.locateCursor()
            }
            QuickActionKind.DragLock -> if (!state.watchOnly) {
                modes.clear()
                dragLocked = !dragLocked
                Core.sendMouseButton(0, dragLocked)
                stageRef?.setDragIndicator(dragLocked)
            }
            QuickActionKind.ToggleKeyboard -> toggleKeyboardAndIme()
            QuickActionKind.HoldRightClick, QuickActionKind.HoldDrag -> {
                if (!state.watchOnly && !dragLocked) modes.toggle(kind)
            }
            QuickActionKind.RightClick -> if (!state.watchOnly) overlayTouchRef?.clickRight()
            QuickActionKind.ToggleOrientation -> {
                val next = if (isPortrait) {
                    OrientationPreference.LandscapeFirst
                } else {
                    OrientationPreference.PortraitTrackpad
                }
                viewModel.setOrientationPref(next)
            }
            QuickActionKind.Empty -> Unit
            else -> viewModel.executeShortcutKey(kind)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Hidden 1x1 IME proxy
        AndroidView(
            factory = { ctx ->
                ImeInputBridge(
                    context = ctx,
                    dispatchRemoteKeyEvent = viewModel::dispatchRemoteKeyEvent,
                    onTapScancode = { sc -> viewModel.tapKey(sc) },
                    onSendAsciiText = { txt -> viewModel.sendAsciiText(txt) },
                    onPushSilentIme = { txt -> Core.pushImeSilent(txt) },
                    onSendPasteShortcut = { viewModel.sendPasteShortcut() },
                ).also { imeBridgeRef = it }
            },
            modifier = Modifier.size(1.dp),
        )

        var barsHidden by remember(isPortrait, sidebarConfig, state.targetId) { mutableStateOf(false) }
        val isLandscapeSidebars = !isPortrait && sidebarConfig.showLandscapeSidebars && !barsHidden
        val isLandscapeFullscreen = !isPortrait && !isLandscapeSidebars
        var touching by remember { mutableStateOf(false) }
        val canHide = isLandscapeSidebars && sidebarConfig.autoHideSidebars &&
            state.status is SessionStatus.Streaming && state.firstFrameSeen &&
            !touching && !drawerOpen && !keyboardBarVisible && !dragLocked && modes.active == null &&
            !keymapEditing && editingSlotTarget == null && !disconnectConfirm && !showGestureGuide
        LaunchedEffect(canHide) {
            if (canHide) {
                delay(6000L)
                barsHidden = true
            }
        }
        val density = LocalDensity.current
        val portraitTopInsetPx = WindowInsets.displayCutout.union(WindowInsets.statusBars).getTop(density)
        val portraitBottomInsetPx = WindowInsets.navigationBars.getBottom(density)

        // Single persistent stage slot: orientation, split-trackpad, and sidebar toggles only
        // resize/reposition NativeVideoStageView without detaching or recreating SurfaceView.
        Layout(
            modifier = Modifier
                .fillMaxSize()
                .background(SessionPalette.canvas)
                .pointerInput(isLandscapeSidebars) {
                    if (!isLandscapeSidebars) return@pointerInput
                    try {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                touching = event.changes.any { it.pressed }
                            }
                        }
                    } finally {
                        touching = false
                    }
                },
            content = {
                Box(modifier = Modifier.layoutId("stage")) {
                    VideoAndCursorAndroidView(
                        onStageCreated = { stg ->
                            stg.onZoomChanged = { zoomScale = it }
                            stageRef = stg
                        },
                        onTouchCreated = { overlayTouchRef = it },
                        onSurfaceReady = viewModel::attachSurface,
                        onSurfaceLost = viewModel::detachSurface,
                        onSyncedMove = { nx, ny ->
                            Core.sendMouseMove(nx, ny)
                            bottomTrackpadRef?.syncNormalizedPosition(nx, ny)
                        },
                    )

                    if (!state.watchOnly && (rightClickModHeld || dragModHeld)) {
                        overlayTouchRef?.let { layer ->
                            HeldModifierTouchOverlay(layer, rightClickModHeld, modes)
                        }
                    }

                    SessionKeyMappingOverlay(
                        keymapState = keymapState,
                        editing = keymapEditing,
                        onExecuteQuickAction = ::handleQuickAction,
                        onSelectProfile = viewModel::selectKeymapProfile,
                        onOpacityChange = viewModel::setKeymapOpacity,
                        onMoveItem = viewModel::moveKeymapItem,
                        onResizeItem = viewModel::resizeKeymapItem,
                        onAddItem = viewModel::addKeymapItem,
                        onRemoveItem = viewModel::removeKeymapItem,
                        onResetProfile = viewModel::resetActiveKeymapProfile,
                        onDoneEditing = { viewModel.setKeymapEditing(false) },
                    )

                    val showModifier = !state.watchOnly && !isLandscapeFullscreen && (rightClickModHeld || dragModHeld)
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .fillMaxWidth()
                            .then(if (isLandscapeFullscreen) Modifier.systemBarsPadding() else Modifier)
                            .padding(if (isLandscapeFullscreen) 14.dp else 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (state.watchOnly) {
                                WatchModeBadge()
                            } else if (showModifier) {
                                ModifierModeBadge(
                                    text = stringResource(
                                        when {
                                            modes.locked == modes.active && rightClickModHeld -> R.string.session_banner_right_locked
                                            modes.locked == modes.active -> R.string.session_banner_drag_locked
                                            rightClickModHeld -> R.string.session_banner_right_hold
                                            else -> R.string.session_banner_drag_hold
                                        },
                                    ),
                                    accentColor = if (rightClickModHeld) Color(0xFF4C8DFF) else Color(0xFF34C759),
                                )
                            }
                            if (zoomScale > 1.02f) {
                                ZoomBadge(
                                    zoomScale = zoomScale,
                                    onReset = { handleQuickAction(QuickActionKind.ResetZoom) },
                                )
                            }
                        }
                        if (prefs.showHud && state.negotiated != null) {
                            BoxWithConstraints(Modifier.padding(start = 6.dp)) {
                                LiveMiniHudBadge(
                                    hudFlow = viewModel.hud,
                                    mediaFlow = viewModel.media,
                                    networkDiagnosticsFlow = viewModel.networkDiagnostics,
                                    displayConfig = state.displayConfig,
                                    negotiated = state.negotiated,
                                    preferHardware = prefs.preferHardwareDecode,
                                    compact = maxWidth < 194.dp,
                                    onClick = { openControlPanel(ControlPanelTab.Display) },
                                )
                            }
                        }
                    }
                }

                if (isPortrait) {
                    Column(
                        modifier = Modifier
                            .layoutId("portrait_bottom")
                            .fillMaxSize(),
                    ) {
                        if (usePortraitTrackpad) {
                            // Middle Ergonomic Action Dock
                            HorizontalDivider(color = SessionPalette.border, thickness = 1.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .background(SessionPalette.chrome)
                                    .padding(horizontal = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CompactStripButton(
                                    label = stringResource(R.string.preview_btn_left),
                                    active = false,
                                    onClick = {
                                        if (state.watchOnly) return@CompactStripButton
                                        if (dragLocked) {
                                            releaseMouse()
                                        } else {
                                            Core.sendMouseButton(0, true)
                                            Core.sendMouseButton(0, false)
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                CompactStripButton(
                                    label = stringResource(if (dragLocked) R.string.session_drag_active else R.string.session_drag),
                                    active = dragLocked,
                                    onClick = { handleQuickAction(QuickActionKind.DragLock) },
                                    modifier = Modifier.weight(1f),
                                )
                                CompactStripButton(
                                    label = stringResource(R.string.preview_btn_right),
                                    active = false,
                                    onClick = {
                                        handleQuickAction(QuickActionKind.RightClick)
                                    },
                                    modifier = Modifier.weight(0.9f),
                                )
                                Box(modifier = Modifier.width(1.dp).height(22.dp).background(SessionPalette.border))
                                IconButton(
                                    onClick = { viewModel.setPortraitLayoutMode(PortraitLayoutMode.Fullscreen) },
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Fullscreen,
                                        contentDescription = stringResource(R.string.session_cd_fullscreen),
                                        tint = SessionPalette.text,
                                    )
                                }
                                IconButton(onClick = ::toggleKeyboardAndIme, modifier = Modifier.size(40.dp)) {
                                    Icon(
                                        imageVector = Icons.Rounded.Keyboard,
                                        contentDescription = stringResource(R.string.session_cd_keyboard),
                                        tint = if (keyboardBarVisible) SessionPalette.accentText else SessionPalette.text,
                                    )
                                }
                                IconButton(
                                    onClick = { openControlPanel(ControlPanelTab.Controls) },
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Tune,
                                        contentDescription = stringResource(R.string.session_cd_control_center),
                                        tint = SessionPalette.accentText,
                                    )
                                }
                            }
                            HorizontalDivider(color = SessionPalette.border, thickness = 1.dp)

                            // Dedicated Bottom Precision Trackpad
                            DisposableEffect(Unit) {
                                onDispose { bottomTrackpadRef = null }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .background(SessionPalette.trackpad),
                            ) {
                                AndroidView(
                                    factory = { ctx ->
                                        PrecisionTouchLayer(
                                            context = ctx,
                                            stageProvider = { stageRef },
                                            trackpadOnly = true,
                                            onMove = { nx, ny ->
                                                Core.sendMouseMove(nx, ny)
                                                overlayTouchRef?.syncNormalizedPosition(nx, ny)
                                            },
                                            onButton = { btn, pressed -> Core.sendMouseButton(btn, pressed) },
                                            onWheel = { delta, horiz -> Core.sendMouseWheel(delta, horiz) },
                                        ).also { bottomTrackpadRef = it }
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                )
                                Text(
                                    text = stringResource(R.string.session_trackpad_hint),
                                    color = SessionPalette.muted.copy(alpha = 0.65f),
                                    fontSize = 11.sp,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 12.dp),
                                )
                            }
                        } else {
                            // Compact Portrait Fullscreen Bottom Bar
                            HorizontalDivider(color = SessionPalette.border, thickness = 1.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp)
                                    .background(SessionPalette.chrome),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MouseModeButton(
                                    mode = QuickActionKind.HoldRightClick,
                                    modes = modes,
                                    enabled = !state.watchOnly && !dragLocked,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                )
                                PortraitBarButton(
                                    icon = Icons.Rounded.TouchApp,
                                    label = stringResource(R.string.session_trackpad),
                                    active = false,
                                    onClick = { viewModel.setPortraitLayoutMode(PortraitLayoutMode.SplitTrackpad) },
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                )
                                PortraitBarButton(
                                    icon = Icons.Rounded.Keyboard,
                                    label = stringResource(R.string.session_cd_keyboard),
                                    active = keyboardBarVisible,
                                    onClick = ::toggleKeyboardAndIme,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                )
                                PortraitBarButton(
                                    icon = Icons.Rounded.ScreenRotation,
                                    label = stringResource(R.string.session_landscape),
                                    active = false,
                                    onClick = { handleQuickAction(QuickActionKind.ToggleOrientation) },
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                )
                                PortraitBarButton(
                                    icon = Icons.Rounded.Tune,
                                    label = stringResource(R.string.session_actions),
                                    active = false,
                                    tintAccent = true,
                                    onClick = { openControlPanel(ControlPanelTab.Controls) },
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                )
                            }
                        }
                    }
                } else if (isLandscapeSidebars) {
                    SidebarSide.entries.forEach { side ->
                        val left = side == SidebarSide.Left
                        Box(modifier = Modifier.layoutId(if (left) "left_sidebar" else "right_sidebar")) {
                            LandscapeSidebar(
                                side = side,
                                slots = if (left) sidebarConfig.leftSlots else sidebarConfig.rightSlots,
                                modes = modes,
                                zoomScale = zoomScale,
                                dragLocked = dragLocked,
                                audioMuted = state.audioMuted,
                                showHud = prefs.showHud,
                                keymapEnabled = keymapState.enabled,
                                keyboardVisible = keyboardBarVisible,
                                watchOnly = state.watchOnly,
                                onOpenControls = { openControlPanel() },
                                onSlotClick = ::handleQuickAction,
                                onEdit = { idx ->
                                    releaseMouse()
                                    editingSlotTarget = EditingSlotTarget(side, idx)
                                },
                            )
                        }
                    }
                }
            },
        ) { measurables, constraints ->
            val totalW = constraints.maxWidth
            val totalH = constraints.maxHeight
            val stageMeasurable = measurables.first { it.layoutId == "stage" }

            when {
                isPortrait -> {
                    val bottomMeasurable = measurables.firstOrNull { it.layoutId == "portrait_bottom" }
                    val availH = (totalH - portraitTopInsetPx - portraitBottomInsetPx).coerceAtLeast(0)
                    val stageH: Int
                    val bottomH: Int
                    if (usePortraitTrackpad) {
                        val fixedDockH = 52.dp.roundToPx()
                        val remH = (availH - fixedDockH).coerceAtLeast(0)
                        stageH = (remH * 0.45f).roundToInt().coerceAtLeast(0)
                        bottomH = (availH - stageH).coerceAtLeast(0)
                    } else {
                        val fixedBarH = 57.dp.roundToPx().coerceAtMost(availH)
                        stageH = (availH - fixedBarH).coerceAtLeast(0)
                        bottomH = fixedBarH
                    }
                    val stagePlaceable = stageMeasurable.measure(Constraints.fixed(totalW, stageH))
                    val bottomPlaceable = bottomMeasurable?.measure(Constraints.fixed(totalW, bottomH))
                    layout(totalW, totalH) {
                        stagePlaceable.placeRelative(0, portraitTopInsetPx)
                        bottomPlaceable?.placeRelative(0, portraitTopInsetPx + stageH)
                    }
                }
                isLandscapeSidebars -> {
                    val leftMeasurable = measurables.firstOrNull { it.layoutId == "left_sidebar" }
                    val rightMeasurable = measurables.firstOrNull { it.layoutId == "right_sidebar" }
                    val sideConstraints = Constraints(
                        minWidth = 0,
                        maxWidth = totalW,
                        minHeight = totalH,
                        maxHeight = totalH,
                    )
                    val leftPlaceable = leftMeasurable?.measure(sideConstraints)
                    val rightPlaceable = rightMeasurable?.measure(sideConstraints)
                    val leftW = leftPlaceable?.width ?: 0
                    val rightW = rightPlaceable?.width ?: 0
                    val stageW = (totalW - leftW - rightW).coerceAtLeast(0)
                    val stagePlaceable = stageMeasurable.measure(Constraints.fixed(stageW, totalH))
                    layout(totalW, totalH) {
                        leftPlaceable?.placeRelative(0, 0)
                        stagePlaceable.placeRelative(leftW, 0)
                        rightPlaceable?.placeRelative(leftW + stageW, 0)
                    }
                }
                else -> {
                    val stagePlaceable = stageMeasurable.measure(Constraints.fixed(totalW, totalH))
                    layout(totalW, totalH) {
                        stagePlaceable.placeRelative(0, 0)
                    }
                }
            }
        }

        if (barsHidden) {
            SidebarRevealHandles { barsHidden = false }
        } else if (isLandscapeFullscreen) {
            EdgeSnappedMicroPill(
                alpha = pillAlpha,
                keyboardActive = keyboardBarVisible,
                touchMode = prefs.touchMode,
                onTouch = { lastPillTouchMs = System.currentTimeMillis() },
                onToggleKeyboard = {
                    lastPillTouchMs = System.currentTimeMillis()
                    toggleKeyboardAndIme()
                },
                onToggleTouchMode = {
                    lastPillTouchMs = System.currentTimeMillis()
                    handleQuickAction(QuickActionKind.ToggleTouchMode)
                },
                onOpenControlPanel = {
                    lastPillTouchMs = System.currentTimeMillis()
                    openControlPanel(ControlPanelTab.Controls)
                },
            )
        }

        // Pinned-Anchor Floating System IME Extended Bar (lifts cleanly above IME)
        AnimatedVisibility(
            visible = keyboardMode == RemoteKeyboardMode.SystemIme && !state.watchOnly,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .imePadding()
                .then(if (isPortrait) Modifier.navigationBarsPadding() else Modifier)
                .padding(bottom = 4.dp),
        ) {
            SessionKeyboardBar(
                isPortrait = isPortrait,
                isTablet = isTabletDevice,
                isMacHost = isMacTarget,
                stickyMods = stickyMods,
                onToggleMod = viewModel::toggleStickyModifier,
                onTapKey = { sc, modBit, modSc -> viewModel.tapKey(sc, modBit, modSc) },
                onShowIme = { imeBridgeRef?.showSoftKeyboard() },
                onSwitchToVirtual = { viewModel.setKeyboardMode(RemoteKeyboardMode.VirtualFull) },
                onPushClipboard = { viewModel.pushPhoneClipboard() },
                onClose = { viewModel.setKeyboardMode(RemoteKeyboardMode.Hidden) },
            )
        }

        // UU-Remote Style Built-In Full Virtual Keyboard (PC/Mac 5-row QWERTY)
        AnimatedVisibility(
            visible = keyboardMode == RemoteKeyboardMode.VirtualFull && !state.watchOnly,
            enter = fadeIn() + slideInVertically { if (virtualKbdDockedTop) -it / 2 else it / 2 },
            exit = fadeOut() + slideOutVertically { if (virtualKbdDockedTop) -it / 2 else it / 2 },
            modifier = Modifier
                .align(if (virtualKbdDockedTop) Alignment.TopCenter else Alignment.BottomCenter)
                .offset { IntOffset(virtualKbdOffsetX.roundToInt(), virtualKbdOffsetY.roundToInt()) },
        ) {
            val maxDragY = screenHeightPx * 0.55f
            val virtualKbdWidthDp = if (isTabletDevice) 780f else 480f
            val maxDragX = if (isPortrait && !isTabletDevice) {
                0f
            } else {
                ((screenWidthPx - (virtualKbdWidthDp * pxPerDp).coerceAtMost(screenWidthPx)) * 0.5f).coerceAtLeast(0f)
            }
            SessionVirtualKeyboard(
                isPortrait = isPortrait,
                isTablet = isTabletDevice,
                isMacHost = isMacTarget,
                stickyMods = stickyMods,
                dockedTop = virtualKbdDockedTop,
                onToggleMod = viewModel::toggleStickyModifier,
                onPressKey = viewModel::pressVirtualKey,
                onRepeatKey = viewModel::repeatVirtualKey,
                onReleaseKey = viewModel::releaseVirtualKey,
                onTapComboKey = { sc, modBit, modSc -> viewModel.tapKey(sc, modBit, modSc) },
                onPushClipboard = { viewModel.pushPhoneClipboard() },
                onSwitchToSystemIme = { viewModel.setKeyboardMode(RemoteKeyboardMode.SystemIme) },
                onToggleDock = { virtualKbdDockedTop = !virtualKbdDockedTop },
                onDrag = { dx, dy ->
                    virtualKbdOffsetX = (virtualKbdOffsetX + dx).coerceIn(-maxDragX, maxDragX)
                    virtualKbdOffsetY = if (virtualKbdDockedTop) {
                        (virtualKbdOffsetY + dy).coerceIn(0f, maxDragY)
                    } else {
                        (virtualKbdOffsetY + dy).coerceIn(-maxDragY, 0f)
                    }
                },
                onDragEnd = {
                    val threshold = screenHeightPx * 0.40f
                    if (!virtualKbdDockedTop && virtualKbdOffsetY < -threshold) {
                        virtualKbdDockedTop = true
                        virtualKbdOffsetY = 0f
                    } else if (virtualKbdDockedTop && virtualKbdOffsetY > threshold) {
                        virtualKbdDockedTop = false
                        virtualKbdOffsetY = 0f
                    }
                },
                onClose = { viewModel.setKeyboardMode(RemoteKeyboardMode.Hidden) },
            )
        }

        // 3-Step Interactive Gesture Onboarding Guide
        if (showGestureGuide) {
            SessionGestureGuide(
                isPortrait = isPortrait,
                onFinish = {
                    showGestureGuideOverride = false
                    viewModel.markGestureGuideSeen()
                },
            )
        }

        // Connection / First-Frame / Switching / Reconnecting Overlay
        val st = state.status
        val isConnectingLike = st is SessionStatus.Connecting ||
            st is SessionStatus.Switching ||
            st is SessionStatus.Reconnecting
        val showLoadingOverlay = isConnectingLike || showFirstFrameOverlay
        var lastLoadingMsg by remember { mutableStateOf("") }
        val activeLoadingMsg = when {
            st is SessionStatus.Connecting -> st.label
            st is SessionStatus.Switching -> st.reason
            st is SessionStatus.Reconnecting -> st.reason
            showFirstFrameOverlay -> stringResource(R.string.session_stage_first_frame)
            else -> lastLoadingMsg
        }
        if (showLoadingOverlay && activeLoadingMsg.isNotEmpty()) {
            lastLoadingMsg = activeLoadingMsg
        }
        AnimatedVisibility(
            visible = showLoadingOverlay,
            enter = fadeIn(animationSpec = tween(120)),
            exit = fadeOut(animationSpec = tween(180)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(SessionPalette.scrim)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(RabbitRadius.Xl),
                    color = SessionPalette.chromeElevated,
                    tonalElevation = 0.dp,
                    shadowElevation = RabbitElevation.Floating,
                    border = BorderStroke(1.dp, SessionPalette.border),
                    modifier = Modifier.width(308.dp),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp),
                    ) {
                        CircularProgressIndicator(color = SessionPalette.accent, strokeWidth = 3.dp)
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            state.deviceName.ifBlank { state.targetId },
                            color = SessionPalette.text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = activeLoadingMsg.ifEmpty { lastLoadingMsg },
                            color = SessionPalette.muted,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                        if (showFirstFrameOverlay && firstFrameSlow) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.session_first_frame_slow_hint),
                                color = SessionPalette.muted.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(
                                    onClick = { viewModel.requestIdr() },
                                    shape = RoundedCornerShape(RabbitRadius.Md),
                                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SessionPalette.accent,
                                        contentColor = Color.White,
                                    ),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        text = stringResource(R.string.session_first_frame_refresh),
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                TextButton(
                                    onClick = { viewModel.dismissFirstFrameOverlay() },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        text = stringResource(R.string.session_first_frame_dismiss),
                                        color = SessionPalette.text,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            TextButton(onClick = { viewModel.reconnectCurrent() }) {
                                Text(
                                    text = stringResource(R.string.session_reconnect),
                                    color = SessionPalette.accentText,
                                    fontSize = 12.sp,
                                )
                            }
                        } else if (isConnectingLike && st !is SessionStatus.Switching) {
                            Spacer(modifier = Modifier.height(14.dp))
                            SessionOverlayConnectionModeBar(
                                selected = prefs.connectionMode,
                                onSelect = viewModel::setConnectionMode,
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        TextButton(onClick = leaveSession) {
                            Text(stringResource(R.string.session_cancel_connect), color = SessionPalette.dangerText)
                        }
                    }
                }
            }
        }

        when (st) {
            is SessionStatus.Error, is SessionStatus.Ended -> {
                val uiErr = when (st) {
                    is SessionStatus.Error -> st.uiError
                    is SessionStatus.Ended -> st.uiError
                    else -> null
                }
                val title = uiErr?.title?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.session_not_ready)
                val reason = uiErr?.message?.takeIf { it.isNotBlank() }
                    ?: if (st is SessionStatus.Error) st.message else (st as SessionStatus.Ended).reason
                val suggestion = uiErr?.suggestion?.takeIf { it.isNotBlank() && it != reason }
                val detailText = formatSessionErrorDetail(uiErr)
                var showDetail by remember(uiErr?.code, uiErr?.detail) { mutableStateOf(false) }
                val lowerReason = reason.lowercase()
                val needsPassword = uiErr?.code == RcErrorCodes.SESSION_AUTH_REJECTED ||
                    lowerReason.contains("password") ||
                    lowerReason.contains("auth") ||
                    lowerReason.contains("denied") ||
                    lowerReason.contains("unauthorized") ||
                    reason.contains("密码") ||
                    reason.contains("密碼") ||
                    reason.contains("拒绝") ||
                    reason.contains("拒絕")
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(SessionPalette.scrim)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(RabbitRadius.Xl),
                        color = SessionPalette.chromeElevated,
                        tonalElevation = 0.dp,
                        shadowElevation = RabbitElevation.Floating,
                        border = BorderStroke(1.dp, SessionPalette.border),
                        modifier = Modifier
                            .width(340.dp)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(title, color = SessionPalette.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(reason, color = SessionPalette.muted, fontSize = 13.sp)
                            if (suggestion != null) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(suggestion, color = SessionPalette.muted.copy(alpha = 0.85f), fontSize = 12.sp)
                            }
                            if (detailText != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(RabbitRadius.Sm))
                                        .clickable { showDetail = !showDetail }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = stringResource(
                                            if (showDetail) R.string.err_hide_detail else R.string.err_show_detail,
                                        ),
                                        fontSize = 12.sp,
                                        color = SessionPalette.muted,
                                    )
                                    Icon(
                                        imageVector = if (showDetail) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                        contentDescription = null,
                                        tint = SessionPalette.muted,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                                if (showDetail) {
                                    Text(
                                        text = detailText,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = SessionPalette.muted,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(RabbitRadius.Sm))
                                            .background(SessionPalette.trackpad)
                                            .border(1.dp, SessionPalette.border, RoundedCornerShape(RabbitRadius.Sm))
                                            .padding(10.dp),
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            SessionOverlayConnectionModeBar(
                                selected = prefs.connectionMode,
                                onSelect = viewModel::setConnectionMode,
                            )
                            if (needsPassword) {
                                var passwordVisible by remember { mutableStateOf(false) }
                                Spacer(modifier = Modifier.height(14.dp))
                                OutlinedTextField(
                                    value = passwordInput,
                                    onValueChange = { passwordInput = it },
                                    placeholder = { Text(stringResource(R.string.session_host_pw_hint), color = SessionPalette.muted) },
                                    singleLine = true,
                                    trailingIcon = {
                                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                            Icon(
                                                imageVector = if (passwordVisible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                                                contentDescription = stringResource(
                                                    if (passwordVisible) R.string.common_hide_password else R.string.common_show_password,
                                                ),
                                                tint = if (passwordVisible) SessionPalette.accentText else SessionPalette.muted,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    },
                                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                    shape = RoundedCornerShape(RabbitRadius.Md),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = SessionPalette.text,
                                        unfocusedTextColor = SessionPalette.text,
                                        focusedContainerColor = SessionPalette.trackpad,
                                        unfocusedContainerColor = SessionPalette.trackpad,
                                        focusedBorderColor = SessionPalette.accent,
                                        unfocusedBorderColor = SessionPalette.border,
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Button(
                                    onClick = { viewModel.retryWithPassword(passwordInput) },
                                    enabled = passwordInput.isNotEmpty(),
                                    shape = RoundedCornerShape(RabbitRadius.Md),
                                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = SessionPalette.accent, contentColor = Color.White),
                                    modifier = Modifier.fillMaxWidth().height(48.dp),
                                ) {
                                    Text(stringResource(R.string.session_verify_reconnect), fontWeight = FontWeight.Medium)
                                }
                            } else {
                                val offerTakeover = (st as? SessionStatus.Ended)?.takeoverAvailable == true
                                if (offerTakeover) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        stringResource(R.string.detail_takeover_hint),
                                        color = SessionPalette.muted.copy(alpha = 0.85f),
                                        fontSize = 12.sp,
                                    )
                                }
                                Spacer(modifier = Modifier.height(14.dp))
                                Button(
                                    onClick = {
                                        if (offerTakeover) viewModel.retryWithTakeover() else viewModel.retryWithPassword(passwordInput)
                                    },
                                    shape = RoundedCornerShape(RabbitRadius.Md),
                                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = SessionPalette.accent, contentColor = Color.White),
                                    modifier = Modifier.fillMaxWidth().height(48.dp),
                                ) {
                                    Text(
                                        stringResource(if (offerTakeover) R.string.detail_takeover else R.string.session_reconnect),
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            TextButton(onClick = leaveSession) { Text(stringResource(R.string.common_back), color = SessionPalette.muted) }
                        }
                    }
                }
            }

            else -> Unit
        }

        // Right-Docked Side Drawer (Landscape) / Compact Half-Sheet (Portrait) Control Center
        AnimatedVisibility(
            visible = drawerOpen,
            enter = fadeIn(animationSpec = tween(180)),
            exit = fadeOut(animationSpec = tween(150)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.22f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { viewModel.setDrawerOpen(false) },
                    ),
            )
        }

        val controlPanelBottomSheet = isPortrait && !isTabletDevice
        AnimatedVisibility(
            visible = drawerOpen,
            enter = if (controlPanelBottomSheet) {
                slideInVertically(animationSpec = tween(220)) { it }
            } else {
                slideInHorizontally(animationSpec = tween(220)) { it }
            },
            exit = if (controlPanelBottomSheet) {
                slideOutVertically(animationSpec = tween(180)) { it }
            } else {
                slideOutHorizontally(animationSpec = tween(180)) { it }
            },
            modifier = Modifier.align(if (controlPanelBottomSheet) Alignment.BottomCenter else Alignment.CenterEnd),
        ) {
            SessionControlPanel(
                viewModel = viewModel,
                isPortrait = controlPanelBottomSheet,
                isTablet = isTabletDevice,
                initialTab = initialControlTab,
                onQuickAction = ::handleQuickAction,
                onEditSidebarSlot = { side, idx ->
                    viewModel.setDrawerOpen(false)
                    editingSlotTarget = EditingSlotTarget(side, idx)
                },
                onEditKeymap = {
                    viewModel.setDrawerOpen(false)
                    viewModel.setKeymapEditing(true)
                },
                onShowGestureGuide = {
                    viewModel.setDrawerOpen(false)
                    showGestureGuideOverride = true
                },
                onShowKeyboard = {
                    viewModel.setDrawerOpen(false)
                    viewModel.setKeyboardBarVisible(true)
                },
                onPushClipboard = {
                    viewModel.pushPhoneClipboard()
                    viewModel.setDrawerOpen(false)
                },
                onOpenTool = { kind ->
                    viewModel.setDrawerOpen(false)
                    onOpenTool(kind)
                },
                onRequestDisconnect = {
                    viewModel.setDrawerOpen(false)
                    disconnectConfirm = true
                },
                onDismiss = { viewModel.setDrawerOpen(false) },
            )
        }

        // Left/Right Sidebar Customizer Modal
        val target = editingSlotTarget
        if (target != null) {
            val currentSlots = if (target.side == SidebarSide.Left) {
                sidebarConfig.leftSlots
            } else {
                sidebarConfig.rightSlots
            }
            SidebarSlotPickerOverlay(
                side = target.side,
                initialSlotIndex = target.index,
                currentSlots = currentSlots,
                onMove = { from, to -> viewModel.moveSlot(target.side, from, to) },
                onSelectSlotAction = { slotIdx, action ->
                    if (target.side == SidebarSide.Left) {
                        viewModel.setLeftSlot(slotIdx, action)
                    } else {
                        viewModel.setRightSlot(slotIdx, action)
                    }
                },
                onDismiss = { editingSlotTarget = null },
            )
        }
    }

    if (disconnectConfirm) {
        var lockOnExit by remember { mutableStateOf(prefs.autoLockRemoteOnDisconnect) }
        RabbitDialog(
            title = stringResource(R.string.session_disconnect_title),
            message = stringResource(R.string.session_disconnect_msg, state.deviceName),
            onDismissRequest = { disconnectConfirm = false },
            dismissLabel = stringResource(R.string.common_cancel),
            confirmLabel = stringResource(R.string.session_disconnect_confirm),
            destructive = true,
            darkSessionStyle = true,
            onConfirm = {
                disconnectConfirm = false
                viewModel.disconnect(lockOnExit)
                onExitSession()
            },
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(RabbitRadius.Md))
                    .background(SessionPalette.surface)
                    .border(1.dp, SessionPalette.border, RoundedCornerShape(RabbitRadius.Md))
                    .clickable { lockOnExit = !lockOnExit }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(stringResource(R.string.session_disconnect_lock_screen), color = SessionPalette.text, modifier = Modifier.weight(1f), fontSize = 14.sp)
                Switch(
                    checked = lockOnExit,
                    onCheckedChange = { lockOnExit = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = SessionPalette.accent,
                    ),
                )
            }
        }
    }
    }
}

// The first finger belongs to a Compose button. AndroidView cannot start its
// own touch stream from ACTION_POINTER_DOWN, so forward only the desktop finger.
@Composable
internal fun HeldModifierTouchOverlay(layer: PrecisionTouchLayer, rightClick: Boolean, modes: MouseModeState) {
    Spacer(
        Modifier.fillMaxSize().pointerInput(layer, rightClick, modes) {
            awaitEachGesture {
                val down = awaitFirstDown()
                modes.desktopTouched()
                down.consume()
                var finished = false
                try {
                    layer.forwardTouch(down, MotionEvent.ACTION_DOWN, down.uptimeMillis)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed) break
                        change.consume()
                        if (!change.pressed) {
                            layer.forwardTouch(change, MotionEvent.ACTION_UP, down.uptimeMillis)
                            finished = true
                            break
                        }
                        if (change.position != change.previousPosition) {
                            layer.forwardTouch(change, MotionEvent.ACTION_MOVE, down.uptimeMillis)
                        }
                    }
                } finally {
                    if (!finished) layer.cancelGesture()
                }
            }
        },
    )
}

private fun PrecisionTouchLayer.forwardTouch(change: PointerInputChange, action: Int, downTime: Long) {
    val event = MotionEvent.obtain(
        downTime, change.uptimeMillis, action, change.position.x, change.position.y, 0,
    )
    try {
        dispatchTouchEvent(event)
    } finally {
        event.recycle()
    }
}

@Composable
private fun VideoAndCursorAndroidView(
    onStageCreated: (NativeVideoStageView) -> Unit,
    onTouchCreated: (PrecisionTouchLayer) -> Unit,
    onSurfaceReady: (android.view.Surface) -> Unit,
    onSurfaceLost: (android.view.Surface) -> Unit,
    onSyncedMove: (Int, Int) -> Unit,
) {
    val latestSurfaceReady by rememberUpdatedState(onSurfaceReady)
    val latestSurfaceLost by rememberUpdatedState(onSurfaceLost)
    val latestSyncedMove by rememberUpdatedState(onSyncedMove)
    AndroidView(
        factory = { ctx ->
            var stage: NativeVideoStageView? = null
            val container = NativeVideoStageView(
                context = ctx,
                onSurfaceReady = { surface -> latestSurfaceReady(surface) },
                onSurfaceLost = { surface -> latestSurfaceLost(surface) },
            )
            stage = container
            onStageCreated(container)
            val touch = PrecisionTouchLayer(
                context = ctx,
                stageProvider = { stage },
                trackpadOnly = false,
                onMove = { nx, ny -> latestSyncedMove(nx, ny) },
                onButton = { btn, pressed -> Core.sendMouseButton(btn, pressed) },
                onWheel = { delta, horiz -> Core.sendMouseWheel(delta, horiz) },
            )
            onTouchCreated(touch)
            container.addView(touch, android.widget.FrameLayout.LayoutParams(-1, -1))
            container
        },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun EdgeSnappedMicroPill(
    alpha: Float,
    keyboardActive: Boolean,
    touchMode: TouchInputMode,
    onTouch: () -> Unit,
    onToggleKeyboard: () -> Unit,
    onToggleTouchMode: () -> Unit,
    onOpenControlPanel: () -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding(),
    ) {
        val density = LocalDensity.current
        val maxW = with(density) { maxWidth.toPx() }
        val maxH = with(density) { maxHeight.toPx() }
        val pillW = with(density) { 134.dp.toPx() }
        val pillH = with(density) { 44.dp.toPx() }

        var dragging by remember { mutableStateOf(false) }
        var offX by remember { mutableFloatStateOf((maxW - pillW - 24f).coerceAtLeast(16f)) }
        var offY by remember { mutableFloatStateOf((maxH * 0.42f).coerceAtLeast(24f)) }
        val animatedX by animateFloatAsState(
            targetValue = offX,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "pillSnapX",
        )
        val displayX = if (dragging) offX else animatedX

        Surface(
            modifier = Modifier
                .graphicsLayer {
                    translationX = displayX
                    translationY = offY
                    this.alpha = alpha
                }
                .pointerInput(maxW, maxH) {
                    detectDragGestures(
                        onDragStart = {
                            dragging = true
                            onTouch()
                        },
                        onDragEnd = {
                            dragging = false
                            offX = if (offX + pillW * 0.5f < maxW * 0.5f) {
                                16f
                            } else {
                                (maxW - pillW - 16f).coerceAtLeast(16f)
                            }
                            offY = offY.coerceIn(16f, (maxH - pillH - 16f).coerceAtLeast(16f))
                        },
                        onDragCancel = { dragging = false },
                    ) { change, drag ->
                        change.consume()
                        offX = (offX + drag.x).coerceIn(0f, (maxW - pillW).coerceAtLeast(0f))
                        offY = (offY + drag.y).coerceIn(0f, (maxH - pillH).coerceAtLeast(0f))
                    }
                },
            shape = RoundedCornerShape(22.dp),
            color = SessionPalette.chromeElevated.copy(alpha = 0.90f),
            tonalElevation = 0.dp,
            shadowElevation = RabbitElevation.Floating,
            border = BorderStroke(1.dp, SessionPalette.borderSubtle),
        ) {
            Row(
                modifier = Modifier
                    .height(44.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onToggleKeyboard, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Keyboard,
                        contentDescription = stringResource(R.string.session_cd_keyboard),
                        tint = if (keyboardActive) SessionPalette.accentText else SessionPalette.text,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Box(modifier = Modifier.width(1.dp).height(18.dp).background(SessionPalette.borderSubtle))
                IconButton(onClick = onToggleTouchMode, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = if (touchMode == TouchInputMode.Trackpad) Icons.Rounded.Mouse else Icons.Rounded.TouchApp,
                        contentDescription = touchMode.label,
                        tint = SessionPalette.text,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Box(modifier = Modifier.width(1.dp).height(18.dp).background(SessionPalette.borderSubtle))
                IconButton(onClick = onOpenControlPanel, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = stringResource(R.string.session_cd_control_center),
                        tint = SessionPalette.accentText,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionOverlayConnectionModeBar(
    selected: ConnectionModePref,
    onSelect: (ConnectionModePref) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.cp_connection_mode),
            color = SessionPalette.muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(SessionPalette.surface)
                .border(1.dp, SessionPalette.border, RoundedCornerShape(10.dp))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            ConnectionModePref.entries.forEach { modeOption ->
                val isSelected = selected == modeOption
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) SessionPalette.accent else Color.Transparent)
                        .clickable {
                            if (!isSelected) onSelect(modeOption)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = modeOption.label,
                        color = if (isSelected) Color.White else SessionPalette.muted,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun WatchModeBadge(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(SessionPalette.chromeElevated.copy(alpha = 0.85f))
            .border(1.dp, SessionPalette.borderSubtle, RoundedCornerShape(16.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Visibility, contentDescription = null, tint = SessionPalette.muted, modifier = Modifier.size(14.dp))
        Spacer(modifier = Modifier.width(5.dp))
        Text(stringResource(R.string.tool_watch_mode), color = SessionPalette.text, fontSize = 11.sp)
    }
}

@Composable
private fun ModifierModeBadge(
    text: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(SessionPalette.chromeElevated.copy(alpha = 0.9f))
            .background(accentColor.copy(alpha = 0.25f))
            .border(1.dp, accentColor, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ZoomBadge(
    zoomScale: Float,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(SessionPalette.chromeElevated.copy(alpha = 0.85f))
            .border(1.dp, SessionPalette.accent.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
            .clickable(onClick = onReset)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.ZoomIn, contentDescription = null, tint = SessionPalette.accentText, modifier = Modifier.size(13.dp))
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = stringResource(R.string.session_zoom_reset_chip, String.format("%.1f", zoomScale)),
            color = SessionPalette.text,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun LiveMiniHudBadge(
    hudFlow: StateFlow<HudSnapshotModel>,
    mediaFlow: StateFlow<MediaDiagnosticsModel>,
    networkDiagnosticsFlow: StateFlow<NetworkDiagnosticsModel?>,
    displayConfig: DisplayConfigModel?,
    negotiated: NegotiatedStreamInfo?,
    preferHardware: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hud by hudFlow.collectAsStateWithLifecycle()
    val media by mediaFlow.collectAsStateWithLifecycle()
    val networkDiagnostics by networkDiagnosticsFlow.collectAsStateWithLifecycle()
    var showDetails by remember { mutableStateOf(false) }
    val codec = formatVideoCodecLabel(media.streamCodec.ifBlank { displayConfig?.codec }, media.codecName)
    val decoderActive = media.codecName.isNotBlank() || media.decodedFrames > 0L || media.renderedFrames > 0L
    val decoderHardware = if (decoderActive) media.hardware else preferHardware
    val decoder = stringResource(if (decoderHardware) R.string.cp_hw_decode else R.string.cp_sw_decode)
    val codecAndDecode = listOfNotNull(codec, decoder).joinToString(" ")
    val transport = hud.transport.ifBlank { negotiated?.transport.orEmpty() }
    val resolution = hud.effectiveResolutionLabel
    val rtt = hud.rttMs?.takeIf { it.isFinite() && it >= 0 }
    val latency = rtt?.let { "${it.roundToInt()}ms" } ?: "-"
    val signalColor = when {
        rtt == null -> SessionPalette.muted
        rtt >= 150 || hud.lossPct >= 5 -> SessionPalette.dangerText
        rtt >= 60 || hud.lossPct >= 1 -> SessionPalette.warning
        else -> SessionPalette.success
    }
    val shape = RoundedCornerShape(14.dp)
    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .clip(shape)
                .background(SessionPalette.chromeElevated.copy(alpha = 0.86f))
                .border(1.dp, SessionPalette.borderSubtle, shape)
                .clickable(
                    onClickLabel = stringResource(R.string.session_connection_details),
                    onClick = { showDetails = true },
                )
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HudLine("${hud.fps.roundToInt()} fps")
            HudLine(" · $latency", color = signalColor)
            if (!compact && transport.isNotBlank()) {
                HudLine(" · $transport", modifier = Modifier.weight(1f, fill = false))
            }
        }
        DropdownMenu(expanded = showDetails, onDismissRequest = { showDetails = false }) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(stringResource(R.string.session_connection_details), fontWeight = FontWeight.SemiBold)
                Text("${hud.fps.roundToInt()} fps · $latency · $transport")
                TextButton(onClick = {
                    showDetails = false
                    onClick()
                }) { Text(stringResource(R.string.cp_tab_display)) }
                if (resolution.isNotBlank()) Text(resolution)
                negotiated?.localIp?.let { Text(stringResource(R.string.session_local_ip, it)) }
                negotiated?.remoteIp?.let { Text(stringResource(R.string.session_peer_ip, it)) }
                networkDiagnostics?.let { diag ->
                    val selfNat = NetworkDiagnosticsFormatter.natSummary(diag.selfNatType, diag.selfNatPortDelta, diag.selfNatFiltering)
                    val peerNat = NetworkDiagnosticsFormatter.natSummary(diag.peerNatType, diag.peerNatPortDelta, diag.peerNatFiltering)
                    val direct = NetworkDiagnosticsFormatter.directSummary(diag)
                    Text(stringResource(R.string.session_self_nat, selfNat))
                    Text(stringResource(R.string.session_peer_nat, peerNat))
                    Text(stringResource(R.string.session_direct_diag, direct.text))
                    if (direct.detail.isNotBlank() && direct.detail != direct.text) {
                        Text(
                            direct.detail,
                            modifier = Modifier.widthIn(max = 320.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                displayConfig?.captureBackend?.let { Text(stringResource(R.string.session_capture_backend, it)) }
                displayConfig?.encoderHardware?.let { hardware ->
                    Text(stringResource(if (hardware) R.string.session_hw_encode else R.string.session_sw_encode))
                }
                Text(codecAndDecode)
            }
        }
    }
}

@Composable
private fun HudLine(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = SessionPalette.text,
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun CompactStripButton(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .height(38.dp)
            .clip(shape)
            .background(if (active) SessionPalette.accent else SessionPalette.surface)
            .border(
                width = 1.dp,
                color = if (active) SessionPalette.accent else SessionPalette.border,
                shape = shape,
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (active) Color.White else SessionPalette.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun PortraitBarButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    tintAccent: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(if (active) SessionPalette.surfaceActive.copy(alpha = 0.50f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = when {
                active || tintAccent -> SessionPalette.accentText
                else -> SessionPalette.text.copy(alpha = 0.90f)
            },
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label,
            color = if (active || tintAccent) SessionPalette.accentText else SessionPalette.muted,
            fontSize = 10.sp,
            fontWeight = if (active || tintAccent) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
