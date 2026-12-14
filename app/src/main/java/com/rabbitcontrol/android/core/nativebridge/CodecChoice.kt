package com.rabbitcontrol.android.core.nativebridge

import org.json.JSONException
import org.json.JSONObject

data class CodecOption(
    val codec: String,
    val selectable: Boolean,
    val recommended: Boolean,
    val hostSupport: String,
    val clientSupport: String,
    val hostAcceleration: String,
    val clientAcceleration: String,
    val reason: String,
)

data class CodecChoiceSnapshot(
    val v1Active: Boolean,
    val probing: Boolean,
    val desiredMode: String,
    val desiredCodec: String?,
    val hostActualCodec: String?,
    val clientRenderedCodec: String?,
    val hostAcceleration: String,
    val clientAcceleration: String,
    val switchState: String,
    val lastReason: String,
    val options: Map<String, CodecOption>,
) {
    val selection: String? get() = if (desiredMode == "auto") "auto" else desiredCodec

    companion object {
        fun parse(data: JSONObject): CodecChoiceSnapshot? {
            if (data.isNull("v1_active")) return null
            val items = data.optJSONArray("options")
            val options = buildMap {
                for (i in 0 until (items?.length() ?: 0)) {
                    val item = items?.optJSONObject(i) ?: continue
                    val codec = normalizeVideoCodecId(item.optString("codec")) ?: continue
                    put(codec, CodecOption(
                        codec = codec,
                        selectable = item.optBoolean("selectable"),
                        recommended = item.optBoolean("recommended"),
                        hostSupport = item.optString("host_support", "unknown"),
                        clientSupport = item.optString("client_support", "unknown"),
                        hostAcceleration = item.optString("host_acceleration", "unverified"),
                        clientAcceleration = item.optString("client_acceleration", "unverified"),
                        reason = item.optString("reason", "none"),
                    ))
                }
            }
            return CodecChoiceSnapshot(
                v1Active = data.optBoolean("v1_active"),
                probing = data.optBoolean("probing"),
                desiredMode = data.optString("desired_mode", "auto"),
                desiredCodec = normalizeVideoCodecId(data.optString("desired_codec")),
                hostActualCodec = normalizeVideoCodecId(data.optString("host_actual_codec")),
                clientRenderedCodec = normalizeVideoCodecId(data.optString("client_rendered_codec")),
                hostAcceleration = data.optString("host_acceleration", "unverified"),
                clientAcceleration = data.optString("client_acceleration", "unverified"),
                switchState = data.optString("switch_state", "idle"),
                lastReason = data.optString("last_reason", "none"),
                options = options,
            )
        }
    }
}

internal fun readCodecChoiceSnapshot(read: () -> String): CodecChoiceSnapshot? = try {
    JSONObject(read()).optJSONObject("snapshot")?.let(CodecChoiceSnapshot::parse)
} catch (_: UnsatisfiedLinkError) {
    null // Older ABI v2 builds do not export this optional query.
} catch (_: JSONException) {
    null
}

internal val codecChoices = listOf("auto", "av1", "hevc", "h264")

/** A capable core translates choices to legacy wire messages itself when the peer lacks v1. */
internal fun codecChoiceCommand(id: String, supported: Boolean): JSONObject? {
    if (id !in codecChoices || (id == "auto" && !supported)) return null
    return JSONObject().apply {
        put("type", if (supported) "set_codec_choice" else "set_codec")
        if (supported) put("mode", if (id == "auto") "auto" else "manual")
        if (id != "auto") put("codec", id)
    }
}
