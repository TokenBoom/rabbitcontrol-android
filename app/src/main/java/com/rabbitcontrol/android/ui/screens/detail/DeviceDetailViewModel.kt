package com.rabbitcontrol.android.ui.screens.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rabbitcontrol.android.error.RcErrorAction
import com.rabbitcontrol.android.error.RcErrorCodes
import com.rabbitcontrol.android.error.RcUiError
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.data.AccountRepository
import com.rabbitcontrol.android.core.data.DeviceToolKind
import com.rabbitcontrol.android.core.data.TargetHistoryStore
import com.rabbitcontrol.android.core.data.DeviceCredentialStore
import com.rabbitcontrol.android.core.data.ToolOrderStore
import com.rabbitcontrol.android.core.data.WallpaperCache
import com.rabbitcontrol.android.core.error.RcUiErrorCodec
import com.rabbitcontrol.android.core.i18n.AppStrings
import com.rabbitcontrol.android.core.i18n.NativeErrorLocalizer
import com.rabbitcontrol.android.core.nativebridge.RemoteDevice
import com.rabbitcontrol.android.core.session.ActiveSessionState
import com.rabbitcontrol.android.core.session.PasswordCheck
import com.rabbitcontrol.android.core.session.SessionManager
import com.rabbitcontrol.android.ui.components.RabbitToast
import com.rabbitcontrol.android.ui.components.RcErrorHub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DeviceDetailViewModel(
    private val historyStore: TargetHistoryStore,
    private val toolOrderStore: ToolOrderStore,
    val wallpaperCache: WallpaperCache,
    private val sessionManager: SessionManager,
    private val accountRepository: AccountRepository,
    private val credentialStore: DeviceCredentialStore,
) : ViewModel() {

    val toolOrder: StateFlow<List<DeviceToolKind>> = toolOrderStore.order
    val wallpaperVersion: StateFlow<Long> = wallpaperCache.version
    val activeSession: StateFlow<ActiveSessionState> = sessionManager.state
    val favoriteTargets: StateFlow<List<String>> = historyStore.favorites
    val devices: StateFlow<List<RemoteDevice>> = accountRepository.devices
    val savedPasswordKeys: StateFlow<Set<String>> = credentialStore.saved
    val autoUnlockKeys: StateFlow<Set<String>> = credentialStore.autoUnlock

    fun credentialKey(deviceId: String): String? = credentialStore.keyOf(deviceId)

    private val _connecting = MutableStateFlow(false)
    val connecting: StateFlow<Boolean> = _connecting.asStateFlow()

    private val _removing = MutableStateFlow(false)
    val removing: StateFlow<Boolean> = _removing.asStateFlow()

    private val _wolSending = MutableStateFlow(false)
    val wolSending: StateFlow<Boolean> = _wolSending.asStateFlow()

    private val _connectError = MutableStateFlow<RcUiError?>(null)
    val connectError: StateFlow<RcUiError?> = _connectError.asStateFlow()

    fun lastConnectedLabel(deviceId: String): String = historyStore.formatLastConnected(deviceId)

    fun isFavorite(deviceId: String): Boolean = historyStore.isFavorite(deviceId)

    fun toggleFavorite(deviceId: String) = historyStore.toggleFavorite(deviceId)

    fun saveToolOrder(next: List<DeviceToolKind>) = toolOrderStore.saveOrder(next)

    fun clearError() {
        _connectError.value = null
    }

    fun startSessionAndNavigate(
        device: RemoteDevice,
        watchOnly: Boolean,
        password: String? = null,
        toolsOnly: Boolean = false,
        terminalListOnly: Boolean = false,
        takeover: Boolean = false,
        onReady: () -> Unit,
    ) {
        val deviceId = device.id
        val current = devices.value.firstOrNull { it.id == deviceId } ?: device
        if (_connecting.value || !current.canRemoteControl) return
        if (sessionManager.isConnectedTo(deviceId)) {
            if (!terminalListOnly) {
                sessionManager.terminalListSessionFor(deviceId)?.let(sessionManager::retainTerminalListSession)
            }
            val active = sessionManager.state.value
            if (!toolsOnly && (active.toolsOnly || active.mediaPaused)) {
                sessionManager.upgradeToDesktop()
            }
            if (active.watchOnly != watchOnly) {
                sessionManager.setWatchOnly(watchOnly)
            }
            onReady()
            return
        }
        _connecting.value = true
        _connectError.value = null
        viewModelScope.launch {
            val res = sessionManager.connect(
                targetId = deviceId,
                deviceName = current.name,
                deviceOs = current.os,
                watchOnly = watchOnly,
                password = password,
                toolsOnly = toolsOnly,
                terminalListOnly = terminalListOnly,
                takeover = takeover,
            )
            _connecting.value = false
            val ownedDevice = devices.value.firstOrNull { it.id == deviceId }
            if (ownedDevice != null && !ownedDevice.canRemoteControl) {
                if (res.isSuccess && sessionManager.isConnectedTo(deviceId)) sessionManager.disconnect()
                return@launch
            }
            res.onSuccess { onReady() }
                .onFailure { err ->
                    val error = RcUiErrorCodec.fromThrowable(
                        err,
                        fallbackCode = RcErrorCodes.SESSION_DISCONNECTED,
                        fallbackMessage = AppStrings.get(R.string.detail_err_connect_failed, "连接失败"),
                    )
                    if (!isOccupancyError(error.code) && error.code != RcErrorCodes.SIGNAL_PEER_BUSY) {
                        _connectError.value = error
                        return@onFailure
                    }

                    val offerTakeover = canOfferSessionTakeover(error.code, ownedDevice, takeover)
                    val occupied = isOccupancyError(error.code) || ownedDevice?.busy == true
                    val prompt = if (occupied) {
                        error.copy(
                            message = AppStrings.get(R.string.detail_busy_connection, "目标设备已有活跃的远程控制会话。"),
                            suggestion = if (offerTakeover) {
                                AppStrings.get(R.string.detail_takeover_hint, "接管将断开当前控制端，并建立你的连接。")
                            } else {
                                AppStrings.get(R.string.detail_busy_wait, "请等待当前控制端断开后重试。")
                            },
                            action = RcErrorAction.RETRY,
                        )
                    } else {
                        error.copy(action = RcErrorAction.RETRY)
                    }
                    RcErrorHub.showModal(
                        prompt,
                        actionLabelRes = R.string.detail_takeover.takeIf { offerTakeover },
                        onRetry = {
                            val currentDevice = devices.value.firstOrNull { it.id == deviceId }
                            startSessionAndNavigate(
                                currentDevice ?: current, watchOnly, password, toolsOnly, terminalListOnly,
                                takeover = offerTakeover && canOfferSessionTakeover(error.code, currentDevice, takeover),
                                onReady = onReady,
                            )
                        },
                    )
                }
        }
    }

    fun disconnectToolsSession(deviceId: String) = sessionManager.disconnectToolsSession(deviceId)

    /** Connects without desktop video and enters single-app window mode. */
    fun startAppWindows(device: RemoteDevice, onReady: () -> Unit) {
        startSessionAndNavigate(device, watchOnly = false, toolsOnly = true) {
            sessionManager.windowMode.start()
            onReady()
        }
    }

    fun renameDevice(deviceId: String, alias: String, onDone: (Boolean, String?) -> Unit) {
        viewModelScope.launch {
            runCatching { accountRepository.renameDevice(deviceId, alias) }
                .onSuccess { onDone(true, null) }
                .onFailure { err ->
                    val uiErr = RcUiErrorCodec.fromThrowable(err)
                    onDone(false, uiErr.message.ifBlank { err.message })
                }
        }
    }

    fun clearSavedPassword(deviceId: String) = credentialStore.clear(deviceId)

    fun setAutoUnlock(deviceId: String, enabled: Boolean) = credentialStore.setAutoUnlock(deviceId, enabled)

    private val _savingPassword = MutableStateFlow(false)
    val savingPassword: StateFlow<Boolean> = _savingPassword.asStateFlow()

    private val _passwordError = MutableStateFlow<String?>(null)
    val passwordError: StateFlow<String?> = _passwordError.asStateFlow()

    fun clearPasswordError() {
        _passwordError.value = null
    }

    /**
     * Saves the host's system login password and turns on unlock on connect. A running session to
     * the device checks the password first. Without one it is saved as typed, since opening a
     * session behind the user's back is not acceptable.
     */
    fun saveSystemPassword(deviceId: String, password: String, onSaved: () -> Unit) {
        if (_savingPassword.value) return
        _savingPassword.value = true
        _passwordError.value = null
        viewModelScope.launch {
            val check = sessionManager.verifyDevicePassword(deviceId, password)
            val rejected = when (check) {
                null, PasswordCheck.Verified -> null
                PasswordCheck.TimedOut ->
                    AppStrings.get(R.string.detail_os_password_timeout, "校验超时，请检查网络后重试")
                is PasswordCheck.Rejected -> when {
                    check.invalidPassword ->
                        AppStrings.get(R.string.detail_os_password_wrong, "系统密码错误，请核对后重新输入")
                    else -> check.error?.takeIf { it.isNotBlank() }?.let(NativeErrorLocalizer::localize)
                        ?: AppStrings.get(R.string.detail_os_password_failed, "密码校验失败，请重试")
                }
            }
            val saved = rejected == null && withContext(Dispatchers.IO) { credentialStore.save(deviceId, password) }
            _savingPassword.value = false
            if (!saved) {
                _passwordError.value = rejected
                    ?: AppStrings.get(R.string.detail_os_password_not_saved, "密码保存失败")
                return@launch
            }
            credentialStore.setAutoUnlock(deviceId, true)
            RabbitToast.success(
                if (check == null) {
                    AppStrings.get(R.string.detail_os_password_unverified, "密码已保存，将在下次锁屏连接时验证")
                } else {
                    AppStrings.get(R.string.detail_os_password_verified, "密码校验通过并已保存")
                },
            )
            onSaved()
        }
    }

    fun sendWakeOnLan(deviceId: String, onSuccess: (String) -> Unit) {
        if (_wolSending.value) return
        _wolSending.value = true
        viewModelScope.launch {
            accountRepository.requestWol(deviceId)
                .onSuccess { msg ->
                    _wolSending.value = false
                    onSuccess(msg)
                }
                .onFailure { err ->
                    _wolSending.value = false
                    RcErrorHub.present(
                        RcUiErrorCodec.fromThrowable(err, fallbackCode = RcErrorCodes.WOL_SEND_FAILED),
                    )
                }
        }
    }

    fun removeDevice(deviceId: String, onRemoved: () -> Unit) {
        if (_removing.value) return
        _removing.value = true
        _connectError.value = null
        viewModelScope.launch {
            runCatching { accountRepository.removeDevice(deviceId) }
                .onSuccess {
                    _removing.value = false
                    onRemoved()
                }
                .onFailure { err ->
                    _removing.value = false
                    _connectError.value = RcUiErrorCodec.fromThrowable(
                        err,
                        fallbackCode = RcErrorCodes.COMMON_UNKNOWN,
                        fallbackMessage = AppStrings.get(R.string.detail_err_unbind_failed, "解绑失败"),
                    )
                }
        }
    }
}

private fun isOccupancyError(code: String): Boolean =
    code == "signal.target_in_session" || code == "target_in_session"

internal fun canOfferSessionTakeover(code: String, ownedDevice: RemoteDevice?, alreadyRequested: Boolean): Boolean =
    !alreadyRequested && ownedDevice?.canRemoteControl == true &&
        (isOccupancyError(code) || (code == RcErrorCodes.SIGNAL_PEER_BUSY && ownedDevice.busy))
