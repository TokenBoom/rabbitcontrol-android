package com.rabbitcontrol.android.core.session

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import android.view.Surface
import androidx.compose.runtime.Immutable
import com.rabbitcontrol.android.error.RcErrorCodes
import com.rabbitcontrol.android.error.RcUiError
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.data.AccountRepository
import com.rabbitcontrol.android.core.data.AppLockStore
import com.rabbitcontrol.android.core.data.ConnectionModePref
import com.rabbitcontrol.android.core.data.DeviceCredentialStore
import com.rabbitcontrol.android.core.data.InteractionPrefsStore
import com.rabbitcontrol.android.core.data.PortMapRuleStore
import com.rabbitcontrol.android.core.data.SavedPortMapRule
import com.rabbitcontrol.android.core.data.TargetHistoryStore
import com.rabbitcontrol.android.core.data.TerminalFontChoice
import com.rabbitcontrol.android.core.data.UnlockGate
import com.rabbitcontrol.android.core.data.WallpaperCache
import com.rabbitcontrol.android.core.error.RcUiErrorCodec
import com.rabbitcontrol.android.core.error.RcUiErrorException
import com.rabbitcontrol.android.core.session.window.WindowModeManager
import com.rabbitcontrol.android.core.session.window.WindowModeParser
import com.rabbitcontrol.android.core.i18n.AppStrings
import com.rabbitcontrol.android.core.i18n.NativeErrorLocalizer
import com.rabbitcontrol.android.core.nativebridge.CodecChoiceSnapshot
import com.rabbitcontrol.android.core.nativebridge.NativeLibraryLoader
import com.rabbitcontrol.android.core.nativebridge.codecChoiceCommand
import com.rabbitcontrol.android.core.nativebridge.formatVideoCodecLabel
import com.rabbitcontrol.android.core.nativebridge.readCodecChoiceSnapshot
import com.rabbitcontrol.android.core.nativebridge.DisplayConfigModel
import com.rabbitcontrol.android.core.nativebridge.FileTransferItem
import com.rabbitcontrol.android.core.nativebridge.HostMuteStateModel
import com.rabbitcontrol.android.core.nativebridge.HudSnapshotModel
import com.rabbitcontrol.android.core.nativebridge.MediaDiagnosticsModel
import com.rabbitcontrol.android.core.nativebridge.NativeRuntimeBootstrap
import com.rabbitcontrol.android.core.nativebridge.NegotiatedStreamInfo
import com.rabbitcontrol.android.core.nativebridge.PortMapRule
import com.rabbitcontrol.android.core.nativebridge.PrivacyStateModel
import com.rabbitcontrol.android.core.nativebridge.RemoteDisplayModel
import com.rabbitcontrol.android.core.nativebridge.RemoteFileEntry
import com.rabbitcontrol.android.core.nativebridge.RemoteHostVersionModel
import com.rabbitcontrol.android.core.nativebridge.RemoteUpdateCheckInfo
import com.rabbitcontrol.android.core.nativebridge.RemoteUpdateProgressModel
import com.rabbitcontrol.android.core.nativebridge.TerminalLockStateModel
import com.rabbitcontrol.android.core.nativebridge.TerminalSessionSummary
import com.rabbitcontrol.android.core.nativebridge.TerminalUnlockResultModel
import com.rabbitcontrol.android.core.nativebridge.ToolPermissionsModel
import com.rabbitcontrol.android.core.nativebridge.parseDisplayConfig
import com.rabbitcontrol.android.core.nativebridge.parseNegotiatedStreamInfo
import com.rabbitcontrol.android.core.nativebridge.parseRemoteHostVersion
import com.rabbitcontrol.android.core.nativebridge.parseRemoteUpdateProgress
import com.rabbitcontrol.android.core.nativebridge.parseTerminalLockState
import com.rabbitcontrol.android.core.nativebridge.parseTerminalUnlockResult
import com.rabbitcontrol.android.core.nativebridge.DEFAULT_AUTO_START_BITRATE_BPS
import com.rabbitcontrol.android.core.nativebridge.recommendedAutoBitrateBps
import com.rabbitcontrol.android.core.nativebridge.toFileEntries
import com.rabbitcontrol.android.core.nativebridge.toFileTransferItem
import com.rabbitcontrol.android.core.nativebridge.toPortMapRule
import com.rabbitcontrol.android.session.Core
import com.rabbitcontrol.android.ui.components.RabbitToast
import com.rabbitcontrol.android.ui.components.RcErrorHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

sealed interface SessionStatus {
    data object Idle : SessionStatus
    data class Connecting(val phase: String, val label: String) : SessionStatus
    data object Streaming : SessionStatus
    data class Switching(val reason: String) : SessionStatus
    data class Reconnecting(val attempt: Int, val maxAttempts: Int, val reason: String) : SessionStatus
    data class Error(val message: String, val uiError: RcUiError? = null) : SessionStatus
    data class Ended(
        val reason: String,
        val recoverable: Boolean = false,
        val uiError: RcUiError? = null,
        val takeoverAvailable: Boolean = false,
    ) : SessionStatus
}

internal fun SessionStatus.holdsRemoteSession(): Boolean =
    this is SessionStatus.Streaming ||
        this is SessionStatus.Switching ||
        this is SessionStatus.Reconnecting

internal fun SessionStatus.shouldDisconnectOnBack(): Boolean =
    this is SessionStatus.Connecting ||
        this is SessionStatus.Switching ||
        this is SessionStatus.Reconnecting ||
        this is SessionStatus.Error ||
        this is SessionStatus.Ended

@Immutable
data class ActiveSessionState(
    val targetId: String = "",
    val deviceName: String = "",
    val deviceOs: String = "",
    val status: SessionStatus = SessionStatus.Idle,
    val watchOnly: Boolean = false,
    val audioMuted: Boolean = false,
    val clipboardEnabled: Boolean = true,
    val stillRefinementEnabled: Boolean = true,
    val negotiated: NegotiatedStreamInfo? = null,
    val targetBitrateBps: Int? = null,
    val appliedAutoBitrateBps: Int? = null,
    val displayConfig: DisplayConfigModel? = null,
    val codecs: CodecSession = CodecSession(),
    val firstFrameSeen: Boolean = false,
    val toolPermissions: ToolPermissionsModel = ToolPermissionsModel(),
    val mediaPaused: Boolean = false,
    val toolsOnly: Boolean = false,
    val displays: List<RemoteDisplayModel> = emptyList(),
    val activeDisplayId: Int = 0,
    val privacy: PrivacyStateModel = PrivacyStateModel(),
    val hostMute: HostMuteStateModel = HostMuteStateModel(),
    val mouseMode: String = "smart",
    val terminalLockState: TerminalLockStateModel = TerminalLockStateModel(),
    val lastTerminalUnlockResult: TerminalUnlockResultModel? = null,
    val remoteHostVersion: RemoteHostVersionModel? = null,
    val remoteUpdateProgress: RemoteUpdateProgressModel? = null,
    val remoteUpdateCheckInfo: RemoteUpdateCheckInfo? = null,
)

internal fun ActiveSessionState.isDeviceActivelyConnected(deviceId: String): Boolean =
    targetId == deviceId &&
        status is SessionStatus.Streaming &&
        negotiated != null &&
        !(toolsOnly || mediaPaused)

internal fun ActiveSessionState.needsDesktopMedia(): Boolean =
    status is SessionStatus.Streaming && (toolsOnly || mediaPaused)

internal fun ActiveSessionState.isWaitingForFirstFrame(): Boolean =
    status is SessionStatus.Streaming && !toolsOnly && !mediaPaused && !firstFrameSeen

internal fun ActiveSessionState.withClearedSession(status: SessionStatus): ActiveSessionState =
    copy(
        status = status,
        negotiated = null,
        targetBitrateBps = null,
        appliedAutoBitrateBps = null,
        codecs = CodecSession(),
        displayConfig = if (status is SessionStatus.Ended) {
            displayConfig?.copy(
                maxFps = 0,
                adaptiveReason = null,
                requestedWidth = 0,
                requestedHeight = 0,
                requestedFps = 0,
            )
        } else {
            null
        },
        firstFrameSeen = false,
        toolPermissions = ToolPermissionsModel(),
        mediaPaused = false,
        toolsOnly = false,
        displays = emptyList(),
        activeDisplayId = 0,
        privacy = PrivacyStateModel(supported = false),
        hostMute = HostMuteStateModel(supported = false),
        mouseMode = "smart",
        terminalLockState = TerminalLockStateModel(),
        lastTerminalUnlockResult = null,
        remoteHostVersion = null,
        remoteUpdateProgress = null,
        remoteUpdateCheckInfo = null,
    )

internal fun formatSessionErrorDetail(uiError: RcUiError?): String? {
    if (uiError == null) return null
    val code = uiError.code.trim()
    val detail = uiError.detail?.trim().orEmpty()
    if (code.isEmpty() && uiError.status == null && detail.isEmpty()) return null
    return buildString {
        if (code.isNotEmpty()) append("code: $code")
        uiError.status?.let {
            if (isNotEmpty()) append('\n')
            append("status: $it")
        }
        if (detail.isNotEmpty()) {
            if (isNotEmpty()) append('\n')
            append("detail: $detail")
        }
    }
}

sealed interface FileToolEvent {
    data class RemoteDir(val path: String, val entries: List<RemoteFileEntry>, val error: String?) : FileToolEvent
    data class MkdirResult(val path: String, val ok: Boolean, val error: String?) : FileToolEvent
    data class DeleteResult(val path: String, val ok: Boolean, val error: String?) : FileToolEvent
    data class RenameResult(val path: String, val newPath: String?, val ok: Boolean, val error: String?) : FileToolEvent
    data class TransferUpdated(val item: FileTransferItem) : FileToolEvent
}

sealed interface TerminalToolEvent {
    data class SessionList(val sessions: List<TerminalSessionSummary>) : TerminalToolEvent
    data class FontList(val fonts: List<TerminalFontChoice>) : TerminalToolEvent
    data class FontReady(val fontId: String, val ok: Boolean) : TerminalToolEvent
    data class Opened(
        val termId: Int,
        val name: String,
        val title: String,
        val cwd: String,
        val attached: Boolean,
        val ok: Boolean,
        val error: String?,
        val createdAtUnixSec: Long,
    ) : TerminalToolEvent
    data class Attached(
        val termId: Int,
        val ok: Boolean,
        val error: String?,
        val session: TerminalSessionSummary? = null,
    ) : TerminalToolEvent
    data class Output(val termId: Int, val bytes: ByteArray) : TerminalToolEvent {
        override fun equals(other: Any?): Boolean =
            this === other || (other is Output && termId == other.termId && bytes.contentEquals(other.bytes))
        override fun hashCode(): Int = 31 * termId + bytes.contentHashCode()
    }
    data class Exited(val termId: Int, val exitCode: Int) : TerminalToolEvent
    data class Renamed(val termId: Int, val name: String, val ok: Boolean, val error: String?) : TerminalToolEvent
    data class Error(val termId: Int?, val message: String) : TerminalToolEvent
}

