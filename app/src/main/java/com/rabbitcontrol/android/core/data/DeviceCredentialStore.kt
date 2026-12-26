package com.rabbitcontrol.android.core.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

@Immutable
data class SavedDeviceCredential(
    val password: String,
    val username: String? = null,
)

internal interface KeyValueStore {
    fun entries(): Map<String, String>
    fun put(key: String, value: String?)
    fun clear()
}

internal interface SecretBox {
    fun seal(plaintext: String, aad: ByteArray): String
    fun open(sealed: String, aad: ByteArray): String?

    /** Deletes the key, which makes everything it sealed unreadable. */
    fun destroy()
}

private class PrefsKeyValueStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun entries() = prefs.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()
    override fun put(key: String, value: String?) = prefs.edit().putString(key, value).apply()
    override fun clear() = prefs.edit().clear().apply()
}

private class KeystoreBox(private val alias: String, private val hardened: Boolean) : SecretBox {
    override fun seal(plaintext: String, aad: ByteArray) = KeystoreCrypto.encrypt(alias, plaintext, aad, hardened)
    override fun open(sealed: String, aad: ByteArray) = KeystoreCrypto.decrypt(alias, sealed, aad)
    override fun destroy() = KeystoreCrypto.deleteKey(alias)
}

/**
 * The host's system login password, saved per device and shared by the remote terminal and desktop
 * unlock, together with the "unlock on connect" switch. Passwords never leave the device.
 */
class DeviceCredentialStore internal constructor(
    private val vault: KeyValueStore,
    private val box: SecretBox,
    private val legacyVault: KeyValueStore,
    private val legacyBox: SecretBox,
) {
    constructor(context: Context) : this(
        PrefsKeyValueStore(context.applicationContext.getSharedPreferences("rc_device_credentials", Context.MODE_PRIVATE)),
        KeystoreBox("rabbitcontrol.device.pw.v2", hardened = true),
        // Terminal passwords saved before the store was shared: raw target ID, AES-128 key.
        PrefsKeyValueStore(context.applicationContext.getSharedPreferences("rc_terminal_passwords", Context.MODE_PRIVATE)),
        KeystoreBox("rabbitcontrol.terminal.pw.v1", hardened = false),
    )

    private val _saved = MutableStateFlow(savedKeys())

    /** Canonical keys ([keyOf]) of the devices with a saved password. */
    val saved: StateFlow<Set<String>> = _saved.asStateFlow()

    private val _autoUnlock = MutableStateFlow(autoUnlockKeys())

    /** Canonical keys ([keyOf]) of the devices that unlock on connect. */
    val autoUnlock: StateFlow<Set<String>> = _autoUnlock.asStateFlow()

    fun keyOf(deviceId: String): String? = DeviceCredKey.canonical(deviceId)

    fun hasPassword(deviceId: String): Boolean = keyOf(deviceId)?.let { it in _saved.value } == true

    fun isAutoUnlockEnabled(deviceId: String): Boolean = keyOf(deviceId)?.let { it in _autoUnlock.value } == true

    @Synchronized
    fun load(deviceId: String): SavedDeviceCredential? {
        val key = keyOf(deviceId) ?: return null
        vault.entries()[PASSWORD + key]?.let { return box.open(it, key.toByteArray())?.let(::decode) }
        for (old in legacyIds(key)) {
            val credential = legacyVault.entries()[PASSWORD + old]
                ?.let { legacyBox.open(it, old.toByteArray()) }
                ?.let(::decode) ?: continue
            save(deviceId, credential.password, credential.username)
            return credential
        }
        return null
    }

    @Synchronized
    fun save(deviceId: String, password: String, username: String? = null): Boolean {
        val key = keyOf(deviceId) ?: return false
        if (password.isEmpty() || password.toByteArray().size > MAX_PASSWORD_BYTES) return false
        val payload = JSONObject().put("password", password)
        username?.trim()?.takeIf { it.isNotEmpty() }?.let { payload.put("username", it) }
        val sealed = runCatching { box.seal(payload.toString(), key.toByteArray()) }.getOrNull() ?: return false
        vault.put(PASSWORD + key, sealed)
        legacyIds(key).forEach { legacyVault.put(PASSWORD + it, null) }
        publish()
        return true
    }

    /** Turning it on needs a saved password. Core keeps at most [MAX_AUTO_UNLOCK] devices, smallest key out first. */
    @Synchronized
    fun setAutoUnlock(deviceId: String, enabled: Boolean): Boolean {
        val key = keyOf(deviceId) ?: return false
        if (enabled && key !in savedKeys()) return false
        val on = autoUnlockKeys()
        if (enabled && key !in on) {
            on.sorted().take((on.size - MAX_AUTO_UNLOCK + 1).coerceAtLeast(0))
                .forEach { vault.put(AUTO_UNLOCK + it, null) }
        }
        vault.put(AUTO_UNLOCK + key, "1".takeIf { enabled })
        publish()
        return true
    }

    @Synchronized
    fun clear(deviceId: String) {
        val key = keyOf(deviceId) ?: return
        vault.put(PASSWORD + key, null)
        vault.put(AUTO_UNLOCK + key, null)
        legacyIds(key).forEach { legacyVault.put(PASSWORD + it, null) }
        publish()
    }

    @Synchronized
    fun clearAll() {
        vault.clear()
        legacyVault.clear()
        runCatching { box.destroy() }
        runCatching { legacyBox.destroy() }
        publish()
    }

    private fun decode(json: String): SavedDeviceCredential? = runCatching {
        val obj = JSONObject(json)
        val password = obj.optString("password").takeIf { it.isNotEmpty() } ?: return null
        SavedDeviceCredential(password, obj.optString("username").takeIf { it.isNotBlank() && it != "null" })
    }.getOrNull()

    private fun idsOf(store: KeyValueStore, prefix: String) =
        store.entries().keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }

    private fun legacyIds(key: String) = idsOf(legacyVault, PASSWORD).filter { keyOf(it) == key }

    private fun savedKeys() = (idsOf(vault, PASSWORD) + idsOf(legacyVault, PASSWORD).mapNotNull(::keyOf)).toSet()

    private fun autoUnlockKeys() = idsOf(vault, AUTO_UNLOCK).toSet()

    private fun publish() {
        _saved.value = savedKeys()
        _autoUnlock.value = autoUnlockKeys()
    }

    private companion object {
        const val PASSWORD = "pw_"
        const val AUTO_UNLOCK = "auto_"
        const val MAX_AUTO_UNLOCK = 64
        const val MAX_PASSWORD_BYTES = 512
    }
}
