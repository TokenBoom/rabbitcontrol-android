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
    val checked: Boolean = false,
)

data class CodecSession(
    val supported: Boolean = false,
    val snapshot: CodecChoiceSnapshot? = null,
    val requested: String? = null,
    val probeRequested: Boolean = false,
    val announced: Pair<String, String>? = null,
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

    fun request(id: String) = if (active == null) this else copy(requested = id, announced = null)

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
        // Core repeats a state while other fields catch up and walks its fallback ladder through
        // the same one, so an outcome is news only once per request.
        val before = active
        val outcome = next.takeIf { it.v1Active && before != null }?.outcome()
        val news = outcome != null && outcome != before?.outcome() && outcome != announced
        return copy(
            snapshot = next,
            requested = null,
            probeRequested = probeRequested && !next.probing,
            announced = if (news) outcome else announced,
        )
    }

    fun resultSince(previous: CodecSession): String? = announced?.takeIf { it != previous.announced }?.first

    /** The format core keeps alive in software when no codec has hardware on both ends. */
    val softwareCodec: String?
        get() = active?.takeIf { v1 ->
            !probing && v1.options.isNotEmpty() && v1.options.values.none { it.selectable || it.reason == "probing" }
        }?.codecInEffect()

    /** The codecs in core's order, with the ones that cannot be picked moved to the bottom. */
    internal fun menu(
        media: MediaDiagnosticsModel,
        display: DisplayConfigModel?,
        local: Map<String, LocalCodecSupport>,
    ): List<CodecMenuItem> {
        val v1 = active
        val rows = if (v1 != null) {
            v1.options.values.map { CodecMenuItem(it.codec, it.selectable, it.hint(), it.recommended) } +
                codecChoices.filter { it !in v1.options }.map { CodecMenuItem(it, false, R.string.codec_unknown) }
        } else {
            val remote = display?.supportedCodecs.orEmpty().mapNotNull(::normalizeVideoCodecId).ifEmpty { listOf("h264") }
            codecChoices.map { id ->
                when {
                    id == normalizeVideoCodecId(display?.codec) -> CodecMenuItem(id, true)
                    id !in remote -> CodecMenuItem(id, false, R.string.codec_no_encoder)
                    id == "h264" || (id == "hevc" && display?.clientSupportsHevc == true) ||
                        local[id]?.let { it.hasHardware || it.hasSoftware } == true -> CodecMenuItem(id, true)
                    else -> CodecMenuItem(id, false, R.string.codec_no_decoder)
                }
            }
        }.sortedBy { !it.enabled }
        val inEffect = if (v1 != null) v1.codecInEffect() else displayedCodec(media, display)
        // Core recommends every codec with hardware on both ends. Only the first is what Auto picks.
        val best = rows.firstOrNull { it.enabled && it.recommended }?.id
        return rows.map { it.copy(recommended = it.id == best, checked = it.enabled && it.id == inEffect) }
    }
}

/** What a result toast reports: the format now on screen, or why core fell back. */
private fun CodecChoiceSnapshot.outcome(): Pair<String, String>? = when (switchState) {
    "confirmed" -> clientRenderedCodec?.takeIf { it == hostActualCodec }?.let { "confirmed" to it }
    "fallback" -> "fallback" to lastReason
    else -> null
}

/** Auto has no menu row, so the row to check is whichever format is in effect. */
private fun CodecChoiceSnapshot.codecInEffect(): String? = when (switchState) {
    "unavailable" -> null
    // The failed format stays on screen until the fallback IDR is rendered.
    "fallback" -> hostActualCodec ?: clientRenderedCodec
    "pending_frame" -> clientRenderedCodec
    else -> clientRenderedCodec ?: hostActualCodec
}

@StringRes
private fun CodecOption.hint(): Int? = when {
    reason != "none" && reason != "no_implementation" -> codecReason(reason)
    selectable -> null
    // Core offers a codec only with hardware on both ends, so name the side that lacks it.
    !hasHardware(hostSupport, hostAcceleration) -> R.string.codec_no_encoder
    !hasHardware(clientSupport, clientAcceleration) -> R.string.codec_no_decoder
    reason != "none" -> codecReason(reason)
    else -> R.string.codec_unknown
}

private fun hasHardware(support: String, acceleration: String) =
    support == "supported" && (acceleration == "verified_hardware" || acceleration == "declared_hardware")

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
