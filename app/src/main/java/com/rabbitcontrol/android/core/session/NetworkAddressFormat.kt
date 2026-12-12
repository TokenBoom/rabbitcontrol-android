package com.rabbitcontrol.android.core.session

/**
 * Pure-Kotlin IPv6-aware helpers for `host:port` rendering and IPv6 prefix classification,
 * aligned with `rc_client_core::proxy::config::format_authority`.
 */
internal object NetworkAddressFormat {
    /** Joins [host] and [port], wrapping bare IPv6 literals as `[addr]:port`. */
    fun authority(host: String, port: Int): String {
        val trimmed = host.trim()
        return if (trimmed.contains(':') && !trimmed.startsWith('[')) "[$trimmed]:$port" else "$trimmed:$port"
    }

    /** Returns the canonical `/64` network of an IPv6 literal (e.g. `2001:db8:0:1::/64`), or null for non-IPv6 input. */
    fun ipv6Prefix64(host: String): String? {
        val groups = ipv6Groups(host) ?: return null
        return groups.take(4).joinToString(":") { it.toString(16) } + "::/64"
    }

    /** Unique local address `fc00::/7`. */
    fun isIpv6Ula(host: String): Boolean = ipv6Groups(host)?.let { it[0] and 0xfe00 == 0xfc00 } == true

    /** Link-local unicast `fe80::/10`. */
    fun isIpv6LinkLocal(host: String): Boolean = ipv6Groups(host)?.let { it[0] and 0xffc0 == 0xfe80 } == true

    private fun ipv6Groups(host: String): IntArray? {
        val literal = host.trim().trimStart('/').removeSurrounding("[", "]").substringBefore('%').substringBefore('/')
        if (!literal.contains(':')) return null
        val halves = literal.split("::")
        if (halves.size > 2) return null
        val head = tokens(halves[0]) ?: return null
        val tail = (if (halves.size == 2) tokens(halves[1]) else emptyList()) ?: return null
        val explicit = head.size + tail.size
        if (halves.size == 1 && explicit != 8 || halves.size == 2 && explicit > 7) return null
        return (head + List(8 - explicit) { 0 } + tail).toIntArray()
    }

    private fun tokens(part: String): List<Int>? {
        if (part.isEmpty()) return emptyList()
        val raw = part.split(':')
        val out = ArrayList<Int>(raw.size + 1)
        raw.forEachIndexed { i, token ->
            if (i == raw.lastIndex && token.contains('.')) {
                val octets = token.split('.').map { it.toIntOrNull()?.takeIf { v -> v in 0..255 } ?: return null }
                if (octets.size != 4) return null
                out += (octets[0] shl 8) or octets[1]
                out += (octets[2] shl 8) or octets[3]
            } else {
                if (token.length !in 1..4 || !token.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
                out += token.toInt(16)
            }
        }
        return out
    }
}
