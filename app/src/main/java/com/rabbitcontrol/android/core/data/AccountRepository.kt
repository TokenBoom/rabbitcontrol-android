package com.rabbitcontrol.android.core.data

import android.content.Context
import android.net.wifi.WifiManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.rabbitcontrol.android.error.RcErrorCodes
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.error.RcUiErrorCodec
import com.rabbitcontrol.android.core.error.RcUiErrorException
import com.rabbitcontrol.android.core.i18n.AppStrings
import com.rabbitcontrol.android.core.nativebridge.DeviceCertStatusModel
import com.rabbitcontrol.android.core.nativebridge.NativeRuntimeBootstrap
import com.rabbitcontrol.android.core.nativebridge.RemoteDevice
import com.rabbitcontrol.android.core.nativebridge.ServerConfigModel
import com.rabbitcontrol.android.core.nativebridge.SignalStatusSnapshot
import com.rabbitcontrol.android.core.nativebridge.UpnpState
import com.rabbitcontrol.android.core.nativebridge.UpnpStatusModel
import com.rabbitcontrol.android.core.nativebridge.UserProfile
import com.rabbitcontrol.android.core.nativebridge.parseDeviceCertStatus
import com.rabbitcontrol.android.core.nativebridge.parseUpnpStatusPayload
import com.rabbitcontrol.android.core.nativebridge.sortedForDisplay
import com.rabbitcontrol.android.session.Core
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class ServerProbeCheck(
    val healthy: Boolean,
    val latencyMs: Long,
    val status: String,
)

