package com.rabbitcontrol.android.ui.screens.home

import android.content.Intent
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rabbitcontrol.android.error.RcErrorCodes
import com.rabbitcontrol.android.error.RcUiError
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.data.AccountRepository
import com.rabbitcontrol.android.core.data.AppLockStore
import com.rabbitcontrol.android.core.data.AppLockUiState
import com.rabbitcontrol.android.core.data.InteractionPrefs
import com.rabbitcontrol.android.core.data.InteractionPrefsStore
import com.rabbitcontrol.android.core.data.ProxyConfigModel
import com.rabbitcontrol.android.core.data.ProxyConfigStore
import com.rabbitcontrol.android.core.data.TargetHistoryStore
import com.rabbitcontrol.android.core.data.WallpaperCache
import com.rabbitcontrol.android.core.error.RcUiErrorCodec
import com.rabbitcontrol.android.core.host.HostManager
import com.rabbitcontrol.android.core.host.HostUiState
import com.rabbitcontrol.android.core.i18n.AppStrings
import com.rabbitcontrol.android.core.nativebridge.NativeRuntimeBootstrap
import com.rabbitcontrol.android.core.nativebridge.RemoteDevice
import com.rabbitcontrol.android.core.nativebridge.ServerConfigModel
import com.rabbitcontrol.android.core.nativebridge.SignalStatusSnapshot
import com.rabbitcontrol.android.core.nativebridge.UserProfile
import com.rabbitcontrol.android.core.session.ActiveSessionState
import com.rabbitcontrol.android.core.session.SessionManager
import com.rabbitcontrol.android.core.session.SessionStatus
import com.rabbitcontrol.android.core.session.holdsRemoteSession
import com.rabbitcontrol.android.session.Core
import com.rabbitcontrol.android.ui.components.RcErrorHub
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class HomeTab(
    @StringRes val labelRes: Int,
    private val defaultLabel: String,
) {
    Devices(R.string.tab_devices, "我的设备"),
    Assist(R.string.tab_assist, "远程协助"),
    Me(R.string.tab_me, "我的");

    val label: String
        get() = AppStrings.get(labelRes, defaultLabel)
}

enum class DeviceListFilter {
    Controllable,
    Online,
    AllDevices,
}

