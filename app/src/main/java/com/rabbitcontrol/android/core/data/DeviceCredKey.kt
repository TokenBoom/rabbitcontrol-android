package com.rabbitcontrol.android.core.data

/**
 * Kotlin mirror of the key rules in `rc_client_core::auto_unlock`, so a device keeps one saved
 * credential however its code was typed, and the keys match the desktop clients.
 */
internal object DeviceCredKey {
    private const val MAX_BYTES = 128

    /** The nine-digit device code in [raw], ignoring whitespace and dashes. */
    fun parseDeviceId(raw: String): String? {
        val digits = StringBuilder(9)
        for (ch in raw.trim()) {
            if (ch.isWhitespace() || ch == '-') continue
            if (ch !in '0'..'9') return null
            digits.append(ch)
        }
        return digits.toString().takeIf { it.length == 9 && it[0] != '0' }
    }

    fun canonical(deviceKey: String): String? {
        val trimmed = deviceKey.trim()
        return parseDeviceId(trimmed) ?: trimmed.takeIf(::isValid)
    }

    /** The key older builds saved under, when it is not already the canonical one. */
    fun legacyFallback(rawDeviceKey: String, canonical: String): String? =
        rawDeviceKey.trim().takeIf { it != canonical && isValid(it) }

    private fun isValid(key: String) =
        key.isNotEmpty() && key.toByteArray(Charsets.UTF_8).size <= MAX_BYTES && key.none { it.isISOControl() }
}
