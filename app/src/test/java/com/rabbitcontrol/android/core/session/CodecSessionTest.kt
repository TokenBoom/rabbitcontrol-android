package com.rabbitcontrol.android.core.session

import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.nativebridge.CodecChoiceSnapshot
import com.rabbitcontrol.android.core.nativebridge.MediaDiagnosticsModel
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CodecSessionTest {
    private val snapshot = CodecChoiceSnapshot.parse(JSONObject("""{
        "v1_active":true,"desired_mode":"manual","desired_codec":"hevc",
        "host_actual_codec":"h264","client_rendered_codec":"h264","switch_state":"pending_host",
        "host_acceleration":"declared_hardware","client_acceleration":"verified_hardware",
        "options":[
            {"codec":"av1","selectable":false,"host_support":"unsupported","reason":"no_implementation"},
            {"codec":"hevc","selectable":true,"reason":"low_performance"},
            {"codec":"h264","selectable":true,"reason":"circuit_open"}
        ]
    }"""))!!

    @Test fun fixedMenuKeepsManualRetriesAndExplainsMissingHardware() {
        val session = CodecSession(supported = true, snapshot = snapshot)
        val rows = session.menu(null, emptyMap())
        assertEquals(listOf("auto", "av1", "hevc", "h264"), rows.map { it.id })
        assertEquals(listOf(true, false, true, true), rows.map { it.enabled })
        assertEquals(R.string.codec_no_encoder, rows[1].hint)
        assertEquals(R.string.codec_slow, rows[2].hint)
        assertEquals(R.string.codec_retry, rows[3].hint)
        val av1 = snapshot.options.getValue("av1").copy(hostSupport = "supported", clientSupport = "unsupported")
        val client = session.copy(snapshot = snapshot.copy(options = mapOf("av1" to av1)))
        assertEquals(R.string.codec_no_decoder, client.menu(null, emptyMap())[1].hint)
    }

    @Test fun onlyRenderedFrameCanConfirmAndStaleRepliesDoNotWin() {
        val diag = MediaDiagnosticsModel(streamCodec = "hevc", hardware = true)
        val idle = CodecSession(true, snapshot.copy(switchState = "idle", desiredMode = "auto"))
        val requested = idle.request("av1").request("hevc")
        val stale = snapshot.copy(desiredCodec = "av1", hostActualCodec = "av1",
            clientRenderedCodec = "av1", switchState = "confirmed")
        assertEquals(requested, requested.receive(stale))
        val host = requested.receive(snapshot)
        assertEquals(host, host.receive(stale))
        val frame = host.receive(snapshot.copy(hostActualCodec = "hevc", switchState = "pending_frame"))
        assertEquals(frame, frame.receive(stale))
        for (state in listOf(requested, host, frame)) {
            assertEquals("h264", state.displayedCodec(diag, null))
            assertNull(state.resultSince(idle))
        }
        assertNull(frame.copy(snapshot = snapshot.copy(clientRenderedCodec = null)).displayedCodec(diag, null))
        val confirmed = frame.receive(snapshot.copy(hostActualCodec = "hevc",
            clientRenderedCodec = "hevc", switchState = "confirmed"))
        assertEquals("hevc", confirmed.displayedCodec(diag, null))
        assertEquals("confirmed", confirmed.resultSince(frame))
        assertNull(confirmed.resultSince(confirmed))
        assertEquals(confirmed, confirmed.receive(stale))
        val fallback = frame.receive(snapshot.copy(switchState = "fallback", lastReason = "decoder_init_failed"))
        assertEquals("fallback", fallback.resultSince(frame))
        assertEquals(R.string.codec_decoder_init, codecReason(fallback.active!!.lastReason))
        assertNull(fallback.resultSince(fallback))
        assertNull(frame.receive(snapshot.copy(switchState = "rejected")).resultSince(frame))
    }

    @Test fun reprobeIsSingleFlightUntilNativeProbeCompletes() {
        val session = CodecSession(true, snapshot)
        val sent = session.beginReprobe()!!
        assertNull(sent.beginReprobe())
        val running = sent.receive(snapshot.copy(probing = true))
        assertNull(running.beginReprobe())
        assertNotNull(running.receive(snapshot).beginReprobe())
        assertNull(CodecSession().beginReprobe())
    }

    @Test fun onlyVerifiedEvidenceEarnsHardwareLabelAndLegacyKeepsDiagnostics() {
        val session = CodecSession(true, snapshot)
        val diag = MediaDiagnosticsModel(streamCodec = "av1", hardware = true)
        assertEquals(R.string.codec_declared, session.encoderLabel(true))
        assertEquals(R.string.cp_hw_decode, session.decoderLabel(diag))
        val sw = session.copy(snapshot = snapshot.copy(clientAcceleration = "software", hostAcceleration = "future"))
        assertEquals(R.string.cp_sw_decode, sw.decoderLabel(diag))
        assertEquals(R.string.codec_unverified, sw.encoderLabel(true))
        val legacy = session.copy(snapshot = snapshot.copy(v1Active = false))
        assertEquals("av1", legacy.displayedCodec(diag, null))
        assertEquals(R.string.codec_unverified, legacy.decoderLabel(diag))
        assertEquals(R.string.cp_hw_decode, legacy.decoderLabel(diag.copy(renderedFrames = 1)))
        assertNull(legacy.resultSince(session))
        val ended = ActiveSessionState(codecs = session).withClearedSession(SessionStatus.Idle)
        assertNull(ended.codecs.snapshot)
    }

    @Test fun distinguishesHardwareBoundsFromMissingImplementation() {
        val av1 = snapshot.options.getValue("av1").copy(reason = "resolution_exceeded")
        val session = CodecSession(true, snapshot.copy(options = mapOf("av1" to av1)))
        assertEquals(R.string.codec_bounds, session.menu(null, emptyMap())[1].hint)
        assertNotEquals(R.string.codec_other, codecReason("no_implementation"))
    }
}
