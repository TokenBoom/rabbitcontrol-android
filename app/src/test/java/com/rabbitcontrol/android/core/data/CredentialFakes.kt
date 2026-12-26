package com.rabbitcontrol.android.core.data

internal class MemoryStore : KeyValueStore {
    val map = sortedMapOf<String, String>()
    override fun entries(): Map<String, String> = map.toMap()
    override fun put(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }
    override fun clear() = map.clear()
}

/** Seals to `<key generation>|<aad>|<plaintext>`, so a wrong AAD or a destroyed key fails to open. */
internal class FakeBox(private val name: String) : SecretBox {
    var generation = 0
    var broken = false
    override fun seal(plaintext: String, aad: ByteArray): String {
        check(!broken) { "keystore unavailable" }
        return "$name$generation|${String(aad)}|$plaintext"
    }
    override fun open(sealed: String, aad: ByteArray): String? =
        sealed.removePrefix("$name$generation|${String(aad)}|").takeIf { it != sealed }
    override fun destroy() {
        generation++
    }
}
