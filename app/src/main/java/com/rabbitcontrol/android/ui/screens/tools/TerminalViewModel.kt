package com.rabbitcontrol.android.ui.screens.tools

import android.content.Context
import android.graphics.Typeface
import android.util.Base64
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rabbitcontrol.android.error.RcErrorCodes
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.data.InteractionPrefs
import com.rabbitcontrol.android.core.data.InteractionPrefsStore
import com.rabbitcontrol.android.core.data.TerminalFontChoice
import com.rabbitcontrol.android.core.data.TerminalFontStore
import com.rabbitcontrol.android.core.data.DeviceCredentialStore
import com.rabbitcontrol.android.core.error.RcUiErrorCodec
import com.rabbitcontrol.android.core.i18n.AppStrings
import com.rabbitcontrol.android.core.i18n.NativeErrorLocalizer
import com.rabbitcontrol.android.core.nativebridge.TerminalSessionSummary
import com.rabbitcontrol.android.core.session.ActiveSessionState
import com.rabbitcontrol.android.core.session.SessionManager
import com.rabbitcontrol.android.core.session.SessionStatus
import com.rabbitcontrol.android.core.session.TerminalToolEvent
import com.rabbitcontrol.android.ui.components.RcErrorHub
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

data class TerminalTabState(
    val termId: Int,
    val name: String,
    val title: String,
    val cwd: String,
    val exitedCode: Int? = null,
    val renderRevision: Long = 0L,
)

data class TerminalFontSettingsState(
    val localFonts: List<TerminalFontChoice>? = null,
    val remoteFonts: List<TerminalFontChoice>? = null,
    val remoteLoading: Boolean = false,
    val fetchingFontId: String? = null,
    val remoteError: Boolean = false,
)