class SessionManager(
    private val context: Context,
    private val historyStore: TargetHistoryStore,
    private val wallpaperCache: WallpaperCache,
    private val prefsStore: InteractionPrefsStore,
    private val clipboardBridge: ClipboardSyncBridge,
    private val appLockStore: AppLockStore,
    private val portMapRuleStore: PortMapRuleStore,
    private val credentialStore: DeviceCredentialStore,
    private val accountRepository: AccountRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleLock = Any()
    private val surfaceLock = Any()
    private var attachedSurface: Surface? = null
    // A native close must finish before a later open can install its handle.
    private val nativeSessionMutex = Mutex()
    private var lifecycleId = 0L
    private var firstFrameRenderedBaseline = 0L
    private var terminalListSessionId: Long? = null
    private var closingSession: Job? = null
    private var pollJob: Job? = null
    private var backgroundLockJob: Job? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    private var lastRequestTarget: String = ""
    private var lastRequestName: String = ""
    private var lastRequestOs: String = ""
    private var lastPassword: String? = null
    private var lastForceRelay: Boolean = false
    private var lastToolsOnly: Boolean = false
    @Volatile
    private var portMapRestoredForSession: Boolean = false
    @Volatile
    private var autoBitrateEnabled: Boolean = true
    @Volatile
    private var lastAutoBitrateSentBps: Int = 0
    @Volatile
    private var lastAdaptiveNoticeKey: String? = null

    private val _state = MutableStateFlow(ActiveSessionState())
    val state: StateFlow<ActiveSessionState> = _state.asStateFlow()

    init {
        scope.launch {
            _state.map { it.watchOnly }.distinctUntilChanged().collect { clipboardBridge.watchOnly = it }
        }
    }

    private val _hud = MutableStateFlow(HudSnapshotModel())
    val hud: StateFlow<HudSnapshotModel> = _hud.asStateFlow()

    @Volatile
    var lastMediaDiagnostics: MediaDiagnosticsModel? = null
        private set

    private val _media = MutableStateFlow(MediaDiagnosticsModel())
    val media: StateFlow<MediaDiagnosticsModel> = _media.asStateFlow()

    private val loggedWindowEventKinds = HashSet<String>()

    val windowMode = WindowModeManager(scope)

    @Volatile
    private var restartWindowMode = false

    private val cursorShapeDecoder = RemoteCursorShapeDecoder()
    private var reprobeJob: Job? = null
    @Volatile
    private var pendingDisconnect: SessionDisconnectInfo? = null

    private val _remoteCursorShape = MutableStateFlow<RemoteCursorShape?>(null)
    val remoteCursorShape: StateFlow<RemoteCursorShape?> = _remoteCursorShape.asStateFlow()

    private val _hostScreenState = MutableStateFlow<HostScreenStateModel?>(null)
    val hostScreenState: StateFlow<HostScreenStateModel?> = _hostScreenState.asStateFlow()

    // What the host reported on an earlier connection says nothing about its lock screen now.
    @Volatile
    private var hostScreenReported = false
    @Volatile
    private var terminalLockReported = false

    private val desktopUnlock = DesktopUnlockController(
        credentials = credentialStore,
        scope = scope,
        send = { command ->
            runCatching { Core.sendSessionCommand(command.toString()) }.onFailure { err ->
                error(RcUiErrorCodec.fromThrowable(err).message.ifBlank { err.message.orEmpty() })
            }
        },
        inputs = ::desktopUnlockInputs,
        gate = { UnlockGate.of(context, appLockStore.state.value) },
        bridged = { NativeLibraryLoader.state.value.autoUnlockV1 },
        // Cores without the bridge do not export this, and are never asked.
        peerVerifiesPasswords = { runCatching { Core.peerSupportsPasswordVerify() }.getOrDefault(false) },
        notify = ::showUnlockNotice,
    )
    val desktopUnlockState: StateFlow<DesktopUnlockUiState> = desktopUnlock.state

    init {
        scope.launch {
            merge(
                _state.map { listOf(it.status is SessionStatus.Streaming, it.targetId, it.watchOnly, it.toolsOnly) }
                    .distinctUntilChanged(),
                _hostScreenState,
                windowMode.state.map { it.active }.distinctUntilChanged(),
                appLockStore.state.map { it.enabled to it.locked }.distinctUntilChanged(),
                credentialStore.saved,
                credentialStore.autoUnlock,
                accountRepository.profile.map { it != null }.distinctUntilChanged(),
            ).collect { desktopUnlock.evaluate() }
        }
    }

    private val _networkDiagnostics = MutableStateFlow<NetworkDiagnosticsModel?>(null)
    val networkDiagnostics: StateFlow<NetworkDiagnosticsModel?> = _networkDiagnostics.asStateFlow()

    @Volatile
    private var mediaDiagnosticsVisible: Boolean = false

    private val _fileEvents = MutableSharedFlow<FileToolEvent>(extraBufferCapacity = 128)
    val fileEvents: SharedFlow<FileToolEvent> = _fileEvents.asSharedFlow()

    private val _terminalEvents = MutableSharedFlow<TerminalToolEvent>(extraBufferCapacity = 256)
    val terminalEvents: SharedFlow<TerminalToolEvent> = _terminalEvents.asSharedFlow()

    private val _portMapRules = MutableStateFlow<List<PortMapRule>>(emptyList())
    val portMapRules: StateFlow<List<PortMapRule>> = _portMapRules.asStateFlow()

    fun setMediaDiagnosticsVisible(visible: Boolean) {
        mediaDiagnosticsVisible = visible
    }

    fun isConnectedTo(targetId: String): Boolean {
        val cur = _state.value
        return cur.targetId == targetId && (cur.status is SessionStatus.Streaming || cur.status is SessionStatus.Connecting)
    }

    suspend fun connect(
        targetId: String,
        deviceName: String,
        deviceOs: String,
        watchOnly: Boolean,
        password: String? = null,
        forceRelay: Boolean = false,
        toolsOnly: Boolean = false,
        terminalListOnly: Boolean = false,
        takeover: Boolean = false,
    ): Result<Unit> {
        if (appLockStore.state.value.locked) {
            return Result.failure(
                IllegalStateException(
                    AppStrings.get(R.string.app_lock_blocked_connect, "应用已锁定，请先解锁后再发起连接"),
                ),
            )
        }
        val (requestId, previousClose) = synchronized(lifecycleLock) {
            val requestId = ++lifecycleId
            _state.value = _state.value.copy(codecs = CodecSession())
            terminalListSessionId = requestId.takeIf { toolsOnly && terminalListOnly }
            requestId to closingSession
        }
        return withContext(Dispatchers.IO) {
            previousClose?.join()
            nativeSessionMutex.withLock {
                openSession(
                    requestId, targetId, deviceName, deviceOs, watchOnly,
                    password, forceRelay, toolsOnly, takeover,
                )
            }
        }
    }

    private fun cancelledSession(): Result<Unit> = Result.failure(
        IllegalStateException(AppStrings.get(R.string.session_err_cancelled, "连接已取消")),
    )

    private suspend fun openSession(
        requestId: Long,
        targetId: String,
        deviceName: String,
        deviceOs: String,
        watchOnly: Boolean,
        password: String?,
        forceRelay: Boolean,
        toolsOnly: Boolean,
        takeover: Boolean,
    ): Result<Unit> {
        val prefs = prefsStore.state.value
        val effectiveMode = if (forceRelay) ConnectionModePref.TcpRelay else prefs.connectionMode
        val effectiveForceRelay = forceRelay || effectiveMode == ConnectionModePref.TcpRelay
        NativeRuntimeBootstrap.ensureReady(context)
        val previousPoll = synchronized(lifecycleLock) {
            if (requestId != lifecycleId) return cancelledSession()
            val previous = pollJob
            cancelSessionJobs()
            lastRequestTarget = targetId
            lastRequestName = deviceName
            lastRequestOs = deviceOs
            lastPassword = password
            lastForceRelay = effectiveForceRelay
            lastToolsOnly = toolsOnly
            portMapRestoredForSession = false
            autoBitrateEnabled = true
            lastAutoBitrateSentBps = 0
            lastAdaptiveNoticeKey = null
            firstFrameRenderedBaseline = 0L

            Core.setPreferHardwareDecode(prefs.preferHardwareDecode)
            acquireMulticastLock()
            _hud.value = HudSnapshotModel()
            lastMediaDiagnostics = null
            _media.value = MediaDiagnosticsModel()
            _networkDiagnostics.value = null
            _hostScreenState.value = null
            hostScreenReported = false
            terminalLockReported = false
            // Reopening a live session (connection mode change, remote desktop switch) is still the
            // same session to the user, so a lock they asked for has to hold.
            val last = _state.value
            val resumed = last.targetId == targetId && (
                last.status is SessionStatus.Streaming || last.status is SessionStatus.Switching ||
                    last.status is SessionStatus.Reconnecting
                )
            if (resumed) desktopUnlock.onReconnected() else desktopUnlock.onSessionOpened()
            resetRemoteCursorShape()
            pendingDisconnect = null
            restartWindowMode = windowMode.state.value.active
            windowMode.reset()
            loggedWindowEventKinds.clear()
            val isDesktopHost = !deviceOs.equals("android", ignoreCase = true)
            val initialStillRefinement = resolveStillRefinementEnabled(
                userOverride = prefs.stillRefinementUserOverride,
                prefEnabled = prefs.stillRefinementEnabled,
                bitrateBps = DEFAULT_AUTO_START_BITRATE_BPS,
            )
            _state.value = ActiveSessionState(
                targetId = targetId,
                deviceName = deviceName,
                deviceOs = deviceOs,
                status = SessionStatus.Connecting(
                    "endpoint",
                    AppStrings.get(R.string.session_stage_init, "正在建立加密通道…"),
                ),
                watchOnly = watchOnly,
                audioMuted = !prefs.audioEnabledDefault,
                clipboardEnabled = prefs.clipboardEnabledDefault,
                stillRefinementEnabled = initialStillRefinement,
                mediaPaused = toolsOnly,
                toolsOnly = toolsOnly,
                privacy = PrivacyStateModel(supported = isDesktopHost),
                hostMute = HostMuteStateModel(supported = isDesktopHost),
                mouseMode = "smart",
                terminalLockState = TerminalLockStateModel(),
            )
            previous
        }
        NsdLanDiscovery.setSessionActive(true)

        val req = JSONObject()
            .put("target", targetId)
            .put("watchOnly", watchOnly)
            .put("forceRelay", effectiveForceRelay)
            .put("connectionMode", effectiveMode.wireValue)
            .put("encryptConnection", true)
            .put("toolsOnly", toolsOnly)
            .put("audioEnabled", prefs.audioEnabledDefault)
            .put("clipboardEnabled", prefs.clipboardEnabledDefault)
        if (prefs.stillRefinementUserOverride) {
            req.put("stillRefinementEnabled", prefs.stillRefinementEnabled)
        }
        if (takeover) req.put("takeover", true)
        if (!password.isNullOrEmpty()) req.put("password", password)

        val caller = currentCoroutineContext()
        val result = try {
            previousPoll?.join()
            synchronized(lifecycleLock) {
                if (requestId != lifecycleId) return cancelledSession()
            }
            runCatching {
                val resp = JSONObject(Core.openSession(req.toString()))
                Log.i("RC_DIAG", "openSession resp=$resp")
                if (resp.optBoolean("cancelled", false)) {
                    throw IllegalStateException(AppStrings.get(R.string.session_err_cancelled, "连接已取消"))
                }
            }
        } finally {
            if (!caller.isActive) {
                synchronized(lifecycleLock) {
                    if (requestId == lifecycleId) disconnect()
                }
            }
        }
        caller.ensureActive()
        synchronized(lifecycleLock) {
            if (requestId != lifecycleId) return cancelledSession()
            finishOpeningSession(result, requestId, deviceName, watchOnly, prefs.clipboardEnabledDefault)
        }
        return result
    }

    private fun finishOpeningSession(
        result: Result<Unit>,
        requestId: Long,
        deviceName: String,
        watchOnly: Boolean,
        clipboardEnabled: Boolean,
    ) {
        result.onSuccess {
            historyStore.recordRecent(lastRequestTarget)
            historyStore.markConnectedNow(lastRequestTarget)
            if (clipboardEnabled) clipboardBridge.start()
            if (restartWindowMode) {
                restartWindowMode = false
                windowMode.start()
            }
            SessionForegroundService.startOrUpdate(
                context,
                title = AppStrings.get(
                    R.string.session_notif_connecting_title,
                    "正在连接 $deviceName",
                    deviceName,
                ),
                subtitle = if (watchOnly) {
                    AppStrings.get(R.string.session_mode_watch, "观看模式")
                } else {
                    AppStrings.get(R.string.session_mode_control, "远程桌面控制")
                },
            )
            startPolling(requestId)
        }.onFailure { err ->
            NsdLanDiscovery.setSessionActive(false)
            scheduleNativeDisconnect(lockRemote = false)
            releaseMulticastLock()
            val uiErr = RcUiErrorCodec.fromThrowable(
                err,
                fallbackCode = RcErrorCodes.SESSION_DISCONNECTED,
                fallbackMessage = AppStrings.get(R.string.session_err_connect_failed, "连接建立失败"),
            )
            Log.w(
                "RC_DIAG",
                "openSession failed: code=${uiErr.code} msg=${err.message} detail=${uiErr.detail}",
                err,
            )
            _state.value = _state.value.copy(
                status = SessionStatus.Error(uiErr.message.ifBlank { uiErr.title }, uiErr),
            )
            SessionForegroundService.stop(context)
        }
    }

    fun attachSurface(surface: Surface) {
        NativeRuntimeBootstrap.ensureReady(context)
        synchronized(surfaceLock) {
            if (attachedSurface === surface && surface.isValid) return
            attachedSurface = surface
            Core.attachSurface(surface)
        }
    }

    fun detachSurface(surface: Surface? = null) {
        if (!NativeRuntimeBootstrap.isReady) return
        synchronized(surfaceLock) {
            if (surface != null && attachedSurface !== surface) return
            if (attachedSurface == null) return
            attachedSurface = null
            Core.detachSurface()
        }
    }

    fun reconnectCurrent() {
        val (target, name, os, pw, forceRelay, watchOnly, toolsOnly) = synchronized(lifecycleLock) {
            val cur = _state.value
            val t = lastRequestTarget.ifBlank { cur.targetId }
            ReconnectParams(
                targetId = t,
                deviceName = lastRequestName.ifBlank { cur.deviceName },
                deviceOs = lastRequestOs.ifBlank { cur.deviceOs },
                password = lastPassword,
                forceRelay = lastForceRelay,
                watchOnly = cur.watchOnly,
                toolsOnly = cur.toolsOnly,
            )
        }
        if (target.isBlank()) return
        scope.launch {
            connect(
                targetId = target,
                deviceName = name,
                deviceOs = os,
                watchOnly = watchOnly,
                password = pw,
                forceRelay = forceRelay,
                toolsOnly = toolsOnly,
            )
        }
    }

    private data class ReconnectParams(
        val targetId: String,
        val deviceName: String,
        val deviceOs: String,
        val password: String?,
        val forceRelay: Boolean,
        val watchOnly: Boolean,
        val toolsOnly: Boolean,
    )

    fun onAppBackgrounded(screenLocked: Boolean) {
        val cur = _state.value
        if (cur.status !is SessionStatus.Streaming && cur.status !is SessionStatus.Connecting) return
        val timeoutSec = prefsStore.state.value.lockScreenTimeoutSec
        if (screenLocked && timeoutSec > 0) {
            backgroundLockJob?.cancel()
            backgroundLockJob = scope.launch {
                delay(timeoutSec * 1000L)
                disconnect(lockRemote = false)
            }
        }
    }

    fun onAppForegrounded() {
        backgroundLockJob?.cancel()
        backgroundLockJob = null
    }

    fun setWatchOnly(enabled: Boolean) {
        Core.sendSessionCommand(JSONObject().put("type", "set_watch_only").put("enabled", enabled).toString())
        _state.value = _state.value.copy(watchOnly = enabled)
    }

    fun setAudioMuted(muted: Boolean) {
        Core.sendSessionCommand(JSONObject().put("type", "set_audio_muted").put("muted", muted).toString())
        _state.value = _state.value.copy(audioMuted = muted)
    }

    fun setClipboardEnabled(enabled: Boolean) {
        Core.sendSessionCommand(JSONObject().put("type", "set_clipboard_enabled").put("enabled", enabled).toString())
        clipboardBridge.setEnabled(enabled)
        _state.value = _state.value.copy(clipboardEnabled = enabled)
    }

    private fun resetRemoteCursorShape() {
        cursorShapeDecoder.clear()
        _remoteCursorShape.value = null
    }

    private fun syncAutoStillRefinementForBitrate(bps: Int) {
        val prefs = prefsStore.state.value
        if (prefs.stillRefinementUserOverride) return
        val nextStill = resolveStillRefinementEnabled(false, prefs.stillRefinementEnabled, bps)
        if (_state.value.stillRefinementEnabled == nextStill) return
        val sent = runCatching {
            Core.sendSessionCommand(buildStillRefinementCommandJson(nextStill))
        }.onFailure { err ->
            Log.w("RC_DIAG", "autoStillRefinement failed enabled=$nextStill: ${err.message}")
        }
        if (sent.isSuccess && !prefsStore.state.value.stillRefinementUserOverride) {
            _state.update { it.copy(stillRefinementEnabled = nextStill) }
        }
    }

    private fun maybeSyncAutoBitrate(width: Int, height: Int, fps: Int) {
        val cur = _state.value
        if (!autoBitrateEnabled || cur.watchOnly || cur.toolsOnly || width <= 0 || height <= 0) {
            return
        }
        val bps = recommendedAutoBitrateBps(width, height, if (fps > 0) fps else 60)
        if (bps == lastAutoBitrateSentBps) {
            syncAutoStillRefinementForBitrate(bps)
            return
        }
        lastAutoBitrateSentBps = bps
        val sent = runCatching {
            Core.sendSessionCommand(JSONObject().put("type", "set_bitrate").put("bps", bps).toString())
        }.onSuccess {
            Log.i("RC_DIAG", "autoBitrateSynced ${width}x${height}@${fps} -> bps=$bps")
        }.onFailure { err ->
            Log.w("RC_DIAG", "autoBitrateSynced failed bps=$bps: ${err.message}")
            if (lastAutoBitrateSentBps == bps) {
                lastAutoBitrateSentBps = 0
            }
        }
        if (sent.isSuccess) {
            _state.update { it.copy(appliedAutoBitrateBps = bps) }
            syncAutoStillRefinementForBitrate(bps)
        }
    }

    fun setBitrate(bps: Int) {
        synchronized(lifecycleLock) {
            val cur = _state.value
            if (bps <= 0) {
                autoBitrateEnabled = true
                lastAutoBitrateSentBps = 0
                _state.update { it.copy(targetBitrateBps = null, appliedAutoBitrateBps = null) }
                val w = cur.displayConfig?.width ?: cur.negotiated?.width ?: 0
                val h = cur.displayConfig?.height ?: cur.negotiated?.height ?: 0
                val f = cur.displayConfig?.fps ?: cur.negotiated?.fps ?: 60
                if (w > 0 && h > 0) {
                    maybeSyncAutoBitrate(w, h, f)
                } else {
                    val fallbackBps = DEFAULT_AUTO_START_BITRATE_BPS
                    runCatching {
                        Core.sendSessionCommand(
                            JSONObject().put("type", "set_bitrate").put("bps", fallbackBps).toString(),
                        )
                    }.onSuccess {
                        lastAutoBitrateSentBps = fallbackBps
                        _state.update { it.copy(appliedAutoBitrateBps = fallbackBps) }
                        syncAutoStillRefinementForBitrate(fallbackBps)
                    }
                }
                return
            }
            autoBitrateEnabled = false
            lastAutoBitrateSentBps = 0
            val sent = runCatching {
                Core.sendSessionCommand(JSONObject().put("type", "set_bitrate").put("bps", bps).toString())
            }.onSuccess {
                Log.i("RC_DIAG", "setBitrate bps=$bps")
            }.onFailure { err ->
                Log.w("RC_DIAG", "setBitrate failed bps=$bps: ${err.message}")
            }
            _state.update {
                it.copy(
                    targetBitrateBps = bps,
                    appliedAutoBitrateBps = null,
                    negotiated = it.negotiated?.copy(bitrateBps = bps),
                )
            }
            if (sent.isSuccess) syncAutoStillRefinementForBitrate(bps)
        }
    }

    fun setStreamParams(width: Int, height: Int, fps: Int) {
        val cur = _state.value
        val maxFps = cur.displayConfig?.maxFps ?: 0
        val effectiveFps = when {
            width <= 0 && height <= 0 && fps > 0 && maxFps > 0 && fps > maxFps -> {
                Log.w("RC_DIAG", "setStreamParams blocked: fps=$fps > maxFps=$maxFps")
                return
            }
            fps > 0 && maxFps > 0 && fps > maxFps -> maxFps
            else -> fps
        }
        Log.i("RC_DIAG", "setStreamParams ${width}x${height}@${effectiveFps}")
        Core.sendSessionCommand(
            JSONObject()
                .put("type", "set_stream_params")
                .put("width", width)
                .put("height", height)
                .put("fps", effectiveFps)
                .toString(),
        )
        lastAdaptiveNoticeKey = null
        val updatedDc = cur.displayConfig?.let { dc ->
            dc.copy(
                width = if (width > 0) width else dc.width,
                height = if (height > 0) height else dc.height,
                displayWidth = if (width > 0 && dc.displayWidth > 0) width else dc.displayWidth,
                displayHeight = if (height > 0 && dc.displayHeight > 0) height else dc.displayHeight,
                fps = if (effectiveFps > 0) effectiveFps else dc.fps,
                adaptiveReason = null,
                requestedWidth = 0,
                requestedHeight = 0,
                requestedFps = 0,
            )
        }
        _state.value = cur.copy(displayConfig = updatedDc)
    }

    fun lockRemoteScreen() {
        desktopUnlock.onUserLockedRemoteScreen()
        Core.sendSessionCommand(JSONObject().put("type", "lock_remote_screen").toString())
    }

    fun requestIdr() {
        Core.sendSessionCommand(JSONObject().put("type", "request_idr").toString())
    }

    fun setCodec(codec: String) {
        val id = codec.trim().lowercase()
        synchronized(lifecycleLock) {
            val cur = _state.value
            if (cur.status !is SessionStatus.Streaming || pendingDisconnect != null) return
            val codecs = cur.codecs
            val command = codecChoiceCommand(id, codecs.supported) ?: return
            if (codecs.active?.let { it.options[id]?.selectable != true } == true) return
            if (codecs.requested == id) return
            Core.sendSessionCommand(command.toString())
            _state.value = cur.copy(codecs = codecs.request(id))
        }
    }

    fun triggerCodecReprobe() {
        synchronized(lifecycleLock) {
            val cur = _state.value
            if (cur.status !is SessionStatus.Streaming || pendingDisconnect != null) return
            val probing = cur.codecs.beginReprobe() ?: return
            Core.sendSessionCommand(JSONObject().put("type", "trigger_codec_reprobe").toString())
            _state.value = cur.copy(codecs = probing)
            // A fast probe can finish before the native publisher samples "probing".
            // Identical snapshots are deduplicated, so recover the button even with no event.
            reprobeJob?.cancel()
            val sessionId = lifecycleId
            reprobeJob = scope.launch {
                delay(1000)
                synchronized(lifecycleLock) {
                    val latest = _state.value
                    if (sessionId != lifecycleId || !latest.codecs.probeRequested) return@launch
                    val snapshot = readCodecChoiceSnapshot(Core::codecChoiceSnapshotJson)
                    _state.value = latest.copy(codecs = latest.codecs.copy(probeRequested = false))
                    if (snapshot != null) applyCodecChoice(snapshot)
                }
            }
        }
    }

    private fun applyCodecChoice(snapshot: CodecChoiceSnapshot) {
        val cur = _state.value
        if (cur.status !is SessionStatus.Streaming || pendingDisconnect != null || !cur.codecs.supported) return
        val next = cur.codecs.receive(snapshot)
        _state.value = cur.copy(codecs = next)
        when (next.resultSince(cur.codecs)) {
            "confirmed" -> {
                val label = formatVideoCodecLabel(snapshot.clientRenderedCodec) ?: return
                RabbitToast.success(AppStrings.get(R.string.codec_confirmed, "已出画 · $label", label))
            }
            "fallback" -> {
                val reason = AppStrings.get(codecReason(snapshot.lastReason), "原因未知")
                RabbitToast.warning(AppStrings.get(R.string.codec_fallback, "编码已回退 · $reason", reason))
            }
        }
    }

    fun setPreferHardwareDecode(preferHardware: Boolean) {
        prefsStore.update { it.copy(preferHardwareDecode = preferHardware) }
        Core.setPreferHardwareDecode(preferHardware)
        val status = _state.value.status
        if (status is SessionStatus.Streaming || status is SessionStatus.Connecting) {
            Log.i("RC_DIAG", "setDecodeMode preferHardware=$preferHardware")
            Core.sendSessionCommand(
                JSONObject()
                    .put("type", "set_decode_mode")
                    .put("preferHardware", preferHardware)
                    .toString(),
            )
        }
    }

    fun setConnectionMode(mode: ConnectionModePref) {
        prefsStore.update { it.copy(connectionMode = mode) }
        val cur = _state.value
        val active = cur.status is SessionStatus.Streaming ||
            cur.status is SessionStatus.Connecting ||
            cur.status is SessionStatus.Reconnecting ||
            cur.status is SessionStatus.Switching ||
            cur.status is SessionStatus.Error ||
            cur.status is SessionStatus.Ended
        if (active && lastRequestTarget.isNotBlank()) {
            Log.i("RC_DIAG", "setConnectionMode=${mode.wireValue}; reconnecting immediately")
            scope.launch {
                connect(
                    targetId = lastRequestTarget,
                    deviceName = lastRequestName,
                    deviceOs = lastRequestOs,
                    watchOnly = cur.watchOnly,
                    password = lastPassword,
                    forceRelay = mode == ConnectionModePref.TcpRelay,
                    toolsOnly = cur.toolsOnly,
                )
            }
        }
    }

    fun upgradeToDesktop() {
        synchronized(lifecycleLock) {
            val active = _state.value
            if (!active.needsDesktopMedia() || appLockStore.state.value.locked) return
            val prefs = prefsStore.state.value
            val effectiveBps = resolveEffectiveDesktopBitrateBps(active, autoBitrateEnabled)
            val stillEnabled = resolveStillRefinementEnabled(
                prefs.stillRefinementUserOverride,
                prefs.stillRefinementEnabled,
                effectiveBps,
            )
            if (stillEnabled != active.stillRefinementEnabled) {
                runCatching {
                    Core.sendSessionCommand(buildStillRefinementCommandJson(stillEnabled))
                }.onFailure { err ->
                    Log.w("RC_DIAG", "upgradeToDesktop stillRefine failed enabled=$stillEnabled: ${err.message}")
                }
            }
            Core.sendSessionCommand(JSONObject().put("type", "upgrade_to_desktop").toString())
            terminalListSessionId = null
            lastToolsOnly = false
            firstFrameRenderedBaseline = _media.value.renderedFrames
            _state.update {
                it.copy(
                    toolsOnly = false,
                    mediaPaused = false,
                    firstFrameSeen = false,
                    stillRefinementEnabled = stillEnabled,
                )
            }
            val w = active.displayConfig?.width ?: active.negotiated?.width ?: 0
            val h = active.displayConfig?.height ?: active.negotiated?.height ?: 0
            val f = active.displayConfig?.fps ?: active.negotiated?.fps ?: 60
            if (w > 0 && h > 0) maybeSyncAutoBitrate(w, h, f)
        }
    }

    /**
     * Unlocks the owner's locked desktop with the system login password (core v0.2.63+). With
     * [remember] the password is saved for this device once the host has accepted it.
     */
    fun unlockDesktop(password: String, username: String? = null, remember: Boolean = false): Boolean =
        desktopUnlock.unlock(password, username, remember)

    fun unlockDesktopWithSavedPassword() = desktopUnlock.unlockWithSaved()

    fun cancelAutoUnlock() = desktopUnlock.cancelAuto()

    fun confirmAutoUnlock(token: Long, granted: Boolean) = desktopUnlock.onUserAuth(token, granted)

    /** Null when no running session can check the password with [deviceId]'s host. */
    suspend fun verifyDevicePassword(deviceId: String, password: String): PasswordCheck? =
        desktopUnlock.verifyOnline(deviceId, password)

    private fun desktopUnlockInputs(): DesktopUnlockInputs? {
        val cur = _state.value
        if (cur.status !is SessionStatus.Streaming || pendingDisconnect != null) return null
        return DesktopUnlockInputs(
            targetId = cur.targetId,
            watchOnly = cur.watchOnly,
            surface = when {
                !cur.toolsOnly -> AutoUnlockSurface.Desktop
                windowMode.state.value.active -> AutoUnlockSurface.WindowMode
                else -> AutoUnlockSurface.ToolsOnly
            },
            screen = _hostScreenState.value.takeIf { hostScreenReported },
            terminalLock = cur.terminalLockState.takeIf { terminalLockReported },
            privacy = cur.privacy,
            clientLocked = appLockStore.state.value.locked,
            authenticated = accountRepository.profile.value != null,
        )
    }

    private fun showUnlockNotice(notice: DesktopUnlockNotice) {
        when (notice) {
            DesktopUnlockNotice.AutoUnlocked ->
                RabbitToast.success(AppStrings.get(R.string.unlock_auto_done, "已使用保存的密码解锁"))
            DesktopUnlockNotice.Remembered ->
                RabbitToast.success(AppStrings.get(R.string.unlock_remembered, "密码已保存，下次连接时自动解锁"))
            DesktopUnlockNotice.SavedPasswordInvalid ->
                RabbitToast.warning(AppStrings.get(R.string.unlock_saved_invalid, "保存的密码已失效并已清除，请手动输入"))
            is DesktopUnlockNotice.Failed -> RabbitToast.error(
                when {
                    notice.retryAfterSecs > 0 -> AppStrings.get(
                        R.string.term_unlock_cooldown,
                        "尝试次数过多，请 ${notice.retryAfterSecs} 秒后重试",
                        notice.retryAfterSecs,
                    )
                    notice.invalidPassword -> AppStrings.get(R.string.unlock_failed_password, "系统密码错误")
                    else -> notice.error?.let(NativeErrorLocalizer::localize)
                        ?: AppStrings.get(R.string.unlock_failed, "解锁失败")
                },
            )
        }
    }

    fun unlockTerminal(password: String, username: String? = null) {
        scope.launch {
            runCatching {
                val cmd = JSONObject()
                    .put("type", "terminal_unlock")
                    .put("password", password)
                val cleanUser = username?.trim().orEmpty()
                if (cleanUser.isNotEmpty()) cmd.put("username", cleanUser)
                Core.sendSessionCommand(cmd.toString())
            }.onFailure { err ->
                val uiErr = RcUiErrorCodec.fromThrowable(err, fallbackCode = RcErrorCodes.TOOL_TERMINAL_FAILED)
                _state.value = _state.value.copy(
                    lastTerminalUnlockResult = TerminalUnlockResultModel(
                        ok = false,
                        error = uiErr.message.ifBlank { err.message },
                    ),
                )
            }
        }
    }

    fun setMouseMode(mode: String) {
        val norm = when (mode.trim().lowercase()) {
            "remote" -> "remote"
            "local" -> "local"
            else -> "smart"
        }
        Core.sendSessionCommand(JSONObject().put("type", "set_mouse_mode").put("mode", norm).toString())
        _state.value = _state.value.copy(mouseMode = norm)
    }

    fun setPrivacyMode(
        mode: String,
        preset: String = if (mode == "privacy") "preset-1" else "",
        customImageBase64: String? = null,
    ) {
        val cmd = JSONObject()
            .put("type", "set_privacy_mode")
            .put("mode", mode)
            .put("preset", preset)
        if (!customImageBase64.isNullOrBlank()) {
            cmd.put("customImageBase64", customImageBase64)
        }
        Core.sendSessionCommand(cmd.toString())
        val cur = _state.value
        if (cur.privacy.supported) {
            _state.value = cur.copy(privacy = cur.privacy.copy(mode = mode, preset = preset))
        }
    }

    fun checkRemoteHostUpdate() {
        val hostVer = _state.value.remoteHostVersion ?: return
        if (!hostVer.isOwnerSession || !hostVer.updateCapable) return
        if (_state.value.remoteUpdateCheckInfo?.checking == true) return
        _state.value = _state.value.copy(
            remoteUpdateCheckInfo = RemoteUpdateCheckInfo(checking = true),
        )
        scope.launch {
            runCatching {
                val apiUrl = "https://api.github.com/repos/TokenBoom/rabbitcontrol-macos/releases/latest"
                val conn = (java.net.URL(apiUrl).openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 12_000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "RabbitControl-Android")
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    error("HTTP $code")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name").trim().removePrefix("v").removePrefix("V")
                val assets = json.optJSONArray("assets") ?: org.json.JSONArray()
                val hostArch = when (hostVer.arch.trim().lowercase()) {
                    "aarch64", "arm64" -> "arm64"
                    "x86_64", "amd64", "x64" -> "x86_64"
                    else -> hostVer.arch.trim().lowercase()
                }
                var selectedName: String? = null
                var selectedUrl: String? = null
                var sumsUrl: String? = null
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    val name = a.optString("name")
                    val url = a.optString("browser_download_url")
                    val lower = name.lowercase()
                    if (lower == "sha256sums.txt" || lower.endsWith("sha256sums.txt")) {
                        sumsUrl = url
                    } else if (lower.endsWith(".dmg")) {
                        if (lower.contains(hostArch) || (selectedName == null && lower.contains("universal"))) {
                            selectedName = name
                            selectedUrl = url
                        }
                    }
                }
                var sha256: String? = null
                if (!sumsUrl.isNullOrBlank() && !selectedName.isNullOrBlank()) {
                    runCatching {
                        val sConn = (java.net.URL(sumsUrl).openConnection() as java.net.HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 8_000
                            readTimeout = 10_000
                            setRequestProperty("User-Agent", "RabbitControl-Android")
                        }
                        if (sConn.responseCode in 200..299) {
                            val txt = sConn.inputStream.bufferedReader().use { it.readText() }
                            sha256 = txt.lineSequence()
                                .map { it.trim() }
                                .firstOrNull { it.endsWith(selectedName!!) }
                                ?.split(Regex("\\s+"))
                                ?.firstOrNull()
                                ?.lowercase()
                                ?.takeIf { it.length == 64 }
                        }
                    }
                }
                val hasUpdate = compareSemVer(tag, hostVer.version) > 0 &&
                    !selectedUrl.isNullOrBlank() &&
                    !sha256.isNullOrBlank()
                RemoteUpdateCheckInfo(
                    checking = false,
                    latestVersion = tag.ifBlank { null },
                    hasUpdate = hasUpdate,
                    downloadUrl = selectedUrl,
                    expectedSha256 = sha256,
                    assetName = selectedName,
                    error = null,
                )
            }.onSuccess { info ->
                _state.value = _state.value.copy(remoteUpdateCheckInfo = info)
            }.onFailure { err ->
                _state.value = _state.value.copy(
                    remoteUpdateCheckInfo = RemoteUpdateCheckInfo(
                        checking = false,
                        error = err.message ?: "Check failed",
                    ),
                )
            }
        }
    }

    fun triggerRemoteHostUpdate(mirrorUrl: String = "") {
        val check = _state.value.remoteUpdateCheckInfo ?: return
        val ver = check.latestVersion ?: return
        val url = check.downloadUrl ?: return
        val sha = check.expectedSha256 ?: return
        val asset = check.assetName ?: return
        val req = JSONObject()
            .put("targetVersion", ver)
            .put("downloadUrl", url)
            .put("expectedSha256", sha)
            .put("assetName", asset)
            .put("mirrorUrl", mirrorUrl.trim())
            .put("relayFallbackAllowed", true)
        Core.sendSessionCommand(
            JSONObject()
                .put("type", "trigger_remote_update")
                .put("request", req)
                .toString(),
        )
    }

    fun cancelRemoteHostUpdate() {
        Core.sendSessionCommand(JSONObject().put("type", "cancel_remote_update").toString())
    }

    private fun compareSemVer(a: String, b: String): Int {
        fun parse(raw: String): List<Int> =
            raw.trim().removePrefix("v").removePrefix("V")
                .substringBefore('-').substringBefore('+')
                .split('.')
                .map { it.toIntOrNull() ?: 0 }
        val pa = parse(a)
        val pb = parse(b)
        val len = maxOf(pa.size, pb.size, 3)
        for (i in 0 until len) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    fun setHostMute(muted: Boolean, restoreOnExit: Boolean = true) {
        Core.sendSessionCommand(
            JSONObject()
                .put("type", "set_host_mute")
                .put("muted", muted)
                .put("restoreOnExit", restoreOnExit)
                .toString(),
        )
        val cur = _state.value
        if (cur.hostMute.supported) {
            _state.value = cur.copy(hostMute = cur.hostMute.copy(muted = muted))
        }
    }

    fun listDisplays() {
        Core.sendSessionCommand(JSONObject().put("type", "list_displays").toString())
    }

    fun switchDisplay(displayId: Int) {
        Core.sendSessionCommand(
            JSONObject()
                .put("type", "switch_display")
                .put("displayId", displayId)
                .toString(),
        )
    }

    fun createVirtualDisplay(width: Int, height: Int, hidpi: Boolean) {
        Core.sendSessionCommand(
            JSONObject()
                .put("type", "create_virtual_display")
                .put("width", width)
                .put("height", height)
                .put("hidpi", hidpi)
                .toString(),
        )
    }

    fun removeVirtualDisplay(displayId: Int) {
        Core.sendSessionCommand(
            JSONObject()
                .put("type", "remove_virtual_display")
                .put("displayId", displayId)
                .toString(),
        )
    }

    fun setMediaPaused(paused: Boolean) {
        Core.sendSessionCommand(JSONObject().put("type", "set_media_paused").put("paused", paused).toString())
        _state.value = _state.value.copy(mediaPaused = paused)
    }

    fun probeNow() {
        Core.sendSessionCommand(JSONObject().put("type", "probe_now").toString())
    }

    fun setStillRefinementEnabled(enabled: Boolean) {
        synchronized(lifecycleLock) {
            prefsStore.update {
                it.copy(stillRefinementEnabled = enabled, stillRefinementUserOverride = true)
            }
            runCatching {
                Core.sendSessionCommand(buildStillRefinementCommandJson(enabled))
            }.onFailure { err ->
                Log.w("RC_DIAG", "setStillRefinementEnabled failed enabled=$enabled: ${err.message}")
            }
            _state.update { it.copy(stillRefinementEnabled = enabled) }
        }
    }

    internal fun terminalListSessionFor(targetId: String): Long? = synchronized(lifecycleLock) {
        terminalListSessionId?.takeIf { it == lifecycleId && _state.value.targetId == targetId }
    }

    internal fun retainTerminalListSession(sessionId: Long) {
        synchronized(lifecycleLock) {
            if (terminalListSessionId == sessionId) terminalListSessionId = null
        }
    }

    internal fun releaseTerminalListSession(sessionId: Long) {
        synchronized(lifecycleLock) {
            if (terminalListSessionId != sessionId || lifecycleId != sessionId) return
            val active = _state.value
            if (!active.toolsOnly ||
                (active.status !is SessionStatus.Connecting && !active.status.holdsRemoteSession())
            ) return
            if (_portMapRules.value.any { it.enabled } ||
                portMapRuleStore.loadRules(active.targetId).any { it.enabled }
            ) return
            disconnect()
        }
    }

    internal fun disconnectToolsSession(targetId: String) {
        synchronized(lifecycleLock) {
            val active = _state.value
            if (active.targetId == targetId && active.status is SessionStatus.Streaming &&
                (active.toolsOnly || active.mediaPaused)
            ) {
                disconnect()
            }
        }
    }

    fun disconnect(lockRemote: Boolean = false) {
        synchronized(lifecycleLock) {
            lifecycleId++
            terminalListSessionId = null
            cancelSessionJobs()
            clearSessionState()
            scheduleNativeDisconnect(lockRemote)
        }
    }

    private fun scheduleNativeDisconnect(lockRemote: Boolean) {
        val previousClose = closingSession
        closingSession = scope.launch {
            previousClose?.join()
            nativeSessionMutex.withLock {
                runCatching { Core.disconnectSession(lockRemote) }
                    .onFailure { err -> Log.w("RC_DIAG", "disconnectSession failed", err) }
            }
        }
    }

    private fun cancelSessionJobs() {
        reprobeJob?.cancel()
        reprobeJob = null
        pollJob?.cancel()
        pollJob = null
        backgroundLockJob?.cancel()
        backgroundLockJob = null
    }

    private fun clearSessionState(status: SessionStatus = SessionStatus.Idle) {
        NsdLanDiscovery.setSessionActive(false)
        clipboardBridge.stop()
        lastAutoBitrateSentBps = 0
        lastAdaptiveNoticeKey = null
        firstFrameRenderedBaseline = 0L
        releaseMulticastLock()
        SessionForegroundService.stop(context)
        _portMapRules.value = emptyList()
        _hud.value = HudSnapshotModel()
        _media.value = MediaDiagnosticsModel()
        _networkDiagnostics.value = null
        _hostScreenState.value = null
        desktopUnlock.onSessionClosed()
        resetRemoteCursorShape()
        windowMode.reset()
        _state.value = _state.value.withClearedSession(status)
    }

    private fun startPolling(requestId: Long) {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                runCatching {
                    val includeMedia = mediaDiagnosticsVisible || prefsStore.state.value.debugLogEnabled ||
                        prefsStore.state.value.showHud ||
                        _state.value.isWaitingForFirstFrame()
                    val raw = Core.pollSessionUpdates(includeMedia)
                    ensureActive()
                    if (raw != null) {
                        val payload = JSONObject(WindowModeParser.quoteBlobIds(raw))
                        payload.optJSONArray("updates")?.let { updates ->
                            for (i in 0 until updates.length()) {
                                ensureActive()
                                synchronized(lifecycleLock) {
                                    if (requestId == lifecycleId) handleSessionUpdate(updates.getJSONObject(i))
                                }
                            }
                        }
                        ensureActive()
                        payload.optJSONArray("clipboardTexts")?.let { clips ->
                            for (i in 0 until clips.length()) {
                                val txt = clips.optString(i)
                                if (txt.isNotEmpty() && _state.value.clipboardEnabled) {
                                    clipboardBridge.applyPeerText(txt)
                                }
                            }
                        }
                        payload.optJSONObject("media")?.let { m ->
                            synchronized(lifecycleLock) {
                                if (requestId != lifecycleId) return@let
                                val diagnostics = MediaDiagnosticsModel.fromJson(m)
                                val rendered = diagnostics.renderedFrames
                                if (rendered < firstFrameRenderedBaseline) {
                                    firstFrameRenderedBaseline = 0L
                                }
                                val cur = _state.value
                                val firstFrame = cur.firstFrameSeen || rendered > firstFrameRenderedBaseline
                                if (!cur.firstFrameSeen && firstFrame) {
                                    Log.i("RC_DIAG", "firstFrameSeen renderedFrames=$rendered baseline=$firstFrameRenderedBaseline")
                                    _state.value = cur.copy(firstFrameSeen = true)
                                }
                                _media.value = diagnostics
                                lastMediaDiagnostics = diagnostics
                            }
                        }
                        payload.optJSONArray("fileEvents")?.let { arr ->
                            for (i in 0 until arr.length()) {
                                parseFileToolEvent(arr.getJSONObject(i))?.let { _fileEvents.emit(it) }
                            }
                        }
                        payload.optJSONArray("terminalEvents")?.let { arr ->
                            for (i in 0 until arr.length()) {
                                parseTerminalToolEvent(arr.getJSONObject(i))?.let { _terminalEvents.emit(it) }
                            }
                        }
                        payload.optJSONArray("portmapRules")?.let { arr ->
                            synchronized(lifecycleLock) {
                                if (requestId != lifecycleId) return@let
                                _portMapRules.value = List(arr.length()) { idx -> arr.getJSONObject(idx).toPortMapRule() }
                            }
                        }
                    }
                }.onFailure { err ->
                    ensureActive()
                    Log.w("RC_DIAG", "pollSessionUpdates error: ${err.message}", err)
                }
                delay(20L)
            }
        }
    }

    private fun handleSessionUpdate(u: JSONObject) {
        val kind = u.optString("kind")
        val data = u.optJSONObject("data")
        when (kind) {
            "connecting" -> if (data != null) {
                val phase = data.optString("phase")
                Log.i("RC_DIAG", "sessionUpdate connecting phase=$phase watchOnly=${data.optBoolean("watch_only", _state.value.watchOnly)}")
                val label = when (phase) {
                    "endpoint_creating" -> AppStrings.get(R.string.session_stage_endpoint, "准备传输端点…")
                    "connecting" -> AppStrings.get(R.string.session_stage_connecting, "正在建立安全握手…")
                    "awaiting_welcome" -> AppStrings.get(R.string.session_stage_welcome, "正在协商画质与权限…")
                    "first_frame_pending" -> AppStrings.get(R.string.session_stage_first_frame, "等待首帧画面…")
                    else -> AppStrings.get(R.string.session_stage_default, "正在连接…")
                }
                _state.value = _state.value.copy(
                    status = SessionStatus.Connecting(phase, label),
                    watchOnly = data.optBoolean("watch_only", _state.value.watchOnly),
                )
            }
            "codec_choice_state" -> if (data != null) {
                CodecChoiceSnapshot.parse(data)?.let(::applyCodecChoice)
            }
            "negotiated" -> if (data != null) {
                val neg = parseNegotiatedStreamInfo(data)
                val supportsChoice = NativeLibraryLoader.state.value.codecChoiceV1
                val codecs = if (_state.value.status is SessionStatus.Streaming) {
                    _state.value.codecs
                } else {
                    CodecSession(
                        supported = supportsChoice,
                        snapshot = if (supportsChoice) readCodecChoiceSnapshot(Core::codecChoiceSnapshotJson) else null,
                    )
                }
                Log.i(
                    "RC_DIAG",
                    "sessionUpdate negotiated ${neg.width}x${neg.height}@${neg.fps} transport=${neg.transport} mtls=${neg.mtlsActive} watchOnly=${neg.watchOnly}",
                )
                _state.value = _state.value.copy(
                    status = SessionStatus.Streaming,
                    watchOnly = neg.watchOnly,
                    negotiated = neg,
                    codecs = codecs,
                    targetBitrateBps = if (autoBitrateEnabled) null else _state.value.targetBitrateBps,
                )
                maybeSyncAutoBitrate(neg.width, neg.height, neg.fps)
                if (!_state.value.deviceOs.equals("android", ignoreCase = true)) {
                    listDisplays()
                }
                if (!portMapRestoredForSession && _state.value.targetId.isNotBlank()) {
                    portMapRestoredForSession = true
                    restoreSavedPortMapRules(_state.value.targetId)
                }
                SessionForegroundService.startOrUpdate(
                    context,
                    title = AppStrings.get(
                        R.string.session_notif_controlling_title,
                        "正在远控 ${_state.value.deviceName}",
                        _state.value.deviceName,
                    ),
                    subtitle = "${neg.width}×${neg.height} @ ${neg.fps}fps · ${neg.transport}",
                )
            }
            "hud" -> if (data != null) {
                val nextHud = HudSnapshotModel(
                    elapsed = data.optString("elapsed"),
                    transport = data.optString("transport"),
                    fps = data.optDouble("fps", 0.0),
                    bitrateKbps = data.optDouble("bitrate_kbps", 0.0),
                    rttMs = if (data.isNull("rtt_ms")) null else data.optDouble("rtt_ms"),
                    frameMs = if (data.isNull("frame_ms")) null else data.optDouble("frame_ms"),
                    lossPct = data.optDouble("loss_pct", 0.0),
                    resolution = data.optString("resolution"),
                    displayWidth = data.optInt("display_width", 0),
                    displayHeight = data.optInt("display_height", 0),
                    displayHidpi = data.optBoolean("display_hidpi", false),
                    resolutionLabel = data.optString("resolution_label").takeIf { it != "null" }.orEmpty(),
                )
                if (_hud.value != nextHud) {
                    _hud.value = nextHud
                }
            }
            "network_diagnostics" -> if (data != null) {
                val diag = NetworkDiagnosticsFormatter.parse(data)
                Log.i(
                    "RC_DIAG",
                    "sessionUpdate network_diagnostics self=${diag.selfNatType}/${diag.selfNatFiltering} " +
                        "peer=${diag.peerNatType}/${diag.peerNatFiltering} transport=${diag.activeTransport} " +
                        "stages=${diag.stages.size} failReasons=${diag.directFailReasons.size}",
                )
                _networkDiagnostics.value = diag
            }
            "display_config" -> if (data != null) {
                val nextDc = parseDisplayConfig(data)
                _state.value = _state.value.copy(displayConfig = nextDc)
                maybeSyncAutoBitrate(nextDc.width, nextDc.height, nextDc.fps)
                val noticeKey = nextDc.adaptiveNoticeKey()
                if (noticeKey == null) {
                    lastAdaptiveNoticeKey = null
                } else if (noticeKey != lastAdaptiveNoticeKey) {
                    lastAdaptiveNoticeKey = noticeKey
                    formatAdaptiveNoticeText(nextDc)?.let { RabbitToast.info(it) }
                }
            }
            "privacy_state" -> if (data != null) {
                val supported = data.optBoolean("supported", false)
                _state.value = _state.value.copy(
                    privacy = PrivacyStateModel(
                        mode = data.optString("mode", "off").ifBlank { "off" },
                        preset = data.optString("preset"),
                        supported = supported,
                    ),
                )
                if (!supported) {
                    RabbitToast.info(
                        AppStrings.get(R.string.cp_privacy_unsupported, "当前被控端不支持防窥隐私幕布"),
                    )
                }
            }
            "host_mute_state" -> if (data != null) {
                val supported = data.optBoolean("supported", false)
                _state.value = _state.value.copy(
                    hostMute = HostMuteStateModel(
                        muted = data.optBoolean("muted", false),
                        supported = supported,
                    ),
                )
                if (!supported) {
                    RabbitToast.info(
                        AppStrings.get(R.string.cp_host_mute_unsupported, "当前被控端不支持远端系统静音"),
                    )
                }
            }
            "displays_state" -> if (data != null) {
                val arr = data.optJSONArray("displays")
                val list = if (arr != null) {
                    List(arr.length()) { idx ->
                        val d = arr.getJSONObject(idx)
                        RemoteDisplayModel(
                            id = d.optInt("id"),
                            name = d.optString("name"),
                            width = d.optInt("width"),
                            height = d.optInt("height"),
                            isMain = d.optBoolean("is_main", false),
                            isVirtual = d.optBoolean("is_virtual", false),
                        )
                    }
                } else {
                    emptyList()
                }
                _state.value = _state.value.copy(
                    displays = list,
                    activeDisplayId = data.optInt("active_display_id", 0),
                )
            }
            "virtual_display_error" -> if (data != null) {
                val rawMsg = data.optString("message")
                if (rawMsg.isNotBlank()) {
                    RabbitToast.error(NativeErrorLocalizer.localize(rawMsg))
                }
            }
            "wallpaper" -> if (data != null) {
                val dataUrl = data.optString("data_url")
                if (dataUrl.isNotBlank() && _state.value.targetId.isNotBlank()) {
                    wallpaperCache.saveDataUrl(_state.value.targetId, dataUrl)
                }
            }
            "session_switching" -> if (data != null) {
                val rawReason = data.optString("reason")
                val reason = if (rawReason.isBlank()) {
                    AppStrings.get(R.string.session_reconnecting_desktop_switch, "远端正在切换桌面，自动重连中…")
                } else {
                    NativeErrorLocalizer.localize(rawReason)
                }
                Log.i("RC_DIAG", "sessionUpdate switching reason=$reason")
                val cur = _state.value
                if (cur.status !is SessionStatus.Switching) {
                    firstFrameRenderedBaseline = _media.value.renderedFrames
                }
                _state.value = cur.copy(
                    status = SessionStatus.Switching(reason),
                    codecs = CodecSession(),
                    firstFrameSeen = false,
                )
                scope.launch {
                    delay(1200L)
                    if (_state.value.status is SessionStatus.Switching && lastRequestTarget.isNotBlank()) {
                        connect(
                            targetId = lastRequestTarget,
                            deviceName = lastRequestName,
                            deviceOs = lastRequestOs,
                            watchOnly = _state.value.watchOnly,
                            password = lastPassword,
                            forceRelay = lastForceRelay,
                        )
                    }
                }
            }
            "reconnecting" -> if (data != null) {
                _networkDiagnostics.value = null
                val attempt = data.optInt("attempt", 1)
                val maxAttempts = data.optInt("max_attempts", 3)
                val rawReason = data.optString("reason")
                val reason = if (rawReason.isBlank()) {
                    AppStrings.get(R.string.session_reconnecting_generic, "网络波动，正在尝试第 $attempt/$maxAttempts 次重连…", attempt, maxAttempts)
                } else {
                    NativeErrorLocalizer.localize(rawReason)
                }
                val cur = _state.value
                if (cur.status !is SessionStatus.Reconnecting) {
                    firstFrameRenderedBaseline = _media.value.renderedFrames
                }
                hostScreenReported = false
                terminalLockReported = false
                desktopUnlock.onReconnected()
                _state.value = cur.copy(
                    status = SessionStatus.Reconnecting(attempt, maxAttempts, reason),
                    codecs = CodecSession(),
                    firstFrameSeen = false,
                )
            }
            "media_state" -> if (data != null) {
                val cur = _state.value
                val paused = data.optBoolean("paused", false)
                val resumedFromPaused = cur.mediaPaused && !paused
                if (resumedFromPaused) {
                    firstFrameRenderedBaseline = _media.value.renderedFrames
                }
                _state.value = cur.copy(
                    mediaPaused = paused,
                    firstFrameSeen = if (resumedFromPaused) false else cur.firstFrameSeen,
                )
            }
            "media_resumed" -> if (data != null) {
                val cur = _state.value
                val nextNeg = cur.negotiated?.copy(
                    backend = data.optString("backend").ifBlank { cur.negotiated.backend },
                    width = data.optInt("width").takeIf { it > 0 } ?: cur.negotiated.width,
                    height = data.optInt("height").takeIf { it > 0 } ?: cur.negotiated.height,
                    fps = data.optInt("fps").takeIf { it > 0 } ?: cur.negotiated.fps,
                )
                val wasWaitingToResume = cur.toolsOnly || cur.mediaPaused
                if (wasWaitingToResume) {
                    firstFrameRenderedBaseline = _media.value.renderedFrames
                }
                _state.value = cur.copy(
                    mediaPaused = false,
                    toolsOnly = false,
                    firstFrameSeen = if (wasWaitingToResume) false else cur.firstFrameSeen,
                    negotiated = nextNeg,
                )
                if (nextNeg != null && nextNeg.width > 0 && nextNeg.height > 0) {
                    maybeSyncAutoBitrate(nextNeg.width, nextNeg.height, nextNeg.fps)
                }
            }
            "mouse_mode_state" -> if (data != null) {
                val m = data.optString("mode", "smart").trim().lowercase().ifBlank { "smart" }
                if (m != "smart") resetRemoteCursorShape()
                _state.value = _state.value.copy(mouseMode = m)
            }
            "terminal_lock_state" -> if (data != null) {
                val lockState = parseTerminalLockState(data)
                terminalLockReported = true
                _state.value = _state.value.copy(
                    terminalLockState = lockState,
                    lastTerminalUnlockResult = if (!lockState.required || lockState.unlocked) null else _state.value.lastTerminalUnlockResult,
                )
                desktopUnlock.evaluate()
            }
            "terminal_unlock_result" -> if (data != null) {
                val res = parseTerminalUnlockResult(data)
                val cur = _state.value
                _state.value = cur.copy(
                    lastTerminalUnlockResult = res,
                    terminalLockState = if (res.ok) {
                        cur.terminalLockState.copy(unlocked = true, retryAfterSecs = 0)
                    } else if (res.retryAfterSecs > 0) {
                        cur.terminalLockState.copy(retryAfterSecs = res.retryAfterSecs)
                    } else {
                        cur.terminalLockState
                    },
                )
            }
            "host_version" -> if (data != null) {
                val hv = parseRemoteHostVersion(data)
                if (hv != null) {
                    _state.value = _state.value.copy(remoteHostVersion = hv)
                }
            }
            "remote_update_status" -> if (data != null) {
                val prog = parseRemoteUpdateProgress(data)
                if (prog != null) {
                    _state.value = _state.value.copy(remoteUpdateProgress = prog)
                }
            }
            "tool_permissions_updated" -> if (data != null) {
                _state.value = _state.value.copy(
                    toolPermissions = ToolPermissionsModel(
                        allowFileTransfer = data.optBoolean("allow_file_transfer", true),
                        allowTerminal = data.optBoolean("allow_terminal", true),
                        allowPortMap = data.optBoolean("allow_port_map", true),
                    ),
                )
            }
            "tool_permission_denied" -> if (data != null) {
                val uiErr = RcUiErrorCodec.fromJsonObject(data.optJSONObject("ui_error"))
                    ?: RcUiErrorCodec.resolvePlatformError(RcErrorCodes.TOOL_FORBIDDEN)
                RcErrorHub.present(uiErr)
            }
            "ended" -> if (data != null) {
                if (_state.value.status is SessionStatus.Switching) return
                val uiErr = RcUiErrorCodec.fromJsonObject(data.optJSONObject("ui_error"))
                val recoverable = data.optBoolean("recoverable", false)
                val rawReason = data.optString("reason")
                val reason = uiErr?.message?.takeIf { it.isNotBlank() }
                    ?: if (rawReason.isBlank()) {
                        AppStrings.get(R.string.session_ended_default, "会话已结束")
                    } else {
                        NativeErrorLocalizer.localize(rawReason)
                    }
                Log.i(
                    "RC_DIAG",
                    "sessionUpdate ended reason=$reason recoverable=$recoverable code=${uiErr?.code} rawReason=$rawReason detail=${uiErr?.detail}",
                )
                val disconnect = pendingDisconnect
                pendingDisconnect = null
                cancelSessionJobs()
                clearSessionState(resolveEndedStatus(reason, recoverable, uiErr, disconnect))
                scheduleNativeDisconnect(lockRemote = false)
            }
            "disconnected" -> if (data != null) {
                val info = SessionDisconnectInfo.parse(data)
                Log.i(
                    "RC_DIAG",
                    "sessionUpdate disconnected preempted=${info.preempted} busyControlled=${info.busyControlled} " +
                        "autoReconnect=${info.autoReconnectEligible} code=${info.uiError?.code}",
                )
                pendingDisconnect = info
                _state.value = _state.value.copy(codecs = CodecSession())
            }
            "cursor_shape_state" -> if (data != null) {
                val shape = cursorShapeDecoder.decode(data)
                val prev = _remoteCursorShape.value
                if (prev == null || prev.visible != shape.visible || prev.shapeId != shape.shapeId) {
                    _remoteCursorShape.value = shape
                }
            }
            "host_screen_state" -> if (data != null) {
                val screen = HostScreenStateModel.parse(data)
                hostScreenReported = true
                if (_hostScreenState.value != screen) {
                    Log.i(
                        "RC_DIAG",
                        "sessionUpdate host_screen_state locked=${screen.locked} captureSuspended=${screen.captureSuspended} " +
                            "loginWindow=${screen.loginWindow} supportsDesktopUnlock=${screen.supportsDesktopUnlock}",
                    )
                    _hostScreenState.value = screen
                }
                // An unchanged report still confirms the state on a new connection.
                desktopUnlock.evaluate()
            }
            "desktop_unlock_result" -> if (data != null) {
                val res = DesktopUnlockResultModel.parse(data)
                Log.i(
                    "RC_DIAG",
                    "sessionUpdate desktop_unlock_result ok=${res.ok} alreadyUnlocked=${res.alreadyUnlocked} " +
                        "invalidPassword=${res.invalidPassword} retryAfter=${res.retryAfterSecs}",
                )
                desktopUnlock.onUnlockResult(res)
            }
            "verify_system_password_result" -> if (data != null) {
                val res = DesktopUnlockResultModel.parse(data)
                desktopUnlock.onVerifyResult(res.ok, res.invalidPassword, res.error)
            }
            else -> if (SessionUpdateKinds.isWindowModeEvent(kind)) {
                if (loggedWindowEventKinds.add(kind)) Log.i("RC_DIAG", "sessionUpdate $kind (window mode)")
                windowMode.handleUpdate(kind, data)
            }
        }
    }

    suspend fun callTool(request: JSONObject): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching { JSONObject(Core.toolCall(request.toString())) }
            .recoverCatching { err ->
                throw RcUiErrorException(RcUiErrorCodec.fromThrowable(err), err)
            }
    }

    internal suspend fun readCachedTerminalFont(fontId: String): ByteArray = withContext(Dispatchers.IO) {
        Core.terminalGetCachedFont(fontId)
    }

    fun updatePortMapRules(rules: List<PortMapRule>) {
        _portMapRules.value = rules
    }

    private fun restoreSavedPortMapRules(targetId: String) {
        val saved = portMapRuleStore.loadRules(targetId)
        if (saved.isEmpty()) return
        scope.launch {
            val existing = callTool(JSONObject().put("action", "portmap_list")).getOrNull()
                ?.optJSONArray("rules")
                ?.let { arr -> List(arr.length()) { arr.getJSONObject(it).toPortMapRule() } }
                ?: emptyList()
            for (rule in saved) {
                val alreadyExists = existing.any {
                    it.localPort == rule.localPort &&
                        it.targetAddr == rule.targetAddr &&
                        it.targetPort == rule.targetPort
                }
                if (alreadyExists) continue
                val addResp = callTool(
                    JSONObject()
                        .put("action", "portmap_add")
                        .put("name", rule.name)
                        .put("localPort", rule.localPort)
                        .put("targetAddr", rule.targetAddr)
                        .put("targetPort", rule.targetPort),
                ).getOrNull()
                if (addResp != null) {
                    val createdId = addResp.optJSONObject("rule")?.optLong("id", 0L) ?: 0L
                    if (!rule.enabled && createdId > 0L) {
                        val toggled = callTool(
                            JSONObject()
                                .put("action", "portmap_toggle")
                                .put("id", createdId)
                                .put("enabled", false),
                        ).getOrNull()
                        toggled?.optJSONArray("rules")?.let { arr ->
                            _portMapRules.value = List(arr.length()) { arr.getJSONObject(it).toPortMapRule() }
                        }
                    } else {
                        addResp.optJSONArray("rules")?.let { arr ->
                            _portMapRules.value = List(arr.length()) { arr.getJSONObject(it).toPortMapRule() }
                        }
                    }
                }
            }
        }
    }

    private fun acquireMulticastLock() {
        runCatching {
            if (multicastLock == null) {
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                multicastLock = wm?.createMulticastLock("rabbitcontrol_lan")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld == false) {
                multicastLock?.acquire()
            }
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
    }
}

