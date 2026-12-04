package com.rabbitcontrol.android.core.session

import org.json.JSONObject

internal data class LanPeer(
    val instanceId: ULong,
    val name: String,
    val addresses: List<String>,
    val requiresPassword: Boolean,
    val deviceId: String?,
)

internal data class LanPeerMetadata(
    val instanceId: ULong,
    val name: String?,
    val requiresPassword: Boolean,
    val deviceId: String?,
)

/** TXT parsing and the snake_case JSON contract consumed by the native peer table. */
internal object LanPeerCodec {
    private val instanceIdPattern = Regex("[0-9a-fA-F]{16}")
    private val deviceIdPattern = Regex("[0-9]{9}")

    fun parseTxt(attributes: Map<String, ByteArray?>): LanPeerMetadata? {
        fun text(key: String): String? = attributes[key]?.toString(Charsets.UTF_8)
        if (text("v") != "1") return null
        val rawId = text("iid")?.trim()?.takeIf(instanceIdPattern::matches) ?: return null
        val instanceId = rawId.toULong(16)
        val rawDeviceId = text("did")?.trim()
        return LanPeerMetadata(
            instanceId = instanceId,
            name = text("n")?.trim()?.takeIf { it.isNotEmpty() },
            requiresPassword = text("pw") == "1",
            deviceId = rawDeviceId?.takeIf(deviceIdPattern::matches),
        )
    }

    fun toJson(peer: LanPeer): String {
        val json = JSONObject()
            .put("name", peer.name)
            .put("addr", peer.addresses.first())
            .put("addrs", org.json.JSONArray(peer.addresses))
            .put("requires_password", peer.requiresPassword)
            .put("device_id", peer.deviceId ?: JSONObject.NULL)
            .toString()
        // org.json only represents signed Long values. Append the u64 as a raw JSON
        // number so ids above Long.MAX_VALUE retain their unsigned decimal value.
        return json.dropLast(1) + ",\"instance_id\":" + peer.instanceId.toString() + "}"
    }
}
