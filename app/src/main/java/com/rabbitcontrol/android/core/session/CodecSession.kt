package com.rabbitcontrol.android.core.session

import androidx.annotation.StringRes
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.nativebridge.CodecChoiceSnapshot
import com.rabbitcontrol.android.core.nativebridge.CodecOption
import com.rabbitcontrol.android.core.nativebridge.DisplayConfigModel
import com.rabbitcontrol.android.core.nativebridge.LocalCodecSupport
import com.rabbitcontrol.android.core.nativebridge.MediaDiagnosticsModel
import com.rabbitcontrol.android.core.nativebridge.codecChoices
import com.rabbitcontrol.android.core.nativebridge.normalizeVideoCodecId

internal data class CodecMenuItem(
    val id: String,
    val enabled: Boolean,
    @get:StringRes val hint: Int? = null,
    val recommended: Boolean = false,
)

data class CodecSession(
    val supported: Boolean = false,
    val snapshot: CodecChoiceSnapshot? = null,
    val requested: String? = null,
    val probeRequested: Boolean = false,
) {
    val active get() = snapshot?.takeIf { it.v1Active }

    val probing get() = probeRequested || snapshot?.probing == true

    fun beginReprobe(): CodecSession? =
        if (supported && !probing) copy(probeRequested = true) else null

    fun displayedCodec(media: MediaDiagnosticsModel, display: DisplayConfigModel?): String? {
        // A missing rendered IDR is meaningful. Never substitute the new stream/header on v1.
        active?.let { return it.clientRenderedCodec }
        return normalizeVideoCodecId(media.streamCodec) ?: normalizeVideoCodecId(display?.codec)
            ?: normalizeVideoCodecId(media.codecName)
    }

    @StringRes
    fun encoderLabel(legacyHardware: Boolean?): Int = when (active?.hostAcceleration) {
        null -> when (legacyHardware) {
            true -> R.string.session_hw_encode
            false -> R.string.session_sw_encode
            null -> R.string.codec_unverified
        }
        "verified_hardware" -> R.string.session_hw_encode
        "declared_hardware" -> R.string.codec_declared
        "software" -> R.string.session_sw_encode
        else -> R.string.codec_unverified
    }

    @StringRes
    fun decoderLabel(media: MediaDiagnosticsModel): Int = when (active?.clientAcceleration) {
        null -> when {
            media.codecName.isBlank() && media.decodedFrames == 0L && media.renderedFrames == 0L -> R.string.codec_unverified
            media.hardware -> R.string.cp_hw_decode
            else -> R.string.cp_sw_decode
        }
        "verified_hardware" -> R.string.cp_hw_decode
        "declared_hardware" -> R.string.codec_declared
        "software" -> R.string.cp_sw_decode
        else -> R.string.codec_unverified
    }

    fun request(id: String) = if (active == null) this else copy(requested = id)

    fun receive(next: CodecChoiceSnapshot): CodecSession {
        // Core validates epochs and request IDs. Ignore buffered acknowledgements that
        // disagree with the latest choice, even after its pending event has arrived.
        // Fallback/rejection can legitimately reset the selection to Auto.
        val expected = requested ?: active?.takeIf {
            it.switchState == "pending_host" || it.switchState == "pending_frame" || it.switchState == "confirmed"
        }?.selection
        val ack = next.switchState == "pending_host" || next.switchState == "pending_frame" ||
            next.switchState == "confirmed"
        if (next.v1Active && ack && expected != null && next.selection != expected) return this
        return copy(snapshot = next, requested = null, probeRequested = probeRequested && !next.probing)
    }

    fun resultSince(previous: CodecSession): String? {
        val next = active ?: return null
        val before = previous.active ?: return null
        if (requested != null || (before.switchState == next.switchState && previous.requested == null)) return null
        return when (next.switchState) {
            "confirmed" -> "confirmed".takeIf {
                next.clientRenderedCodec != null && next.clientRenderedCodec == next.hostActualCodec &&
                    (previous.requested != null || before.switchState == "pending_host" || before.switchState == "pending_frame")
            }
            "fallback" -> "fallback"
            else -> null
        }
    }

    internal fun menu(display: DisplayConfigModel?, local: Map<String, LocalCodecSupport>): List<CodecMenuItem> {
        val remote = display?.supportedCodecs.orEmpty().mapNotNull(::normalizeVideoCodecId).ifEmpty { listOf("h264") }
        return codecChoices.map { id ->
            val option = active?.options?.get(id)
            when {
                id == "auto" -> CodecMenuItem(id, supported, if (supported) null else R.string.codec_legacy)
                option != null -> CodecMenuItem(id, option.selectable, option.hint(), option.recommended)
                active != null -> CodecMenuItem(id, false, R.string.codec_unknown)
                id == normalizeVideoCodecId(display?.codec) -> CodecMenuItem(id, true)
                id !in remote -> CodecMenuItem(id, false, R.string.codec_no_encoder)
                id == "h264" || (id == "hevc" && display?.clientSupportsHevc == true) ||
                    local[id]?.let { it.hasHardware || it.hasSoftware } == true -> CodecMenuItem(id, true)
                else -> CodecMenuItem(id, false, R.string.codec_no_decoder)
            }
        }
    }
}

@StringRes
private fun CodecOption.hint(): Int? = when {
    reason != "none" && reason != "no_implementation" -> codecReason(reason)
    !selectable && hostSupport == "unsupported" -> R.string.codec_no_encoder
    !selectable && clientSupport == "unsupported" -> R.string.codec_no_decoder
    reason != "none" -> codecReason(reason)
    !selectable -> R.string.codec_unknown
    else -> null
}

@StringRes
internal fun codecReason(reason: String) = when (reason) {
    "no_implementation" -> R.string.codec_missing
    "unsupported_protocol", "protocol_unsupported", "peer_legacy" -> R.string.codec_unsupported
    "hardware_disabled" -> R.string.codec_disabled
    "exceeds_hardware_bounds", "resolution_exceeded" -> R.string.codec_bounds
    "perf_probe_failed", "low_performance" -> R.string.codec_slow
    "circuit_open", "runtime_failed" -> R.string.codec_retry
    "probing" -> R.string.codec_probing
    "probe_incomplete", "unknown_capability" -> R.string.codec_unknown
    "encoder_init_failed" -> R.string.codec_encoder_init
    "decoder_init_failed" -> R.string.codec_decoder_init
    "decode_runtime_failed", "decode_failed" -> R.string.codec_decode_failed
    "encode_failed" -> R.string.codec_encode_failed
    "surface_detached" -> R.string.codec_detached
    "busy" -> R.string.codec_busy
    "timeout" -> R.string.codec_timeout
    "invalid_request" -> R.string.codec_invalid
    else -> R.string.codec_other
}