internal fun parseFileToolEvent(ev: JSONObject): FileToolEvent? {
    val type = ev.optString("type")
    fun JSONObject.optNonEmpty(key: String): String? =
        optString(key).takeIf { it.isNotBlank() && it != "null" }
    return when {
        type == "remoteDir" -> FileToolEvent.RemoteDir(
            path = ev.optString("path"),
            entries = ev.optJSONArray("entries")?.toFileEntries() ?: emptyList(),
            error = ev.optNonEmpty("error"),
        )
        type == "mkdirResult" -> FileToolEvent.MkdirResult(
            path = ev.optString("path"),
            ok = ev.optBoolean("ok"),
            error = ev.optNonEmpty("error"),
        )
        type == "deleteResult" -> FileToolEvent.DeleteResult(
            path = ev.optString("path"),
            ok = ev.optBoolean("ok"),
            error = ev.optNonEmpty("error"),
        )
        type == "renameResult" -> FileToolEvent.RenameResult(
            path = ev.optString("path"),
            newPath = ev.optNonEmpty("newPath") ?: ev.optNonEmpty("new_path"),
            ok = ev.optBoolean("ok"),
            error = ev.optNonEmpty("error"),
        )
        type == "transferUpdated" -> FileToolEvent.TransferUpdated(ev.toFileTransferItem())
        ev.has("RemoteDir") -> {
            val d = ev.getJSONObject("RemoteDir")
            FileToolEvent.RemoteDir(
                path = d.optString("path"),
                entries = d.optJSONArray("entries")?.toFileEntries() ?: emptyList(),
                error = d.optNonEmpty("error"),
            )
        }
        ev.has("MkdirResult") -> {
            val d = ev.getJSONObject("MkdirResult")
            FileToolEvent.MkdirResult(
                path = d.optString("path"),
                ok = d.optBoolean("ok"),
                error = d.optNonEmpty("error"),
            )
        }
        ev.has("DeleteResult") -> {
            val d = ev.getJSONObject("DeleteResult")
            FileToolEvent.DeleteResult(
                path = d.optString("path"),
                ok = d.optBoolean("ok"),
                error = d.optNonEmpty("error"),
            )
        }
        ev.has("RenameResult") -> {
            val d = ev.getJSONObject("RenameResult")
            FileToolEvent.RenameResult(
                path = d.optString("path"),
                newPath = d.optNonEmpty("newPath") ?: d.optNonEmpty("new_path"),
                ok = d.optBoolean("ok"),
                error = d.optNonEmpty("error"),
            )
        }
        ev.has("TransferUpdated") -> FileToolEvent.TransferUpdated(
            ev.getJSONObject("TransferUpdated").toFileTransferItem(),
        )
        else -> null
    }
}