class HomeViewModel(
    private val accountRepo: AccountRepository,
    private val historyStore: TargetHistoryStore,
    val wallpaperCache: WallpaperCache,
    private val prefsStore: InteractionPrefsStore,
    private val proxyStore: ProxyConfigStore,
    private val sessionManager: SessionManager,
    private val hostManager: HostManager,
    private val appLockStore: AppLockStore,
) : ViewModel() {

    val servers: StateFlow<List<ServerConfigModel>> = accountRepo.servers
    val server: StateFlow<ServerConfigModel?> = accountRepo.server
    val savedAccountEmails: StateFlow<Map<String, String>> = accountRepo.savedAccountEmails
    val profile: StateFlow<UserProfile?> = accountRepo.profile
    val devices: StateFlow<List<RemoteDevice>> = accountRepo.devices
    val signalStatus: StateFlow<SignalStatusSnapshot> = accountRepo.signalStatus
    val recentTargets: StateFlow<List<String>> = historyStore.recent
    val favoriteTargets: StateFlow<List<String>> = historyStore.favorites
    val prefs: StateFlow<InteractionPrefs> = prefsStore.state
    val proxyConfig: StateFlow<ProxyConfigModel> = proxyStore.state
    val activeSession: StateFlow<ActiveSessionState> = sessionManager.state
    val hostState: StateFlow<HostUiState> = hostManager.state
    val upnpStatus = accountRepo.upnpStatus
    val wallpaperVersion: StateFlow<Long> = wallpaperCache.version
    val kickedNotice: StateFlow<String?> = accountRepo.kickedNotice
    val appLockState: StateFlow<AppLockUiState> = appLockStore.state

    private val _restoring = MutableStateFlow(true)
    val restoring: StateFlow<Boolean> = _restoring.asStateFlow()

    private val _refreshingDevices = MutableStateFlow(false)
    val refreshingDevices: StateFlow<Boolean> = _refreshingDevices.asStateFlow()

    private val _deviceError = MutableStateFlow<RcUiError?>(null)
    val deviceError: StateFlow<RcUiError?> = _deviceError.asStateFlow()

    private val _selectedTab = MutableStateFlow(HomeTab.Devices)
    val selectedTab: StateFlow<HomeTab> = _selectedTab.asStateFlow()

    private val _deviceFilter = MutableStateFlow(DeviceListFilter.Controllable)
    val deviceFilter: StateFlow<DeviceListFilter> = _deviceFilter.asStateFlow()

    private val _assistTargetInput = MutableStateFlow("")
    val assistTargetInput: StateFlow<String> = _assistTargetInput.asStateFlow()

    init {
        restoreSession()
        observeRecovery()
    }

    private fun observeRecovery() {
        viewModelScope.launch {
            var prevState: String? = null
            accountRepo.signalStatus.collect { snap ->
                if (snap.state == "connected") {
                    if (prevState != null && prevState != "connected") {
                        _deviceError.value = null
                        if (accountRepo.profile.value?.needsPassword == false && !_refreshingDevices.value) {
                            refreshDevices()
                        }
                    }
                }
                prevState = snap.state
            }
        }
        viewModelScope.launch {
            sessionManager.state.collect { st ->
                if (st.status is SessionStatus.Streaming && _deviceError.value != null) {
                    _deviceError.value = null
                }
            }
        }
        viewModelScope.launch {
            sessionManager.state
                .map { it.targetId to it.status.holdsRemoteSession() }
                .distinctUntilChanged()
                .collect { (targetId, active) -> accountRepo.onLocalSessionChanged(targetId, active) }
        }
        viewModelScope.launch {
            accountRepo.devices.drop(1).collect { list ->
                if (list.isNotEmpty() && accountRepo.signalStatus.value.state == "connected" && _deviceError.value != null) {
                    _deviceError.value = null
                }
            }
        }
    }

    fun dismissDeviceError() {
        _deviceError.value = null
    }

    fun restoreSession() {
        _restoring.value = !accountRepo.restored.value
        viewModelScope.launch {
            if (!accountRepo.restored.value) {
                runCatching { accountRepo.restore() }
            }
            _restoring.value = false
            if (accountRepo.profile.value?.needsPassword == false) {
                refreshDevices()
            }
        }
    }

    fun selectTab(tab: HomeTab) {
        _selectedTab.value = tab
    }

    fun setDeviceFilter(filter: DeviceListFilter) {
        _deviceFilter.value = filter
    }

    fun renameDevice(deviceId: String, alias: String, onDone: (Boolean, String?) -> Unit) {
        viewModelScope.launch {
            runCatching { accountRepo.renameDevice(deviceId, alias) }
                .onSuccess { onDone(true, null) }
                .onFailure { err ->
                    val uiErr = RcUiErrorCodec.fromThrowable(err)
                    onDone(false, uiErr.message.ifBlank { err.message })
                }
        }
    }

    fun removeDevice(deviceId: String, onDone: (Boolean, String?) -> Unit) {
        viewModelScope.launch {
            runCatching { accountRepo.removeDevice(deviceId) }
                .onSuccess { onDone(true, null) }
                .onFailure { err ->
                    val uiErr = RcUiErrorCodec.fromThrowable(err)
                    onDone(false, uiErr.message.ifBlank { err.message })
                }
        }
    }

    fun refreshDevices() {
        if (accountRepo.profile.value?.needsPassword != false) return
        _refreshingDevices.value = true
        _deviceError.value = null
        viewModelScope.launch {
            runCatching { accountRepo.refreshDevices() }
                .onFailure { err ->
                    _deviceError.value = RcUiErrorCodec.fromThrowable(
                        err,
                        fallbackCode = RcErrorCodes.NETWORK_UNREACHABLE,
                        fallbackMessage = AppStrings.get(R.string.home_err_refresh_failed, "刷新设备列表失败"),
                    )
                }
            _refreshingDevices.value = false
        }
    }

    fun updateAssistInput(raw: String) {
        _assistTargetInput.value = raw.filter { it.isDigit() }.take(9)
    }

    fun parseDeviceCode(raw: String): String? {
        val digits = raw.filter { it.isDigit() }
        if (digits.length != 9) return null
        NativeRuntimeBootstrap.ensureReady()
        return Core.deviceId(digits)
    }

    fun recordTarget(target: String) {
        historyStore.recordRecent(target)
    }

    fun toggleFavorite(target: String) {
        historyStore.toggleFavorite(target)
    }

    fun updatePrefs(transform: (InteractionPrefs) -> InteractionPrefs) {
        prefsStore.update(transform)
    }

    fun logout(onDone: () -> Unit) {
        viewModelScope.launch {
            sessionManager.disconnect(false)
            accountRepo.logout()
            onDone()
        }
    }

    fun switchServer(target: ServerConfigModel, onNeedsLogin: () -> Unit) {
        viewModelScope.launch {
            sessionManager.disconnect(false)
            val restored = accountRepo.switchServer(target)
            if (restored && accountRepo.profile.value?.needsPassword == false) {
                refreshDevices()
            } else {
                onNeedsLogin()
            }
        }
    }

    fun dismissKicked() = accountRepo.dismissKickedNotice()

    fun refreshUpnpStatus() {
        viewModelScope.launch {
            accountRepo.refreshUpnpStatus()
        }
    }

    fun enableHostWithProjection(resultCode: Int, data: Intent) =
        hostManager.enableHostWithProjection(resultCode, data)

    fun stopHost() = hostManager.stopHost()

    fun setHostAllowRemoteAssist(allow: Boolean) = hostManager.setAllowRemoteAssist(allow)

    fun setHostAllowAssistFileTransfer(allow: Boolean) = hostManager.setAllowAssistFileTransfer(allow)

    fun onMediaProjectionDenied() {
        RcErrorHub.present(
            RcUiErrorCodec.resolvePlatformError(
                code = RcErrorCodes.PLATFORM_ANDROID_MEDIA_PROJECTION_DENIED,
            ),
        )
    }

    fun respondHostApproval(generation: Long, accepted: Boolean) =
        hostManager.respondApproval(generation, accepted)

    fun disconnectHostClient() = hostManager.disconnectClient()

    fun rotateHostTempCode() = hostManager.rotateTempCode()

    fun refreshAccessibilityState() = hostManager.refreshAccessibilityState()
}
