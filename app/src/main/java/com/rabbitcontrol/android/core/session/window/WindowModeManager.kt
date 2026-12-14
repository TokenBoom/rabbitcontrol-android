package com.rabbitcontrol.android.core.session.window

import android.util.Base64
import android.util.Log
import androidx.compose.runtime.Immutable
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.i18n.AppStrings
import com.rabbitcontrol.android.core.i18n.NativeErrorLocalizer
import com.rabbitcontrol.android.session.Core
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@Immutable
data class WindowModeState(
    /** Window mode UI is active for the current session (opened from the "App windows" tool). */
    val active: Boolean = false,
    /** The installed native runtime exposes the window-mode JNI entry points. */
    val nativeSupported: Boolean = true,
    val caps: WindowModeCaps? = null,
    val capsTimedOut: Boolean = false,
    val apps: List<RemoteApp> = emptyList(),
    val appsLoading: Boolean = false,
    val icons: Map<String, ByteArray> = emptyMap(),
    val liveIcons: Map<Int, ByteArray> = emptyMap(),
    val windows: List<RemoteWindow> = emptyList(),
    val topologyRevision: Long = -1,
    val openingApps: Set<String> = emptySet(),
    val focusedWindowId: Int? = null,
    val displayScheme: WindowDisplayScheme = WindowDisplayScheme.PhysicalScreen,
    val audioEnabled: Boolean = true,
    val muteHost: Boolean = false,
    val audioMode: WindowAudioMode = WindowAudioMode.SharedAppsOnly,
    val badges: Map<String, String> = emptyMap(),
    val notice: WindowNotice? = null,
    val drop: WindowDropProgress? = null,
    val error: String? = null,
) {
    /** Tabs shown in the window switcher: top-level, non-floating windows (minimized ones included). */
    val tabs: List<RemoteWindow>
        get() = windows.filter { !it.isFloating && it.streamId in 0..255 }
            .sortedWith(compareBy<RemoteWindow> { it.appId }.thenByDescending { it.zOrder })

    val openAppIds: Set<String>
        get() = windows.mapTo(LinkedHashSet()) { it.appId }

    val focusedWindow: RemoteWindow?
        get() = windows.firstOrNull { it.windowId == focusedWindowId }

    /** Visible floating windows (menus, popovers, sheets) attached to [parentId], bottom to top. */
    fun floatingChildren(parentId: Int): List<RemoteWindow> =
        windows.filter { it.isFloating && it.isVisible && it.parentWindowId == parentId }.sortedBy { it.zOrder }
}

/**
 * Controller-side single-app window mode: consumes `window_*` session updates, keeps the app catalog
 * and window topology, and issues `DisplayControlMsg` window requests through the native runtime.
 */