class TerminalViewModel(
    context: Context,
    private val sessionManager: SessionManager,
    private val credentialStore: DeviceCredentialStore,
    private val prefsStore: InteractionPrefsStore,
) : ViewModel() {

    private val buffers = mutableMapOf<Int, AnsiTerminalBuffer>()
    private var cols = 80
    private var rows = 24
    private var refreshedForStreaming = false
    private var autoAttemptedLockSession = false
    private var pendingRememberPassword: String? = null
    private var pendingRememberUsername: String? = null

    val sessionState: StateFlow<ActiveSessionState> = sessionManager.state
    private val terminalListSessionId = sessionManager.terminalListSessionFor(sessionState.value.targetId)
    val prefs: StateFlow<InteractionPrefs> = prefsStore.state
    private val fontStore = TerminalFontStore(context.filesDir)
    private val _fontSettings = MutableStateFlow(TerminalFontSettingsState())
    val fontSettings = _fontSettings.asStateFlow()
    private val _typeface = MutableStateFlow(Typeface.MONOSPACE)
    val typeface = _typeface.asStateFlow()
    private var localFontsJob: Job? = null
    private var remoteFontsJob: Job? = null
    val savedDeviceKeys: StateFlow<Set<String>> = credentialStore.saved

    fun credentialKey(deviceId: String): String? = credentialStore.keyOf(deviceId)

    private val _sessions = MutableStateFlow<List<TerminalSessionSummary>>(emptyList())
    val sessions: StateFlow<List<TerminalSessionSummary>> = _sessions.asStateFlow()

    private val _openTabs = MutableStateFlow<List<TerminalTabState>>(emptyList())
    val openTabs: StateFlow<List<TerminalTabState>> = _openTabs.asStateFlow()

    private val _activeTermId = MutableStateFlow<Int?>(null)
    val activeTermId: StateFlow<Int?> = _activeTermId.asStateFlow()

    private val _renderedText = MutableStateFlow(AnnotatedString(""))
    val renderedText: StateFlow<AnnotatedString> = _renderedText.asStateFlow()

    private val _ctrlSticky = MutableStateFlow(false)
    val ctrlSticky: StateFlow<Boolean> = _ctrlSticky.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    init {
        viewModelScope.launch {
            prefs.map { it.terminalFontId }.distinctUntilChanged().collectLatest { id ->
                _typeface.value = withContext(Dispatchers.IO) { fontStore.loadTypeface(id) }
            }
        }
        viewModelScope.launch {
            sessionState.map { state ->
                state.targetId.takeIf { state.status is SessionStatus.Streaming }
            }.distinctUntilChanged().collect { _ ->
                remoteFontsJob?.cancel()
                _fontSettings.value = _fontSettings.value.copy(
                    remoteFonts = null,
                    remoteLoading = false,
                    fetchingFontId = null,
                    remoteError = false,
                )
            }
        }
        viewModelScope.launch {
            sessionManager.terminalEvents.collect { ev -> handleEvent(ev) }
        }
        viewModelScope.launch {
            sessionManager.state.collect { st ->
                if (st.status is SessionStatus.Streaming) {
                    if (!refreshedForStreaming) {
                        refreshedForStreaming = true
                        refreshSessions()
                    }
                    if (st.terminalLockState.required && !st.terminalLockState.unlocked) {
                        if (!autoAttemptedLockSession && st.targetId.isNotBlank()) {
                            autoAttemptedLockSession = true
                            val saved = credentialStore.load(st.targetId)
                            if (saved != null) {
                                sessionManager.unlockTerminal(
                                    password = saved.password,
                                    username = saved.username ?: st.terminalLockState.username,
                                )
                            }
                        }
                    } else if (!st.terminalLockState.required) {
                        autoAttemptedLockSession = false
                    }
                    val unlockRes = st.lastTerminalUnlockResult
                    if (unlockRes?.ok == true) {
                        val pw = pendingRememberPassword
                        val user = pendingRememberUsername ?: st.terminalLockState.username
                        pendingRememberPassword = null
                        pendingRememberUsername = null
                        if (!pw.isNullOrEmpty() && st.targetId.isNotBlank()) {
                            credentialStore.save(st.targetId, pw, user)
                        }
                        refreshSessions()
                    }
                } else if (st.status is SessionStatus.Idle || st.status is SessionStatus.Ended || st.status is SessionStatus.Error) {
                    refreshedForStreaming = false
                    autoAttemptedLockSession = false
                    pendingRememberPassword = null
                    pendingRememberUsername = null
                }
            }
        }
        if (sessionManager.state.value.status is SessionStatus.Streaming) {
            refreshedForStreaming = true
            refreshSessions()
        }
    }

    override fun onCleared() {
        // The list can contain detached PTYs owned by the host. Only creating or attaching a
        // terminal here transfers ownership of this connection away from the list.
        terminalListSessionId?.let(sessionManager::releaseTerminalListSession)
        super.onCleared()
    }

    private fun handleToolFailure(err: Throwable) {
        val uiErr = RcUiErrorCodec.fromThrowable(err, fallbackCode = RcErrorCodes.TOOL_TERMINAL_FAILED)
        if (uiErr.code == RcErrorCodes.TOOL_FORBIDDEN) {
            RcErrorHub.present(uiErr)
        } else {
            _error.value = uiErr.message.ifBlank { uiErr.title }
        }
    }

    fun refreshSessions() {
        viewModelScope.launch {
            sessionManager.callTool(JSONObject().put("action", "terminal_list"))
                .onFailure(::handleToolFailure)
        }
    }

    fun createTerminal() {
        terminalListSessionId?.let(sessionManager::retainTerminalListSession)
        viewModelScope.launch {
            sessionManager.callTool(
                JSONObject()
                    .put("action", "terminal_open")
                    .put("cols", cols)
                    .put("rows", rows)
                    .put("attach", true),
            ).onFailure(::handleToolFailure)
        }
    }

    fun attachTerminal(summary: TerminalSessionSummary) {
        terminalListSessionId?.let(sessionManager::retainTerminalListSession)
        _activeTermId.value = summary.termId
        if (_openTabs.value.none { it.termId == summary.termId }) {
            _openTabs.value = _openTabs.value + TerminalTabState(summary.termId, summary.name, summary.title, summary.cwd)
        }
        buffers.getOrPut(summary.termId) { AnsiTerminalBuffer(cols, rows) }
        viewModelScope.launch {
            sessionManager.callTool(
                JSONObject()
                    .put("action", "terminal_attach")
                    .put("termId", summary.termId)
                    .put("cols", cols)
                    .put("rows", rows),
            ).onFailure { _error.value = it.message }
        }
        refreshRenderedOutput()
    }

    fun selectTab(termId: Int) {
        _activeTermId.value = termId
        refreshRenderedOutput()
    }

    fun detachBackToList() {
        val active = _activeTermId.value
        _activeTermId.value = null
        if (active != null) {
            viewModelScope.launch {
                sessionManager.callTool(JSONObject().put("action", "terminal_detach").put("termId", active))
            }
        }
    }

    fun closeTerminal(termId: Int) {
        viewModelScope.launch {
            sessionManager.callTool(JSONObject().put("action", "terminal_close").put("termId", termId))
                .onSuccess {
                    buffers.remove(termId)
                    _openTabs.value = _openTabs.value.filterNot { it.termId == termId }
                    if (_activeTermId.value == termId) {
                        _activeTermId.value = _openTabs.value.lastOrNull()?.termId
                        refreshRenderedOutput()
                    }
                    refreshSessions()
                }
                .onFailure { _error.value = it.message }
        }
    }

    fun renameTerminal(termId: Int, newName: String) {
        viewModelScope.launch {
            sessionManager.callTool(
                JSONObject().put("action", "terminal_rename").put("termId", termId).put("name", newName),
            ).onFailure { _error.value = it.message }
        }
    }

    fun updateGridSize(newCols: Int, newRows: Int) {
        val c = newCols.coerceIn(24, 240)
        val r = newRows.coerceIn(10, 120)
        if (c == cols && r == rows) return
        cols = c
        rows = r
        buffers.values.forEach { it.resize(c, r) }
        val active = _activeTermId.value ?: return
        viewModelScope.launch {
            sessionManager.callTool(
                JSONObject()
                    .put("action", "terminal_resize")
                    .put("termId", active)
                    .put("cols", c)
                    .put("rows", r),
            )
        }
        refreshRenderedOutput()
    }

    fun toggleCtrlSticky() {
        _ctrlSticky.value = !_ctrlSticky.value
    }

    fun sendTextOrCommand(raw: String) {
        val active = _activeTermId.value ?: return
        val payload = if (_ctrlSticky.value && raw.length == 1) {
            _ctrlSticky.value = false
            val upper = raw[0].uppercaseChar()
            if (upper in '@'..'Z') {
                byteArrayOf((upper.code - 64).toByte())
            } else {
                raw.toByteArray(Charsets.UTF_8)
            }
        } else {
            raw.toByteArray(Charsets.UTF_8)
        }
        sendBytes(active, payload)
    }

    fun sendBytes(termId: Int, bytes: ByteArray) {
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        viewModelScope.launch {
            sessionManager.callTool(
                JSONObject()
                    .put("action", "terminal_input")
                    .put("termId", termId)
                    .put("dataBase64", b64),
            ).onFailure { _error.value = it.message }
        }
    }

    fun clearActiveBuffer() {
        val active = _activeTermId.value ?: return
        buffers[active]?.clear()
        refreshRenderedOutput()
    }

    fun clearError() {
        _error.value = null
    }

    fun submitUnlock(password: String, username: String?, remember: Boolean) {
        val targetId = sessionManager.state.value.targetId
        if (remember && targetId.isNotBlank()) {
            pendingRememberPassword = password
            pendingRememberUsername = username
        } else {
            pendingRememberPassword = null
            pendingRememberUsername = null
        }
        sessionManager.unlockTerminal(password, username)
    }

    fun clearSavedPassword() {
        val targetId = sessionManager.state.value.targetId
        if (targetId.isNotBlank()) {
            credentialStore.clear(targetId)
        }
    }

    fun loadLocalFonts() {
        if (localFontsJob?.isActive == true || _fontSettings.value.localFonts != null) return
        localFontsJob = viewModelScope.launch {
            val fonts = withContext(Dispatchers.IO) { fontStore.localChoices() }
            _fontSettings.value = _fontSettings.value.copy(localFonts = fonts)
        }
    }

    fun selectLocalFont(font: TerminalFontChoice?) {
        saveFontPreference(font?.id.orEmpty(), font?.family.orEmpty())
    }

    fun loadRemoteFonts() {
        if (remoteFontsJob?.isActive == true || !canUseRemoteFonts()) return
        _fontSettings.value = _fontSettings.value.copy(remoteLoading = true, remoteError = false)
        remoteFontsJob = viewModelScope.launch {
            val result = runCatching {
                requestFontEvent(
                    sessionManager.terminalEvents.filterIsInstance<TerminalToolEvent.FontList>(),
                    JSONObject().put("action", "terminal_list_remote_fonts"),
                    10_000,
                ).fonts
            }
            currentCoroutineContext().ensureActive()
            _fontSettings.value = _fontSettings.value.copy(
                remoteFonts = result.getOrNull(),
                remoteLoading = false,
                remoteError = result.isFailure,
            )
        }
    }

    fun selectRemoteFont(font: TerminalFontChoice) {
        if (remoteFontsJob?.isActive == true || !canUseRemoteFonts()) return
        val originalFontId = prefs.value.terminalFontId
        _fontSettings.value = _fontSettings.value.copy(fetchingFontId = font.id, remoteError = false)
        remoteFontsJob = viewModelScope.launch {
            val result = runCatching {
                val ready = requestFontEvent(
                    sessionManager.terminalEvents.filterIsInstance<TerminalToolEvent.FontReady>().filter { it.fontId == font.id },
                    JSONObject().put("action", "terminal_fetch_remote_font").put("fontId", font.id),
                    30_000,
                )
                check(ready.ok && ready.fontId == font.id) { "Remote font request failed" }
                val bytes = sessionManager.readCachedTerminalFont(font.id)
                withContext(Dispatchers.IO) { fontStore.saveRemoteFont(bytes) }
            }
            currentCoroutineContext().ensureActive()
            result.getOrNull()?.let { id ->
                if (prefs.value.terminalFontId == originalFontId) saveFontPreference(id, font.family)
            }
            _fontSettings.value = _fontSettings.value.copy(fetchingFontId = null, remoteError = result.isFailure)
        }
    }

    private suspend fun <T> requestFontEvent(events: Flow<T>, command: JSONObject, timeoutMs: Long): T =
        withTimeout(timeoutMs) {
            val response = async(start = CoroutineStart.UNDISPATCHED) { events.first() }
            sessionManager.callTool(command).getOrThrow()
            response.await()
        }

    private fun canUseRemoteFonts(): Boolean = sessionState.value.let {
        it.status is SessionStatus.Streaming && it.toolPermissions.allowTerminal &&
            (!it.terminalLockState.required || it.terminalLockState.unlocked)
    }

    private fun saveFontPreference(id: String, name: String) =
        prefsStore.update { it.copy(terminalFontId = id, terminalFontName = name) }

    fun adjustFontSize(deltaSp: Int) {
        prefsStore.update { cur ->
            cur.copy(terminalFontSizeSp = (cur.terminalFontSizeSp + deltaSp).coerceIn(10, 20))
        }
    }

    private fun handleEvent(ev: TerminalToolEvent) {
        when (ev) {
            is TerminalToolEvent.SessionList -> _sessions.value = ev.sessions
            is TerminalToolEvent.FontList, is TerminalToolEvent.FontReady -> Unit
            is TerminalToolEvent.Opened -> {
                if (!ev.ok) {
                    _error.value = ev.error?.let(NativeErrorLocalizer::localize)
                        ?: AppStrings.get(R.string.term_err_create, "创建终端失败")
                    return
                }
                buffers.getOrPut(ev.termId) { AnsiTerminalBuffer(cols, rows) }
                val tab = TerminalTabState(
                    ev.termId,
                    ev.name.ifBlank { AppStrings.get(R.string.term_default_tab_name, "终端 ${ev.termId}", ev.termId) },
                    ev.title,
                    ev.cwd,
                )
                _openTabs.value = (_openTabs.value.filterNot { it.termId == ev.termId } + tab)
                if (ev.attached) {
                    _activeTermId.value = ev.termId
                }
                refreshSessions()
                refreshRenderedOutput()
            }
            is TerminalToolEvent.Attached -> {
                if (!ev.ok) {
                    _error.value = ev.error?.let(NativeErrorLocalizer::localize)
                        ?: AppStrings.get(R.string.term_err_attach, "附着终端失败")
                    return
                }
                val buf = buffers.getOrPut(ev.termId) { AnsiTerminalBuffer(cols, rows) }
                buf.clear()
                ev.session?.let { s ->
                    val tab = TerminalTabState(
                        s.termId,
                        s.name.ifBlank { AppStrings.get(R.string.term_default_tab_name, "终端 ${s.termId}", s.termId) },
                        s.title,
                        s.cwd,
                    )
                    _openTabs.value = (_openTabs.value.filterNot { it.termId == s.termId } + tab)
                }
                _activeTermId.value = ev.termId
                refreshRenderedOutput()
            }
            is TerminalToolEvent.Output -> {
                val buf = buffers.getOrPut(ev.termId) { AnsiTerminalBuffer(cols, rows) }
                if (ev.bytes.isNotEmpty()) {
                    buf.feed(ev.bytes)
                }
                if (_activeTermId.value == ev.termId) {
                    refreshRenderedOutput()
                }
            }
            is TerminalToolEvent.Exited -> {
                _openTabs.value = _openTabs.value.map {
                    if (it.termId == ev.termId) it.copy(exitedCode = ev.exitCode) else it
                }
                refreshSessions()
            }
            is TerminalToolEvent.Renamed -> {
                if (ev.ok) {
                    _openTabs.value = _openTabs.value.map {
                        if (it.termId == ev.termId) it.copy(name = ev.name) else it
                    }
                    refreshSessions()
                } else {
                    _error.value = ev.error?.let(NativeErrorLocalizer::localize)
                        ?: AppStrings.get(R.string.term_err_rename, "重命名失败")
                }
            }
            is TerminalToolEvent.Error -> _error.value = NativeErrorLocalizer.localize(ev.message)
        }
    }

    private fun refreshRenderedOutput() {
        val active = _activeTermId.value ?: return
        _renderedText.value = buffers[active]?.renderSnapshot() ?: AnnotatedString("")
    }
}