class AccountRepository(
    context: Context,
    private val prefsStore: InteractionPrefsStore = InteractionPrefsStore(context.applicationContext),
    private val credentialStore: DeviceCredentialStore,
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("rabbitcontrol_account", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var tokens: JSONObject? = null
    @Volatile
    private var pendingNativeRestoreJob: Job? = null
    private var upnpMulticastReleaseJob: Job? = null
    private var upnpPollJob: Job? = null
    private var upnpMulticastLock: WifiManager.MulticastLock? = null
    private val appInForeground = MutableStateFlow(true)
    private val backgroundKeepAlive = MutableStateFlow(false)
    private val shouldPollSignal = MutableStateFlow(true)
    private val _servers = MutableStateFlow<List<ServerConfigModel>>(emptyList())
    val servers: StateFlow<List<ServerConfigModel>> = _servers.asStateFlow()

    private val _server = MutableStateFlow<ServerConfigModel?>(null)
    val server: StateFlow<ServerConfigModel?> = _server.asStateFlow()

    private val _savedAccountEmails = MutableStateFlow<Map<String, String>>(emptyMap())
    val savedAccountEmails: StateFlow<Map<String, String>> = _savedAccountEmails.asStateFlow()

    private val _profile = MutableStateFlow<UserProfile?>(null)
    val profile: StateFlow<UserProfile?> = _profile.asStateFlow()

    private val _devices = MutableStateFlow<List<RemoteDevice>>(emptyList())

    private val _signalStatus = MutableStateFlow(SignalStatusSnapshot())
    val signalStatus: StateFlow<SignalStatusSnapshot> = _signalStatus.asStateFlow()

    private val localControl = MutableStateFlow(LocalControlSession())
    val devices: StateFlow<List<RemoteDevice>> =
        combine(_devices, localControl, _signalStatus, _server) { list, local, snap, selected ->
            list.reconcileBusy(selfDeviceId(selected, snap), local)
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _upnpStatus = MutableStateFlow(UpnpStatusModel(enabled = prefsStore.state.value.upnpEnabled))
    val upnpStatus: StateFlow<UpnpStatusModel> = _upnpStatus.asStateFlow()

    private val _kickedNotice = MutableStateFlow<String?>(null)
    val kickedNotice: StateFlow<String?> = _kickedNotice.asStateFlow()

    private val _restored = MutableStateFlow(false)
    val restored: StateFlow<Boolean> = _restored.asStateFlow()

    init {
        migrateLegacyIfNeeded()
        val loaded = loadServers()
        migrateDeviceKeySchemaIfNeeded(loaded)
        _servers.value = loaded
        _server.value = loadActiveServer(loaded)
        _savedAccountEmails.value = loadSavedEmails(loaded)
        startSignalPoller()
        startDevicePresenceWatcher()
    }

    fun onLocalSessionChanged(targetId: String, active: Boolean) {
        localControl.value = LocalControlSession(targetId, active)
    }

    private fun selfDeviceId(selected: ServerConfigModel?, snap: SignalStatusSnapshot): String? =
        snap.deviceId?.takeIf { it.isNotBlank() }
            ?: selected?.let { prefs.getString(deviceIdKey(it), null) }

    private fun startDevicePresenceWatcher() {
        scope.launch {
            watchDevicePresence(
                combine(appInForeground, _profile, _devices, localControl) { foreground, prof, list, local ->
                    PresenceWatchState(
                        enabled = foreground && prof?.needsPassword == false,
                        anyBusy = list.any { it.busy },
                        local = local,
                    )
                },
            ) { refreshDevices() }
        }
    }

    fun onAppForegroundChanged(inForeground: Boolean) {
        appInForeground.value = inForeground
        shouldPollSignal.value = inForeground || backgroundKeepAlive.value
    }

    fun setBackgroundKeepAlive(keepAlive: Boolean) {
        backgroundKeepAlive.value = keepAlive
        shouldPollSignal.value = appInForeground.value || keepAlive
    }

    private fun startSignalPoller() {
        scope.launch {
            NativeRuntimeBootstrap.ensureReady(appContext)
            var ticks = 0
            while (isActive) {
                shouldPollSignal.first { it }
                ticks += 1
                runCatching {
                    val rawStr = Core.pollSignalEvents()
                    if (rawStr != null) {
                        val raw = JSONObject(rawStr)
                        val snapObj = raw.optJSONObject("snapshot")
                        if (snapObj != null) {
                            val snap = SignalStatusSnapshot(
                                enabled = snapObj.optBoolean("enabled", false),
                                state = snapObj.optString("state", "disabled"),
                                deviceId = snapObj.optString("deviceId", snapObj.optString("device_id"))
                                    .takeIf { it.isNotBlank() && it != "null" },
                                deviceIdFormatted = snapObj.optString("deviceIdFormatted", snapObj.optString("device_id_formatted"))
                                    .takeIf { it.isNotBlank() && it != "null" },
                                lastError = snapObj.optString("errorMessage", snapObj.optString("last_error"))
                                    .takeIf { it.isNotBlank() && it != "null" },
                            )
                            val prev = _signalStatus.value
                            if (snap != prev) {
                                _signalStatus.value = snap
                                if (snap.state == "connected" || snap.state == "disabled") {
                                    if (prefsStore.state.value.upnpEnabled && snap.state == "connected") {
                                        acquireUpnpMulticastLockTemporarily()
                                    }
                                    scope.launch {
                                        refreshUpnpStatus()
                                    }
                                }
                            }
                            val active = _server.value
                            if (!snap.deviceId.isNullOrBlank() && active != null) {
                                if (snap.deviceId != prev.deviceId) {
                                    prefs.edit().putString(deviceIdKey(active), snap.deviceId).apply()
                                    _devices.value = _devices.value.filterNot { it.id == snap.deviceId }
                                }
                                val legacyId = prefs.getString(legacyDeviceIdKey(active), null)
                                if (!legacyId.isNullOrBlank()) {
                                    prefs.edit().remove(legacyDeviceIdKey(active)).apply()
                                    if (legacyId != snap.deviceId) {
                                        scope.launch {
                                            runCatching { removeDevice(legacyId) }
                                        }
                                    }
                                }
                            }
                        }
                        val rotatedTokens = raw.optJSONObject("sessionTokens")
                        val active = _server.value
                        if (rotatedTokens != null && active != null) {
                            val curRefresh = tokens?.optString("refresh_token")
                            val newRefresh = rotatedTokens.optString("refresh_token")
                            if (newRefresh.isNotBlank() && newRefresh != curRefresh) {
                                runCatching { saveTokens(rotatedTokens, active) }
                            }
                        }
                        val events = raw.optJSONArray("events")
                        if (events != null && events.length() > 0) {
                            for (i in 0 until events.length()) {
                                val ev = events.getJSONObject(i)
                                when (ev.optString("kind")) {
                                    "device_status" -> {
                                        val did = ev.optString("device_id")
                                        val online = ev.optBoolean("online")
                                        val allowAssist = ev.optBoolean("allow_remote_assist")
                                        val alias = ev.optString("alias")
                                        val hostname = ev.optString("hostname")
                                        val os = ev.optString("os")
                                        val osNorm = os.lowercase()
                                        val defaultControl = !osNorm.contains("android") && !osNorm.contains("ios")
                                        val allowControl = if (ev.has("allow_remote_control") && !ev.isNull("allow_remote_control")) {
                                            ev.optBoolean("allow_remote_control", defaultControl)
                                        } else {
                                            defaultControl
                                        }
                                        _devices.value = _devices.value.map { d ->
                                            if (d.id == did) {
                                                val effOs = os.ifBlank { d.os }
                                                d.copy(
                                                    online = online,
                                                    allowRemoteAssist = allowAssist,
                                                    allowRemoteControl = if (ev.has("allow_remote_control") && !ev.isNull("allow_remote_control")) {
                                                        allowControl
                                                    } else if (os.isNotBlank()) {
                                                        allowControl
                                                    } else {
                                                        d.allowRemoteControl
                                                    },
                                                    name = alias.ifBlank { hostname.ifBlank { d.name } },
                                                    os = effOs,
                                                )
                                            } else {
                                                d
                                            }
                                        }
                                    }
                                    "device_wol_status" -> {
                                        val did = ev.optString("device_id")
                                        val online = ev.optBoolean("online")
                                        val wolCapable = ev.optBoolean("wol_capable")
                                        _devices.value = _devices.value.map { d ->
                                            if (d.id == did) {
                                                d.copy(online = online, wolCapable = wolCapable)
                                            } else {
                                                d
                                            }
                                        }
                                    }
                                    "kicked" -> {
                                        credentialStore.clearAll()
                                        val reason = ev.optString("reason")
                                        if (reason.isNotBlank()) {
                                            _kickedNotice.value = reason
                                        }
                                    }
                                }
                            }
                        }
                        val wolMap = raw.optJSONObject("wolCapableMap")
                        if (wolMap != null) {
                            _devices.value = _devices.value.map { d ->
                                if (wolMap.has(d.id)) {
                                    d.copy(wolCapable = wolMap.optBoolean(d.id, d.wolCapable))
                                } else {
                                    d
                                }
                            }
                        }
                    }
                }
                val curUpnp = _upnpStatus.value
                val shouldPollUpnp = (curUpnp.enabled && curUpnp.state == UpnpState.Discovering && ticks % 2 == 0) ||
                    (prefsStore.state.value.upnpEnabled && _signalStatus.value.state == "connected" && ticks % 10 == 0)
                if (shouldPollUpnp) {
                    runCatching {
                        val parsed = parseUpnpStatusPayload(Core.getUpnpStatus())
                        if (parsed != _upnpStatus.value) {
                            _upnpStatus.value = parsed
                        }
                    }
                }
                delay(500L)
            }
        }
    }

    fun dismissKickedNotice() {
        _kickedNotice.value = null
    }

    private fun storageSuffix(serverId: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(serverId.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    private fun tokenKey(s: ServerConfigModel) = "tokens_${storageSuffix(s.id)}"
    private fun deviceIdKey(s: ServerConfigModel) = "self_device_id_${storageSuffix(s.id)}"
    private fun legacyDeviceIdKey(s: ServerConfigModel) = "legacy_self_device_id_${storageSuffix(s.id)}"
    private fun emailKey(s: ServerConfigModel) = "email_${storageSuffix(s.id)}"

    private fun migrateDeviceKeySchemaIfNeeded(servers: List<ServerConfigModel>) {
        if (prefs.getInt(KEY_DEVICE_KEY_SCHEMA, 0) >= DEVICE_KEY_SCHEMA_STABLE_ANDROID_ID) return
        val editor = prefs.edit()
        for (srv in servers) {
            val prevId = prefs.getString(deviceIdKey(srv), null)
            if (!prevId.isNullOrBlank()) {
                editor.putString(legacyDeviceIdKey(srv), prevId)
                editor.remove(deviceIdKey(srv))
            }
        }
        editor.putInt(KEY_DEVICE_KEY_SCHEMA, DEVICE_KEY_SCHEMA_STABLE_ANDROID_ID)
        editor.commit()
    }

    private fun ServerConfigModel.toJson(): JSONObject = JSONObject()
        .put("address", address)
        .put("pin", fingerprint)
        .put("ca", caPem)
        .put("name", name)
        .put("allowRegistration", allowRegistration)
        .put("authPubkeyHex", authPubkeyHex)
        .put("apiPort", apiPort)
        .put("signalPort", signalPort)
        .put("relayPort", relayPort)

    private fun parseServerJson(obj: JSONObject): ServerConfigModel? = runCatching {
        ServerConfigModel(
            address = obj.getString("address"),
            fingerprint = obj.getString("pin"),
            caPem = obj.getString("ca"),
            name = obj.optString("name", ""),
            allowRegistration = obj.optBoolean("allowRegistration", true),
            authPubkeyHex = obj.optString("authPubkeyHex", ""),
            apiPort = obj.optInt("apiPort", ServerConfigModel.DEFAULT_API_PORT)
                .takeIf { it in 1..65535 } ?: ServerConfigModel.DEFAULT_API_PORT,
            signalPort = obj.optInt("signalPort", ServerConfigModel.DEFAULT_SIGNAL_PORT)
                .takeIf { it in 1..65535 } ?: ServerConfigModel.DEFAULT_SIGNAL_PORT,
            relayPort = obj.optInt("relayPort", ServerConfigModel.DEFAULT_RELAY_PORT)
                .takeIf { it in 1..65535 } ?: ServerConfigModel.DEFAULT_RELAY_PORT,
        )
    }.getOrNull()

    private fun migrateLegacyIfNeeded() {
        if (prefs.contains(KEY_SERVERS_V2)) return
        val legacyRaw = prefs.getString("server", null) ?: return
        val legacy = runCatching { parseServerJson(JSONObject(legacyRaw)) }.getOrNull() ?: return
        val editor = prefs.edit()
        editor.putString(KEY_SERVERS_V2, JSONArray().put(legacy.toJson()).toString())
        editor.putString(KEY_ACTIVE_SERVER_ID, legacy.id)
        prefs.getString("tokens", null)?.let { editor.putString(tokenKey(legacy), it) }
        prefs.getString("self_device_id", null)?.let { editor.putString(deviceIdKey(legacy), it) }
        editor.commit()
    }

    private fun loadServers(): List<ServerConfigModel> {
        val raw = prefs.getString(KEY_SERVERS_V2, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    parseServerJson(arr.getJSONObject(i))?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persistServers(list: List<ServerConfigModel>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_SERVERS_V2, arr.toString()).commit()
        _servers.value = list
        _savedAccountEmails.value = loadSavedEmails(list)
    }

    private fun loadActiveServer(list: List<ServerConfigModel>): ServerConfigModel? {
        if (list.isEmpty()) return null
        val activeId = prefs.getString(KEY_ACTIVE_SERVER_ID, null)
        return list.firstOrNull { it.id == activeId } ?: list.first()
    }

    private fun loadSavedEmails(list: List<ServerConfigModel>): Map<String, String> =
        buildMap {
            for (srv in list) {
                val email = prefs.getString(emailKey(srv), null)
                if (!email.isNullOrBlank()) put(srv.id, email)
            }
        }

    private fun parseProfile(tok: JSONObject?): UserProfile? = tok?.optJSONObject("user")?.let {
        UserProfile(
            id = it.getString("id"),
            email = it.getString("email"),
            name = it.optString("display_name"),
            needsPassword = it.optBoolean("must_change_password"),
        )
    }

    suspend fun restore(): Unit = withContext(Dispatchers.IO) {
        try {
            val list = loadServers()
            _servers.value = list
            val selected = loadActiveServer(list)
            _server.value = selected
            _savedAccountEmails.value = loadSavedEmails(list)
            if (selected == null) {
                tokens = null
                _profile.value = null
                return@withContext
            }
            restoreForServer(selected)
        } finally {
            _restored.value = true
        }
    }

    private fun restoreForServer(selected: ServerConfigModel): Boolean {
        val encrypted = prefs.getString(tokenKey(selected), null)
        if (encrypted == null) {
            tokens = null
            _profile.value = null
            return false
        }
        return try {
            val parts = encrypted.split('.', limit = 2)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
            cipher.updateAAD(serverIdentity(selected))
            val json = String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), Charsets.UTF_8)
            val parsed = JSONObject(json)
            tokens = parsed
            val prof = parseProfile(parsed)
            _profile.value = prof
            if (prof != null && prefs.getString(emailKey(selected), null).isNullOrBlank()) {
                prefs.edit().putString(emailKey(selected), prof.email).apply()
                _savedAccountEmails.value = loadSavedEmails(_servers.value)
            }
            android.util.Log.i(
                "RC_DIAG",
                "restore decrypted ok: server=${selected.address} profile=${prof?.email} needsPwd=${prof?.needsPassword}",
            )

            val req = JSONObject()
                .put("action", "restore")
                .put("address", selected.address)
                .put("pin", selected.fingerprint)
                .put("ca", selected.caPem)
                .put("apiPort", selected.apiPort)
                .put("signalPort", selected.signalPort)
                .put("relayPort", selected.relayPort)
                .put("tokens", parsed)
            if (selected.authPubkeyHex.isNotBlank()) req.put("authPubkeyHex", selected.authPubkeyHex)
            prefs.getString(deviceIdKey(selected), null)?.let { req.put("deviceId", it) }

            // Sync tokens into Native Rust asynchronously so SplashScreen dismisses immediately
            val reqJson = req.toString()
            pendingNativeRestoreJob?.cancel()
            pendingNativeRestoreJob = scope.launch {
                NativeRuntimeBootstrap.ensureReady(appContext)
                runCatching { Core.account(reqJson) }
                    .onFailure { android.util.Log.e("RC_DIAG", "Core.account(restore) failed", it) }
            }
            prof != null
        } catch (e: Exception) {
            android.util.Log.e("RC_DIAG", "restoreForServer(${selected.address}) failed", e)
            clearLoginFor(selected)
            false
        }
    }

    suspend fun refreshUpnpStatus(): UpnpStatusModel = withContext(Dispatchers.IO) {
        NativeRuntimeBootstrap.ensureReady(appContext)
        val parsed = runCatching {
            parseUpnpStatusPayload(Core.getUpnpStatus())
        }.getOrElse {
            UpnpStatusModel(enabled = prefsStore.state.value.upnpEnabled)
        }
        _upnpStatus.value = parsed
        if (parsed.enabled && parsed.state == UpnpState.Discovering) {
            pollUpnpUntilSettled()
        }
        parsed
    }

    suspend fun setUpnpEnabled(enabled: Boolean): Result<UpnpStatusModel> = withContext(Dispatchers.IO) {
        runCatching {
            NativeRuntimeBootstrap.ensureReady(appContext)
            prefsStore.update { it.copy(upnpEnabled = enabled) }
            if (enabled) {
                acquireUpnpMulticastLockTemporarily()
            } else {
                upnpPollJob?.cancel()
                upnpPollJob = null
                releaseUpnpMulticastLock()
            }
            val parsed = parseUpnpStatusPayload(Core.setUpnpEnabled(enabled))
            _upnpStatus.value = parsed
            if (parsed.enabled && parsed.state == UpnpState.Discovering) {
                pollUpnpUntilSettled()
            }
            parsed
        }
    }

    private fun pollUpnpUntilSettled() {
        if (upnpPollJob?.isActive == true) return
        upnpPollJob = scope.launch {
            repeat(20) {
                delay(1_000L)
                val parsed = runCatching { parseUpnpStatusPayload(Core.getUpnpStatus()) }.getOrNull()
                    ?: return@launch
                _upnpStatus.value = parsed
                if (!parsed.enabled || parsed.state != UpnpState.Discovering) {
                    return@launch
                }
            }
        }
    }

    private fun acquireUpnpMulticastLockTemporarily() {
        upnpMulticastReleaseJob?.cancel()
        runCatching {
            val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return@runCatching
            val lock = upnpMulticastLock ?: wm.createMulticastLock("rabbitcontrol:upnp").apply {
                setReferenceCounted(false)
                upnpMulticastLock = this
            }
            if (!lock.isHeld) {
                lock.acquire()
            }
        }
        upnpMulticastReleaseJob = scope.launch {
            delay(8_000L)
            releaseUpnpMulticastLock()
        }
    }

    private fun releaseUpnpMulticastLock() {
        upnpMulticastReleaseJob?.cancel()
        upnpMulticastReleaseJob = null
        runCatching {
            upnpMulticastLock?.let { lock ->
                if (lock.isHeld) lock.release()
            }
        }
    }

    suspend fun probeServer(
        address: String,
        expectedPin: String,
        name: String = "",
        apiPort: Int? = null,
        signalPort: Int = ServerConfigModel.DEFAULT_SIGNAL_PORT,
        relayPort: Int = ServerConfigModel.DEFAULT_RELAY_PORT,
    ): Pair<ServerConfigModel, String> = withContext(Dispatchers.IO) {
        val known = _servers.value.firstOrNull { it.address.equals(address, ignoreCase = true) }
        val req = JSONObject()
            .put("action", "probe")
            .put("address", address)
            .put("pin", expectedPin.ifBlank { known?.fingerprint.orEmpty() })
        if (apiPort != null) {
            req.put("apiPort", apiPort)
        }
        NativeRuntimeBootstrap.ensureReady(appContext)
        val response = JSONObject(Core.account(req.toString()))
        val resolvedApiPort = response.optInt("apiPort", apiPort ?: ServerConfigModel.DEFAULT_API_PORT)
            .takeIf { it in 1..65535 } ?: ServerConfigModel.DEFAULT_API_PORT
        val model = ServerConfigModel(
            address = address,
            fingerprint = response.getString("caSha256"),
            caPem = response.getString("caPem"),
            name = name.trim(),
            allowRegistration = response.optBoolean("allowRegistration", true),
            authPubkeyHex = response.optString("authPubkeyHex", ""),
            apiPort = resolvedApiPort,
            signalPort = signalPort.takeIf { it in 1..65535 } ?: ServerConfigModel.DEFAULT_SIGNAL_PORT,
            relayPort = relayPort.takeIf { it in 1..65535 } ?: ServerConfigModel.DEFAULT_RELAY_PORT,
        )
        val health = if (response.getString("status") == "ok") {
            AppStrings.get(R.string.repo_health_ok, "连接正常")
        } else {
            AppStrings.get(R.string.repo_health_abnormal, "服务状态异常")
        }
        val report = "$health · ${response.getLong("elapsedMs")} ms"
        model to report
    }

    /** Tests connectivity and latency to [target] without modifying active session or saved tokens. */
    suspend fun testServerConnection(target: ServerConfigModel): ServerProbeCheck =
        withContext(Dispatchers.IO) {
            val req = JSONObject()
                .put("action", "probe")
                .put("address", target.address)
                .put("pin", target.fingerprint)
                .put("apiPort", target.apiPort)
            NativeRuntimeBootstrap.ensureReady(appContext)
        val response = JSONObject(Core.account(req.toString()))
            val status = response.optString("status", "ok")
            ServerProbeCheck(
                healthy = status == "ok",
                latencyMs = response.optLong("elapsedMs", 0L),
                status = status,
            )
        }

    /** Upserts [selected] into the saved servers list, switches to it, and returns true if login was restored. */
    suspend fun saveServer(selected: ServerConfigModel, replaceTargetId: String? = null): Boolean =
        withContext(Dispatchers.IO) {
            val existingIdx = _servers.value.indexOfFirst {
                (replaceTargetId != null && it.id == replaceTargetId) ||
                    it.address.equals(selected.address, ignoreCase = true)
            }
            val updated = _servers.value.toMutableList()
            if (existingIdx >= 0) {
                val prev = updated[existingIdx]
                if (prev.id != selected.id) {
                    prefs.edit()
                        .remove(tokenKey(prev))
                        .remove(deviceIdKey(prev))
                        .remove(legacyDeviceIdKey(prev))
                        .remove(emailKey(prev))
                        .apply()
                }
                updated[existingIdx] = selected
            } else {
                updated.add(selected)
            }
            persistServers(updated)
            switchServer(selected)
        }

    /** Updates metadata and non-API ports for an existing server without re-probing or clearing login tokens. */
    suspend fun updateServerMetadata(
        original: ServerConfigModel,
        name: String,
        signalPort: Int,
        relayPort: Int,
    ) = withContext(Dispatchers.IO) {
        val next = original.copy(
            name = name.trim(),
            signalPort = signalPort.takeIf { it in 1..65535 } ?: ServerConfigModel.DEFAULT_SIGNAL_PORT,
            relayPort = relayPort.takeIf { it in 1..65535 } ?: ServerConfigModel.DEFAULT_RELAY_PORT,
        )
        val updated = _servers.value.map { if (it.id == original.id) next else it }
        persistServers(updated)
        if (_server.value?.id == original.id) {
            _server.value = next
            val currentTokens = tokens
            if (currentTokens != null) {
                val syncReq = JSONObject()
                    .put("action", "restore")
                    .put("address", next.address)
                    .put("pin", next.fingerprint)
                    .put("ca", next.caPem)
                    .put("apiPort", next.apiPort)
                    .put("signalPort", next.signalPort)
                    .put("relayPort", next.relayPort)
                    .put("tokens", currentTokens)
                if (next.authPubkeyHex.isNotBlank()) syncReq.put("authPubkeyHex", next.authPubkeyHex)
                prefs.getString(deviceIdKey(next), null)?.let { syncReq.put("deviceId", it) }
                runCatching { Core.account(syncReq.toString()) }
            }
        }
    }

    /** Switches active server, stops previous signal/session, and attempts to restore saved tokens for [target]. */
    suspend fun switchServer(target: ServerConfigModel): Boolean = withContext(Dispatchers.IO) {
        pendingNativeRestoreJob?.cancel()
        NativeRuntimeBootstrap.ensureReady(appContext)
        runCatching { Core.account(JSONObject().put("action", "disconnect").toString()) }
        // Saving the active server's settings also lands here and must not forget its devices.
        if (_server.value?.id != target.id) credentialStore.clearAll()
        prefs.edit().putString(KEY_ACTIVE_SERVER_ID, target.id).commit()
        tokens = null
        _profile.value = null
        _devices.value = emptyList()
        _server.value = target
        restoreForServer(target)
    }

    suspend fun removeServer(target: ServerConfigModel) = withContext(Dispatchers.IO) {
        val wasActive = _server.value?.id == target.id
        prefs.edit()
            .remove(tokenKey(target))
            .remove(deviceIdKey(target))
            .remove(legacyDeviceIdKey(target))
            .remove(emailKey(target))
            .commit()
        val remaining = _servers.value.filterNot { it.id == target.id }
        persistServers(remaining)
        if (wasActive) {
            val next = remaining.firstOrNull()
            if (next != null) {
                switchServer(next)
            } else {
                runCatching { Core.account(JSONObject().put("action", "disconnect").toString()) }
                credentialStore.clearAll()
                prefs.edit().remove(KEY_ACTIVE_SERVER_ID).commit()
                tokens = null
                _profile.value = null
                _devices.value = emptyList()
                _server.value = null
            }
        }
    }

    suspend fun fetchAuthConfig(target: ServerConfigModel): Boolean = withContext(Dispatchers.IO) {
        val resp = request("auth_config", target)
        val allowReg = resp.optBoolean("allowRegistration", true)
        val fetchedPubkey = resp.optString("authPubkeyHex", "").takeIf { it.isNotBlank() && it != "null" }
        val nextPubkey = target.authPubkeyHex.ifBlank { fetchedPubkey.orEmpty() }
        if (target.allowRegistration != allowReg || target.authPubkeyHex != nextPubkey) {
            val updatedTarget = target.copy(allowRegistration = allowReg, authPubkeyHex = nextPubkey)
            val nextList = _servers.value.map { if (it.id == target.id) updatedTarget else it }
            persistServers(nextList)
            if (_server.value?.id == target.id) {
                _server.value = updatedTarget
            }
        }
        allowReg
    }

    suspend fun login(email: String, password: String): UserProfile = withContext(Dispatchers.IO) {
        val selected = checkNotNull(_server.value) {
            AppStrings.get(R.string.repo_err_no_server, "请先配置服务器")
        }
        val response = request("login", selected, "email" to email, "password" to password)
        check(response.optJSONObject("user") != null) {
            AppStrings.get(R.string.repo_err_no_user, "服务器没有返回账号信息")
        }
        response.optJSONObject("device")?.optString("device_id")?.takeIf { it.isNotBlank() }?.let { did ->
            prefs.edit().putString(deviceIdKey(selected), did).apply()
        }
        saveTokens(response, selected)
        checkNotNull(_profile.value)
    }

    suspend fun register(email: String, displayName: String, password: String): UserProfile =
        withContext(Dispatchers.IO) {
            val selected = checkNotNull(_server.value) {
                AppStrings.get(R.string.repo_err_no_server, "请先配置服务器")
            }
            val args = mutableListOf("email" to email, "password" to password)
            if (displayName.isNotBlank()) {
                args.add("displayName" to displayName.trim())
            }
            val response = request("register", selected, *args.toTypedArray())
            check(response.optJSONObject("user") != null) {
                AppStrings.get(R.string.repo_err_no_user, "服务器没有返回账号信息")
            }
            response.optJSONObject("device")?.optString("device_id")?.takeIf { it.isNotBlank() }?.let { did ->
                prefs.edit().putString(deviceIdKey(selected), did).apply()
            }
            saveTokens(response, selected)
            checkNotNull(_profile.value)
        }

    suspend fun refreshDevices(): List<RemoteDevice> = withContext(Dispatchers.IO) {
        pendingNativeRestoreJob?.join()
        val selected = checkNotNull(_server.value) {
            AppStrings.get(R.string.repo_err_no_server, "请先配置服务器")
        }
        val raw = authenticated {
            request("devices", selected, "access" to it.getString("access_token"))
        }.getJSONArray("devices")
        val selfId = selfDeviceId(selected, _signalStatus.value)
        val list = List(raw.length()) { index ->
            val item = raw.getJSONObject(index)
            val id = item.getString("device_id")
            val os = item.optString("os")
            val osNorm = os.lowercase()
            val defaultControl = !osNorm.contains("android") && !osNorm.contains("ios")
            val allowControl = if (item.has("allow_remote_control") && !item.isNull("allow_remote_control")) {
                item.optBoolean("allow_remote_control", defaultControl)
            } else {
                defaultControl
            }
            RemoteDevice(
                id = id,
                name = item.optString("alias").ifBlank { item.optString("hostname").ifBlank { id } },
                os = os,
                online = item.optBoolean("online"),
                busy = item.optBoolean("in_session"),
                disabled = item.optBoolean("disabled"),
                allowRemoteAssist = item.optBoolean("allow_remote_assist"),
                allowRemoteControl = allowControl,
                wolCapable = item.optBoolean("wol_capable", false),
                activeControllerIds = parseActiveControllerIds(item),
            )
        }.filter { it.id != selfId }
        android.util.Log.i(
            "RC_DIAG",
            "refreshDevices got ${raw.length()} items inSession=${list.filter { it.busy }.map { "${it.id}<-${it.activeControllerIds}" }}",
        )
        val sorted = list.sortedForDisplay()
        _devices.value = sorted
        sorted
    }

    suspend fun requestWol(deviceId: String): Result<String> = withContext(Dispatchers.IO) {
        NativeRuntimeBootstrap.ensureReady(appContext)
        runCatching {
            val resp = JSONObject(Core.requestWol(deviceId))
            if (resp.optBoolean("ok", false)) {
                resp.optString("message").takeIf { it.isNotBlank() }
                    ?: AppStrings.get(R.string.wol_sent_success, "已发送远程开机指令")
            } else {
                val uiErr = RcUiErrorCodec.fromJsonObject(resp.optJSONObject("ui_error"))
                    ?: RcUiErrorCodec.resolvePlatformError(
                        code = resp.optString("code").ifBlank { RcErrorCodes.WOL_SEND_FAILED },
                        detail = resp.optString("message").takeIf { it.isNotBlank() },
                    )
                throw RcUiErrorException(uiErr)
            }
        }.recoverCatching { err ->
            if (err is RcUiErrorException) throw err
            throw RcUiErrorException(
                RcUiErrorCodec.fromThrowable(err, fallbackCode = RcErrorCodes.WOL_SEND_FAILED),
                err,
            )
        }
    }

    suspend fun removeDevice(deviceId: String): Unit = withContext(Dispatchers.IO) {
        val selected = checkNotNull(_server.value) {
            AppStrings.get(R.string.repo_err_no_server, "请先配置服务器")
        }
        authenticated {
            request(
                "remove_device",
                selected,
                "access" to it.getString("access_token"),
                "targetDeviceId" to deviceId,
            )
        }
        _devices.value = _devices.value.filterNot { it.id == deviceId }
        credentialStore.clear(deviceId)
    }

    suspend fun renameDevice(deviceId: String, alias: String): RemoteDevice = withContext(Dispatchers.IO) {
        val selected = checkNotNull(_server.value) {
            AppStrings.get(R.string.repo_err_no_server, "请先配置服务器")
        }
        val cleanAlias = alias.trim()
        require(cleanAlias.isNotEmpty()) {
            AppStrings.get(R.string.device_rename_empty_err, "备注名不能为空")
        }
        val resp = authenticated {
            request(
                "rename_device",
                selected,
                "access" to it.getString("access_token"),
                "targetDeviceId" to deviceId,
                "alias" to cleanAlias,
            )
        }
        val devObj = resp.optJSONObject("device")
        val updatedName = devObj?.optString("alias")?.takeIf { it.isNotBlank() } ?: cleanAlias
        var resultDevice: RemoteDevice? = null
        _devices.value = _devices.value.map { d ->
            if (d.id == deviceId) {
                val updated = d.copy(name = updatedName)
                resultDevice = updated
                updated
            } else {
                d
            }
        }.sortedForDisplay()
        resultDevice ?: RemoteDevice(
            id = deviceId,
            name = updatedName,
            os = devObj?.optString("os").orEmpty(),
            online = devObj?.optBoolean("online") ?: false,
            busy = devObj?.optBoolean("in_session") ?: false,
            disabled = devObj?.optBoolean("disabled") ?: false,
            allowRemoteAssist = devObj?.optBoolean("allow_remote_assist") ?: false,
            allowRemoteControl = devObj?.optBoolean("allow_remote_control", true) ?: true,
            wolCapable = devObj?.optBoolean("wol_capable", false) ?: false,
        )
    }

    suspend fun getDeviceCertStatus(): DeviceCertStatusModel = withContext(Dispatchers.IO) {
        NativeRuntimeBootstrap.ensureReady(appContext)
        val resp = JSONObject(Core.account(JSONObject().put("action", "cert_status").toString()))
        parseDeviceCertStatus(resp)
    }

    suspend fun renewDeviceCert(): DeviceCertStatusModel = withContext(Dispatchers.IO) {
        val selected = checkNotNull(_server.value) {
            AppStrings.get(R.string.repo_err_no_server, "请先配置服务器")
        }
        val resp = authenticated {
            request(
                "renew_cert",
                selected,
                "access" to it.getString("access_token"),
            )
        }
        parseDeviceCertStatus(resp)
    }

    suspend fun changePassword(current: String, replacement: String): UserProfile = withContext(Dispatchers.IO) {
        val selected = checkNotNull(_server.value) {
            AppStrings.get(R.string.repo_err_no_server, "请先配置服务器")
        }
        val changed = authenticated {
            request(
                "password",
                selected,
                "access" to it.getString("access_token"),
                "password" to current,
                "replacement" to replacement,
            )
        }
        saveTokens(changed, selected)
        checkNotNull(_profile.value)
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        val selected = _server.value
        val current = tokens
        if (current != null && selected != null) {
            runCatching {
                request(
                    "logout",
                    selected,
                    "access" to current.getString("access_token"),
                    "refresh" to current.getString("refresh_token"),
                )
            }
        }
        selected?.let { clearLoginFor(it) }
    }

    private fun clearLoginFor(target: ServerConfigModel) {
        if (_server.value?.id == target.id) {
            tokens = null
            _profile.value = null
            _devices.value = emptyList()
            credentialStore.clearAll()
        }
        prefs.edit()
            .remove(tokenKey(target))
            .remove(deviceIdKey(target))
            .remove(legacyDeviceIdKey(target))
            .remove(emailKey(target))
            .commit()
        _savedAccountEmails.value = loadSavedEmails(_servers.value)
    }

    private fun <T> authenticated(action: (JSONObject) -> T): T {
        val selected = checkNotNull(_server.value) {
            AppStrings.get(R.string.repo_err_no_server, "请先配置服务器")
        }
        val current = checkNotNull(tokens) {
            AppStrings.get(R.string.repo_err_not_logged_in, "请先登录")
        }
        try {
            return action(current)
        } catch (_: SecurityException) {
            val refreshed = try {
                request("refresh", selected, "refresh" to current.getString("refresh_token"))
            } catch (expired: SecurityException) {
                clearLoginFor(selected)
                throw expired
            }
            if (refreshed.optJSONObject("user") == null && current.has("user")) {
                refreshed.put("user", current.getJSONObject("user"))
            }
            saveTokens(refreshed, selected)
            val syncReq = JSONObject()
                .put("action", "restore")
                .put("address", selected.address)
                .put("pin", selected.fingerprint)
                .put("ca", selected.caPem)
                .put("apiPort", selected.apiPort)
                .put("signalPort", selected.signalPort)
                .put("relayPort", selected.relayPort)
                .put("tokens", refreshed)
            prefs.getString(deviceIdKey(selected), null)?.let { syncReq.put("deviceId", it) }
            runCatching { Core.account(syncReq.toString()) }
            return action(refreshed)
        }
    }

    private fun request(action: String, selected: ServerConfigModel?, vararg args: Pair<String, String>): JSONObject {
        NativeRuntimeBootstrap.ensureReady(appContext)
        val req = JSONObject().put("action", action)
        selected?.let {
            req.put("address", it.address)
                .put("ca", it.caPem)
                .put("pin", it.fingerprint)
                .put("apiPort", it.apiPort)
                .put("signalPort", it.signalPort)
                .put("relayPort", it.relayPort)
            if (it.authPubkeyHex.isNotBlank()) req.put("authPubkeyHex", it.authPubkeyHex)
            prefs.getString(deviceIdKey(it), null)?.let { did -> req.put("deviceId", did) }
        }
        args.forEach { (key, value) -> req.put(key, value) }
        return JSONObject(Core.account(req.toString()))
    }

    private fun saveTokens(response: JSONObject, selected: ServerConfigModel) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(serverIdentity(selected))
        val encrypted = cipher.doFinal(response.toString().toByteArray(Charsets.UTF_8))
        val encoded = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + "." +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
        val prof = parseProfile(response)
        val editor = prefs.edit().putString(tokenKey(selected), encoded)
        if (prof != null) {
            editor.putString(emailKey(selected), prof.email)
        }
        check(editor.commit()) {
            AppStrings.get(R.string.repo_err_save_account, "无法保存本机账号配置")
        }
        if (_server.value?.id == selected.id) {
            tokens = response
            _profile.value = prof
        }
        _savedAccountEmails.value = loadSavedEmails(_servers.value)
    }

    private fun serverIdentity(selected: ServerConfigModel) =
        "${selected.address}\n${selected.fingerprint}".toByteArray(Charsets.UTF_8)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    private companion object {
        const val KEY_ALIAS = "rabbitcontrol.account.v1"
        const val KEY_SERVERS_V2 = "servers_v2"
        const val KEY_ACTIVE_SERVER_ID = "active_server_id"
        const val KEY_DEVICE_KEY_SCHEMA = "device_key_schema_v"
        const val DEVICE_KEY_SCHEMA_STABLE_ANDROID_ID = 2
    }
}