private fun JSONObject.fontText(key: String): String? =
    (opt(key) as? String)?.takeIf { it.isNotBlank() }

internal fun parseTerminalToolEvent(ev: JSONObject): TerminalToolEvent? {
    val type = ev.optString("type")
    return when {
        type == "fontList" -> {
            val fonts = ev.optJSONArray("fonts")
            val choices = buildList {
                for (index in 0 until (fonts?.length() ?: 0)) {
                    val font = fonts?.optJSONObject(index) ?: continue
                    val id = font.fontText("id") ?: continue
                    val name = font.fontText("family") ?: continue
                    add(TerminalFontChoice(id, name, font.optBoolean("monospace")))
                }
            }
            TerminalToolEvent.FontList(choices)
        }
        type == "fontReady" -> ev.fontText("fontId")?.let {
            TerminalToolEvent.FontReady(it, ev.optBoolean("ok"))
        }
        type == "sessionList" -> {
            val arr = ev.optJSONArray("sessions")
            val list = if (arr != null) {
                List(arr.length()) { idx -> arr.getJSONObject(idx).toTerminalSessionSummary() }
            } else {
                emptyList()
            }
            TerminalToolEvent.SessionList(list)
        }
        type == "opened" -> TerminalToolEvent.Opened(
            termId = if (ev.has("termId")) ev.optInt("termId") else ev.optInt("term_id"),
            name = ev.optString("name"),
            title = ev.optString("title"),
            cwd = ev.optString("cwd"),
            attached = ev.optBoolean("attached"),
            ok = ev.optBoolean("ok"),
            error = ev.optString("error").takeIf { it.isNotBlank() && it != "null" },
            createdAtUnixSec = if (ev.has("createdAtUnixSec")) ev.optLong("createdAtUnixSec") else ev.optLong("created_at_unix_sec"),
        )
        type == "attached" -> TerminalToolEvent.Attached(
            termId = if (ev.has("termId")) ev.optInt("termId") else ev.optInt("term_id"),
            ok = ev.optBoolean("ok"),
            error = ev.optString("error").takeIf { it.isNotBlank() && it != "null" },
            session = ev.optJSONObject("session")?.toTerminalSessionSummary(),
        )
        type == "output" -> TerminalToolEvent.Output(
            termId = if (ev.has("termId")) ev.optInt("termId") else ev.optInt("term_id"),
            bytes = parseByteArrayFromJson(ev),
        )
        type == "exited" -> TerminalToolEvent.Exited(
            termId = if (ev.has("termId")) ev.optInt("termId") else ev.optInt("term_id"),
            exitCode = if (ev.has("code")) ev.optInt("code") else ev.optInt("exitCode", ev.optInt("exit_code")),
        )
        type == "renamed" -> TerminalToolEvent.Renamed(
            termId = if (ev.has("termId")) ev.optInt("termId") else ev.optInt("term_id"),
            name = ev.optString("name"),
            ok = ev.optBoolean("ok"),
            error = ev.optString("error").takeIf { it.isNotBlank() && it != "null" },
        )
        type == "error" -> {
            val tid = if (ev.has("termId") && !ev.isNull("termId")) ev.optInt("termId") else null
            TerminalToolEvent.Error(tid, ev.optString("message"))
        }
        ev.has("SessionList") -> {
            val arr = ev.getJSONObject("SessionList").optJSONArray("sessions")
            val list = if (arr != null) {
                List(arr.length()) { idx -> arr.getJSONObject(idx).toTerminalSessionSummary() }
            } else {
                emptyList()
            }
            TerminalToolEvent.SessionList(list)
        }
        ev.has("Opened") -> {
            val d = ev.getJSONObject("Opened")
            TerminalToolEvent.Opened(
                termId = d.optInt("termId", d.optInt("term_id")),
                name = d.optString("name"),
                title = d.optString("title"),
                cwd = d.optString("cwd"),
                attached = d.optBoolean("attached"),
                ok = d.optBoolean("ok"),
                error = d.optString("error").takeIf { it.isNotBlank() && it != "null" },
                createdAtUnixSec = d.optLong("createdAtUnixSec", d.optLong("created_at_unix_sec")),
            )
        }
        ev.has("Attached") -> {
            val d = ev.getJSONObject("Attached")
            TerminalToolEvent.Attached(
                termId = d.optInt("termId", d.optInt("term_id")),
                ok = d.optBoolean("ok"),
                error = d.optString("error").takeIf { it.isNotBlank() && it != "null" },
                session = d.optJSONObject("session")?.toTerminalSessionSummary(),
            )
        }
        ev.has("Output") -> {
            val d = ev.getJSONObject("Output")
            TerminalToolEvent.Output(
                termId = d.optInt("termId", d.optInt("term_id")),
                bytes = parseByteArrayFromJson(d),
            )
        }
        ev.has("Exited") -> {
            val d = ev.getJSONObject("Exited")
            TerminalToolEvent.Exited(
                termId = d.optInt("termId", d.optInt("term_id")),
                exitCode = d.optInt("code", d.optInt("exitCode", d.optInt("exit_code"))),
            )
        }
        ev.has("Renamed") -> {
            val d = ev.getJSONObject("Renamed")
            TerminalToolEvent.Renamed(
                termId = d.optInt("termId", d.optInt("term_id")),
                name = d.optString("name"),
                ok = d.optBoolean("ok"),
                error = d.optString("error").takeIf { it.isNotBlank() && it != "null" },
            )
        }
        ev.has("Error") -> {
            val d = ev.getJSONObject("Error")
            val tid = if (d.has("termId") && !d.isNull("termId")) d.optInt("termId") else null
            TerminalToolEvent.Error(tid, d.optString("message"))
        }
        else -> null
    }
}