class WindowModeManager(private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(WindowModeState())
    val state: StateFlow<WindowModeState> = _state.asStateFlow()

    private val requestedIcons = HashSet<String>()
    private val openTimeouts = HashMap<String, Job>()
    private var capsTimeoutJob: Job? = null
    private var noticeJob: Job? = null

    /** Enters window mode for the freshly connected session and asks the host for its apps. */
    fun start() {
        val native = nativeAvailable()
        // Capabilities may already have arrived for this session (reset() on connect clears stale ones).
        val caps = _state.value.caps
        reset()
        _state.value = WindowModeState(active = true, nativeSupported = native, appsLoading = true, caps = caps)
        if (caps == null) capsTimeoutJob = scope.launch {
            delay(CAPS_TIMEOUT_MS)
            _state.update { if (it.caps == null) it.copy(capsTimedOut = true, appsLoading = false) else it }
        }
        listApps()
    }

    /** Leaves window mode (session ended or the user switched to the full desktop). */
    fun reset() {
        val streams = _state.value.windows.map { it.streamId }.filter { it in 1..255 }
        streams.forEach { sid -> runCatching { Core.attachWindowSurface(sid, null) } }
        synchronized(requestedIcons) { requestedIcons.clear() }
        openTimeouts.values.forEach { it.cancel() }
        openTimeouts.clear()
        capsTimeoutJob?.cancel()
        noticeJob?.cancel()
        _state.value = WindowModeState(nativeSupported = _state.value.nativeSupported)
    }

    /** Returns true when [kind] belonged to window mode and was consumed. */
    fun handleUpdate(kind: String, data: JSONObject?): Boolean {
        if (!kind.startsWith("window_")) return false
        data ?: return true
        when (kind) {
            "window_mode_capabilities" -> {
                capsTimeoutJob?.cancel()
                val caps = WindowModeParser.caps(data)
                _state.update { it.copy(caps = caps, capsTimedOut = false, appsLoading = it.appsLoading && caps.supportsWindowMode) }
                // Requests sent before the handshake finished may have been dropped; ask again once the host is ready.
                if (caps.supportsWindowMode && _state.value.active && _state.value.apps.isEmpty()) listApps()
            }
            "window_apps_list" -> {
                val apps = WindowModeParser.apps(data.optJSONArray("apps"))
                _state.update { st ->
                    st.copy(
                        apps = apps,
                        appsLoading = false,
                        badges = st.badges + apps.mapNotNull { a -> a.badgeLabel?.let { a.appId to it } },
                    )
                }
                requestMissingIcons(apps)
            }
            "window_app_icons" -> {
                val arr = data.optJSONArray("icons") ?: JSONArray()
                val decoded = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val bytes = decodeBase64(o.optString("png_base64")) ?: return@mapNotNull null
                    o.optString("app_id") to bytes
                }
                if (decoded.isNotEmpty()) _state.update { it.copy(icons = it.icons + decoded) }
            }
            "window_live_icon" -> {
                val wid = data.optLong("window_id").toInt()
                val bytes = decodeBase64(data.optString("png_base64"))
                if (wid != 0 && bytes != null) _state.update { it.copy(liveIcons = it.liveIcons + (wid to bytes)) }
            }
            "window_open_result" -> onOpenResult(data)
            "window_topology" -> {
                val revision = data.optLong("revision", 0L)
                if (revision < _state.value.topologyRevision) return true
                applyWindows(WindowModeParser.windows(data.optJSONArray("windows")), revision)
            }
            "window_notification" -> showNotice(WindowModeParser.notice(data))
            "window_badge" -> {
                val app = data.optString("app_id")
                val label = (data.opt("badge_label") as? String)?.takeIf { it.isNotBlank() }
                    ?: data.optInt("count", 0).takeIf { it > 0 }?.toString()
                _state.update { if (label == null) it.copy(badges = it.badges - app) else it.copy(badges = it.badges + (app to label)) }
            }
            "window_drop_event" -> onDropEvent(data)
        }
        return true
    }

    fun listApps() {
        _state.update { it.copy(appsLoading = true, error = null) }
        ctrl(JSONObject().put("kind", "window_list_apps_req"))
    }

    fun openApp(appId: String) {
        val st = _state.value
        if (appId in st.openingApps) return
        _state.update { it.copy(openingApps = it.openingApps + appId, error = null) }
        ctrl(JSONObject().put("kind", "window_open_app_req").put("app_id", appId).put("display_scheme", st.displayScheme.wire))
        openTimeouts.remove(appId)?.cancel()
        openTimeouts[appId] = scope.launch {
            delay(OPEN_TIMEOUT_MS)
            _state.update {
                if (appId in it.openingApps) {
                    it.copy(
                        openingApps = it.openingApps - appId,
                        error = AppStrings.get(R.string.wm_err_open_timeout, "打开应用超时，请重试"),
                    )
                } else {
                    it
                }
            }
        }
    }

    fun focusWindow(windowId: Int) {
        val win = _state.value.windows.firstOrNull { it.windowId == windowId } ?: return
        _state.update { it.copy(focusedWindowId = windowId, badges = it.badges - win.appId) }
        requestWindowFocus(windowId)
    }

    private fun requestWindowFocus(windowId: Int) {
        ctrl(JSONObject().put("kind", "window_focus_req").put("window_id", windowId))
    }

    fun closeWindow(windowId: Int) {
        ctrl(JSONObject().put("kind", "window_close_req").put("window_id", windowId))
    }

    fun closeApp(appId: String, quitApp: Boolean = false) {
        ctrl(JSONObject().put("kind", "window_close_app_req").put("app_id", appId).put("quit_app", quitApp))
        applyWindows(_state.value.windows.filter { it.appId != appId }, _state.value.topologyRevision)
    }

    fun closeAllApps() {
        _state.value.openAppIds.forEach { closeApp(it) }
    }

    /** Resizes a remote window (logical points, host minimum 160×120). */
    fun resizeWindow(windowId: Int, width: Int, height: Int) {
        ctrl(
            JSONObject().put("kind", "window_resize_req")
                .put("window_id", windowId)
                .put("width", width.coerceAtLeast(MIN_WINDOW_W))
                .put("height", height.coerceAtLeast(MIN_WINDOW_H)),
        )
    }

    fun setAudio(enabled: Boolean, muteHost: Boolean, mode: WindowAudioMode = _state.value.audioMode) {
        _state.update { it.copy(audioEnabled = enabled, muteHost = muteHost, audioMode = mode) }
        ctrl(
            JSONObject().put("kind", "window_audio_control")
                .put("enabled", enabled)
                .put("mute_host", muteHost)
                .put("mode", (if (enabled) mode else WindowAudioMode.Muted).wire),
        )
    }

    fun setDisplayScheme(scheme: WindowDisplayScheme, rescueToMain: Boolean = false) {
        _state.update { it.copy(displayScheme = scheme) }
        ctrl(JSONObject().put("kind", "window_display_scheme").put("scheme", scheme.wire).put("rescue_to_main", rescueToMain))
    }

    fun requestIdr(streamId: Int) {
        if (streamId in 1..255) ctrl(JSONObject().put("kind", "window_request_idr").put("stream_id", streamId).put("reason", 0))
    }

    fun sendText(windowId: Int, text: String): Boolean {
        val state = _state.value
        if (text.isEmpty() || windowId == 0 || state.focusedWindowId != windowId ||
            state.focusedWindow?.isVisible != true || state.caps?.supportsUnicodeText != true) return false
        return command(JSONObject().put("type", "window_text").put("windowId", windowId).put("text", text))
    }

    /** Copies [path] into the remote window at its center; returns an error message on failure. */
    fun dropFile(window: RemoteWindow, path: String, fileName: String): String? {
        val x = (window.contentWidth / 2).coerceAtLeast(0)
        val y = (window.contentHeight / 2).coerceAtLeast(0)
        return runCatching {
            val res = JSONObject(WindowModeParser.quoteBlobIds(Core.startWindowFileDrop(window.windowId, x, y, path, fileName)))
            val blobId = checkNotNull(WindowModeParser.blobId(res, "blobId")) { "missing blobId" }
            _state.update { it.copy(drop = WindowDropProgress(blobId, fileName, 0, 0)) }
            null
        }.getOrElse { err ->
            val msg = com.rabbitcontrol.android.core.error.RcUiErrorCodec.fromThrowable(err).message
            msg.ifBlank { AppStrings.get(R.string.wm_err_drop_failed, "文件拖放失败") }
        }
    }

    /**
     * Cancels the active file drop (or just dismisses a finished one). Returns a message when the
     * native side could not confirm the cancellation, e.g. the transfer had already ended.
     */
    fun cancelDrop(): String? {
        val drop = _state.value.drop ?: return null
        _state.update { it.copy(drop = null) }
        if (drop.finished) return null
        val cmd = JSONObject().put("type", "window_cancel_file_drop").put("blobId", java.math.BigInteger(drop.blobId))
        return runCatching { Core.sendSessionCommand(cmd.toString()) }.exceptionOrNull()?.let { err ->
            com.rabbitcontrol.android.core.error.RcUiErrorCodec.fromThrowable(err).message
                .ifBlank { AppStrings.get(R.string.wm_err_drop_cancel_unconfirmed, "未能确认取消，传输可能已结束") }
        }
    }

    fun clearError() = _state.update { it.copy(error = null) }

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    private fun onOpenResult(data: JSONObject) {
        val appId = data.optString("app_id")
        openTimeouts.remove(appId)?.cancel()
        if (!data.optBoolean("ok", false)) {
            val raw = (data.opt("error") as? String).orEmpty()
            _state.update {
                it.copy(
                    openingApps = it.openingApps - appId,
                    error = raw.takeIf { e -> e.isNotBlank() }?.let(NativeErrorLocalizer::localize)
                        ?: AppStrings.get(R.string.wm_err_open_failed, "无法打开该应用窗口"),
                )
            }
            return
        }
        val opened = WindowModeParser.windows(data.optJSONArray("windows"))
        val merged = _state.value.windows.filter { it.appId != appId } + opened.filter { it.appId == appId } +
            opened.filter { it.appId != appId && _state.value.windows.none { w -> w.windowId == it.windowId } }
        if (opened.none { it.appId == appId && !it.isFloating } && _state.value.tabs.none { it.appId == appId }) {
            _state.update { it.copy(openingApps = it.openingApps - appId,
                error = AppStrings.get(R.string.wm_err_open_failed, "无法打开该应用窗口")) }
            return
        }
        if (opened.any { it.appId == appId && !it.isFloating }) {
            applyWindows(merged, _state.value.topologyRevision)
        }
        _state.update { it.copy(openingApps = it.openingApps - appId) }
    }

    private fun applyWindows(windows: List<RemoteWindow>, revision: Long) {
        val previous = _state.value
        val prev = previous.windows
        val prevStreams = prev.filter { it.streamId in 1..255 }.associate { it.windowId to it.streamId }
        val nextStreams = windows.filter { it.streamId in 1..255 }.associate { it.windowId to it.streamId }
        prevStreams.forEach { (wid, sid) ->
            if (nextStreams[wid] != sid) runCatching { Core.attachWindowSurface(sid, null) }
        }
        // Only follow a newly displayable tab in the app being viewed. A window can be
        // announced with stream_id=0 before capture starts. Reordering existing tabs is not an open.
        val source = previous.focusedWindow
        val newTab = source?.let { current ->
            windows.asSequence()
                .filter { it.appId == current.appId && it.windowId != current.windowId && it.isVisible && !it.isFloating }
                .filter { next -> prev.none { it.windowId == next.windowId && it.isVisible && !it.isFloating } }
                .maxByOrNull { it.zOrder }
        }
        val updated = _state.updateAndGet { st ->
            val follow = newTab?.takeIf { st.focusedWindowId == source?.windowId }
            val focused = follow?.windowId
                ?: st.focusedWindowId?.takeIf { id -> windows.any { it.windowId == id && !it.isFloating } }
                ?: windows.filterNot { it.isFloating }.maxWithOrNull(
                    compareBy<RemoteWindow> { it.isVisible }
                        .thenBy { it.appId == st.focusedWindow?.appId }
                        .thenBy { it.zOrder },
                )?.windowId
            st.copy(
                windows = windows,
                topologyRevision = maxOf(revision, st.topologyRevision),
                focusedWindowId = focused,
                badges = if (follow == null) st.badges else st.badges - follow.appId,
            )
        }
        if (newTab != null && updated.active && updated.focusedWindowId == newTab.windowId) {
            requestWindowFocus(newTab.windowId)
        }
    }

    private fun requestMissingIcons(apps: List<RemoteApp>) {
        val missing = synchronized(requestedIcons) {
            apps.map { it.appId }.filter { it !in _state.value.icons && requestedIcons.add(it) }
        }
        missing.chunked(MAX_ICONS_PER_REQUEST).forEach { batch ->
            ctrl(JSONObject().put("kind", "window_get_app_icons_req").put("app_ids", JSONArray(batch)))
        }
    }

    private fun showNotice(notice: WindowNotice) {
        _state.update {
            val badge = if (notice.windowId != it.focusedWindowId) it.badges + (notice.appId to "•") else it.badges
            it.copy(notice = notice, badges = badge)
        }
        noticeJob?.cancel()
        noticeJob = scope.launch {
            delay(NOTICE_VISIBLE_MS)
            _state.update { if (it.notice?.fingerprint == notice.fingerprint) it.copy(notice = null) else it }
        }
    }

    private fun onDropEvent(data: JSONObject) {
        val blobId = WindowModeParser.blobId(data, "blob_id") ?: return
        _state.update { st ->
            val cur = st.drop?.takeIf { it.blobId == blobId } ?: WindowDropProgress(blobId, data.optString("filename"), 0, 0)
            val next = when (data.optString("event")) {
                "progress" -> cur.copy(transferredBytes = data.optLong("transferred_bytes"), totalBytes = data.optLong("total_bytes"))
                "outbound_completed" -> cur.copy(transferredBytes = data.optLong("total_bytes"), totalBytes = data.optLong("total_bytes"), finished = true)
                "transfer_failed" -> cur.copy(finished = true, error = data.optString("error"))
                "transfer_rejected", "transfer_cancelled" -> cur.copy(finished = true, error = data.optString("reason"))
                else -> return@update st
            }
            st.copy(drop = next)
        }
    }

    private fun ctrl(msg: JSONObject) {
        command(JSONObject().put("type", "window_ctrl").put("msg", msg))
    }

    private fun command(cmd: JSONObject): Boolean {
        return runCatching { Core.sendSessionCommand(cmd.toString()) }
            .onFailure { Log.w("RC_DIAG", "window mode command failed: ${it.message}") }
            .isSuccess
    }

    private fun nativeAvailable(): Boolean = try {
        Core.attachWindowSurface(0, null)
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    private fun decodeBase64(raw: String): ByteArray? =
        raw.takeIf { it.isNotBlank() }?.let { runCatching { Base64.decode(it, Base64.DEFAULT) }.getOrNull() }

    companion object {
        private const val CAPS_TIMEOUT_MS = 6_000L
        private const val OPEN_TIMEOUT_MS = 15_000L
        private const val NOTICE_VISIBLE_MS = 5_000L
        private const val MAX_ICONS_PER_REQUEST = 8
        const val MIN_WINDOW_W = 160
        const val MIN_WINDOW_H = 120
    }
}