private fun parseByteArrayFromJson(obj: JSONObject): ByteArray {
    val arr = obj.optJSONArray("bytes")
    if (arr != null && arr.length() > 0) {
        return ByteArray(arr.length()) { idx -> arr.optInt(idx).toByte() }
    }
    val text = obj.optString("textUtf8Lossy")
    return if (text.isNotEmpty()) text.toByteArray(Charsets.UTF_8) else ByteArray(0)
}

private fun JSONObject.toTerminalSessionSummary(): TerminalSessionSummary = TerminalSessionSummary(
    termId = if (has("termId")) optInt("termId") else optInt("term_id"),
    name = optString("name"),
    title = optString("title"),
    cwd = optString("cwd"),
    attached = optBoolean("attached"),
    createdAtUnixSec = if (has("createdAtUnixSec")) optLong("createdAtUnixSec") else optLong("created_at_unix_sec"),
)

internal fun formatAdaptiveNoticeText(dc: DisplayConfigModel): String? {
    return when (dc.adaptiveReason) {
        "encode_overload_fps" -> {
            if (dc.requestedFps > dc.fps && dc.fps > 0) {
                AppStrings.get(
                    R.string.cp_adaptive_overload_fps_from_to,
                    "被控端编码算力吃紧，帧率已自适应调整：${dc.requestedFps} fps → ${dc.fps} fps",
                    dc.requestedFps,
                    dc.fps,
                )
            } else if (dc.fps > 0) {
                AppStrings.get(
                    R.string.cp_adaptive_overload_fps_to,
                    "被控端编码算力吃紧，帧率已自适应调整至 ${dc.fps} fps",
                    dc.fps,
                )
            } else {
                null
            }
        }
        "encode_overload_res" -> {
            if (dc.width <= 0 || dc.height <= 0) {
                null
            } else if (dc.requestedWidth > 0 && dc.requestedHeight > 0 &&
                (dc.requestedWidth != dc.width || dc.requestedHeight != dc.height)
            ) {
                AppStrings.get(
                    R.string.cp_adaptive_overload_res_from_to,
                    "被控端编码算力吃紧，流分辨率已自适应调整：${dc.requestedWidth}×${dc.requestedHeight} → ${dc.width}×${dc.height}",
                    dc.requestedWidth,
                    dc.requestedHeight,
                    dc.width,
                    dc.height,
                )
            } else {
                AppStrings.get(
                    R.string.cp_adaptive_overload_res_to,
                    "被控端编码算力吃紧，流分辨率已自适应调整至 ${dc.width}×${dc.height}",
                    dc.width,
                    dc.height,
                )
            }
        }
        else -> null
    }
}
