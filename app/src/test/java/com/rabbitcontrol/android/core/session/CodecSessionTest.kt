package com.rabbitcontrol.android.core.session

import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.nativebridge.CodecChoiceSnapshot
import com.rabbitcontrol.android.core.nativebridge.CodecOption
import com.rabbitcontrol.android.core.nativebridge.DisplayConfigModel
import com.rabbitcontrol.android.core.nativebridge.MediaDiagnosticsModel
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CodecSessionTest {
    // Core sorts the options: codecs with hardware on both ends first, each group in AV1 > HEVC > H.264 order.
    private val snapshot = CodecChoiceSnapshot.parse(JSONObject("""{
        "v1_active":true,"desired_mode":"manual","desired_codec":"hevc",
        "host_actual_codec":"h264","client_rendered_codec":"h264","switch_state":"pending_host",
        "host_acceleration":"declared_hardware","client_acceleration":"verified_hardware",
        "options":[
            {"codec":"hevc","selectable":true,"recommended":true,"reason":"none",
             "host_support":"supported","host_acceleration":"verified_hardware",
             "client_support":"supported","client_acceleration":"verified_hardware"},
            {"codec":"h264","selectable":true,"recommended":true,"reason":"none",
             "host_support":"supported","host_acceleration":"declared_hardware",
             "client_support":"supported","client_acceleration":"verified_hardware"},
            {"codec":"av1","selectable":false,"recommended":false,"reason":"no_implementation",
             "host_support":"unsupported","host_acceleration":"unverified",
             "client_support":"supported","client_acceleration":"verified_hardware"}
        ]
    }"""))!!
    private val diag = MediaDiagnosticsModel(streamCodec = "hevc", hardware = true)

    private fun rows(session: CodecSession) = session.menu(diag, null, emptyMap())

    private fun checked(session: CodecSession) = rows(session).filter { it.checked }.map { it.id }

    @Test fun menuHasNoAutoRowAndKeepsUnusableCodecsLast() {
        val session = CodecSession(supported = true, snapshot = snapshot)
        assertEquals(listOf("hevc", "h264", "av1"), rows(session).map { it.id })
        assertEquals(listOf(true, true, false), rows(session).map { it.enabled })
        assertEquals(listOf(null, null, R.string.codec_no_encoder), rows(session).map { it.hint })
        // Every usable codec is recommended now, so only the one Auto would pick says so.
        assertEquals(listOf(true, false, false), rows(session).map { it.recommended })

        val tripped = snapshot.options.getValue("hevc").copy(recommended = false, reason = "runtime_failed")
        val retry = rows(session.copy(snapshot = snapshot.copy(options = snapshot.options + ("hevc" to tripped))))
        assertEquals(listOf(R.string.codec_retry, null, R.string.codec_no_encoder), retry.map { it.hint })
        assertEquals(listOf(false, true, false), retry.map { it.recommended })

        // A core that does not sort still gets unusable codecs at the bottom, in the order it sent them.
        val unsorted = listOf("av1", "hevc", "h264").associateWith { snapshot.options.getValue(it) }
        assertEquals(listOf("hevc", "h264", "av1"), rows(session.copy(snapshot = snapshot.copy(options = unsorted))).map { it.id })
        val partial = rows(session.copy(snapshot = snapshot.copy(options = snapshot.options - "h264")))
        assertEquals(listOf("hevc", "av1", "h264"), partial.map { it.id })
        assertEquals(R.string.codec_unknown, partial[2].hint)
    }

    @Test fun disabledRowsNameTheSideWithoutHardware() {
        val av1 = snapshot.options.getValue("av1")
        fun hint(option: CodecOption) =
            rows(CodecSession(true, snapshot.copy(options = snapshot.options + ("av1" to option)))).last().hint
        assertEquals(R.string.codec_no_encoder, hint(av1))
        // A software implementation is no longer enough to offer the codec.
        assertEquals(R.string.codec_no_encoder, hint(av1.copy(hostSupport = "supported", hostAcceleration = "software")))
        val hostReady = av1.copy(hostSupport = "supported", hostAcceleration = "declared_hardware")
        assertEquals(R.string.codec_no_decoder, hint(hostReady.copy(clientAcceleration = "software")))
        assertEquals(R.string.codec_no_decoder, hint(hostReady.copy(clientSupport = "unsupported", clientAcceleration = "unverified")))
        assertEquals(R.string.codec_bounds, hint(av1.copy(reason = "resolution_exceeded")))
        assertEquals(R.string.codec_disabled, hint(av1.copy(reason = "hardware_disabled")))
        assertNotEquals(R.string.codec_other, codecReason("no_implementation"))
    }

    @Test fun legacyPeersGetTheSameThreeRows() {
        val display = DisplayConfigModel(1920, 1080, 60, 1920, 1080, 60, emptyList(),
            codec = "h264", supportedCodecs = listOf("h264", "hevc"), clientSupportsHevc = true)
        val menu = CodecSession(supported = true).menu(MediaDiagnosticsModel(), display, emptyMap())
        assertEquals(listOf("hevc", "h264", "av1"), menu.map { it.id })
        assertEquals(listOf(true, true, false), menu.map { it.enabled })
        assertEquals(R.string.codec_no_encoder, menu[2].hint)
        assertEquals(listOf("h264"), menu.filter { it.checked }.map { it.id })
        assertTrue(menu.none { it.recommended })
    }

    @Test fun checkMarksTheCodecInEffect() {
        // Auto has no row: whichever codec it settled on is the checked one.
        val auto = snapshot.copy(desiredMode = "auto", desiredCodec = null, switchState = "idle",
            hostActualCodec = "hevc", clientRenderedCodec = "hevc")
        assertEquals(listOf("hevc"), checked(CodecSession(true, auto)))
        assertEquals(listOf("hevc"), checked(CodecSession(true, auto.copy(clientRenderedCodec = null))))

        // A request does not move the check before its first frame is on screen.
        val manual = auto.copy(desiredMode = "manual", desiredCodec = "h264")
        val requested = CodecSession(true, auto).request("h264")
        assertEquals(listOf("hevc"), checked(requested))
        val host = requested.receive(manual.copy(switchState = "pending_host"))
        assertEquals(listOf("hevc"), checked(host))
        val frame = host.receive(manual.copy(switchState = "pending_frame", hostActualCodec = "h264"))
        assertEquals(listOf("hevc"), checked(frame))
        assertEquals(emptyList<String>(), checked(frame.copy(snapshot = frame.snapshot!!.copy(clientRenderedCodec = null))))
        val confirmed = frame.receive(manual.copy(switchState = "confirmed", hostActualCodec = "h264", clientRenderedCodec = "h264"))
        assertEquals(listOf("h264"), checked(confirmed))

        // The failed format stays on screen until the fallback IDR arrives, so the host's format wins.
        val fallback = manual.copy(switchState = "fallback", hostActualCodec = "h264", clientRenderedCodec = "hevc")
        assertEquals(listOf("h264"), checked(CodecSession(true, fallback)))
        assertEquals(emptyList<String>(), checked(CodecSession(true, fallback.copy(switchState = "unavailable"))))
    }

    @Test fun softwareFallbackLeavesEveryRowDisabledAndUnchecked() {
        val off = snapshot.options.mapValues {
            it.value.copy(selectable = false, recommended = false, reason = "no_implementation")
        }
        val software = snapshot.copy(desiredMode = "auto", desiredCodec = null, switchState = "idle", options = off)
        val session = CodecSession(true, software)
        assertTrue(rows(session).none { it.enabled || it.checked || it.recommended })
        assertEquals("h264", session.softwareCodec)
        val fallback = software.copy(switchState = "fallback", clientRenderedCodec = "hevc")
        assertEquals("h264", session.copy(snapshot = fallback).softwareCodec)

        // Rows that are only waiting for a probe say nothing about software mode yet.
        assertNull(session.copy(snapshot = software.copy(probing = true)).softwareCodec)
        assertNull(session.copy(probeRequested = true).softwareCodec)
        val probing = off.mapValues { it.value.copy(reason = "probing") }
        assertNull(session.copy(snapshot = software.copy(options = probing)).softwareCodec)
        assertNull(session.copy(snapshot = software.copy(switchState = "unavailable")).softwareCodec)
        assertNull(session.copy(snapshot = software.copy(v1Active = false)).softwareCodec)
        assertNull(CodecSession(true, snapshot).softwareCodec)
    }

    @Test fun onlyRenderedFrameCanConfirmAndStaleRepliesDoNotWin() {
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

    @Test fun fallbackIsAnnouncedOncePerAttempt() {
        val idle = CodecSession(true, snapshot.copy(switchState = "idle", desiredMode = "auto", desiredCodec = null))
        val av1 = snapshot.copy(desiredCodec = "av1")
        val failed = av1.copy(switchState = "fallback", lastReason = "decoder_init_failed", hostActualCodec = "hevc")
        val host = idle.request("av1").receive(av1)
        val first = host.receive(failed)
        assertEquals("fallback", first.resultSince(host))
        val rendered = first.receive(failed.copy(clientRenderedCodec = "hevc"))
        assertNull(rendered.resultSince(first))

        // The fallback target fails too and core walks further down its ladder.
        val retrying = rendered.receive(failed.copy(switchState = "pending_host"))
        val second = retrying.receive(failed.copy(hostActualCodec = "h264"))
        assertNull(second.resultSince(retrying))
        assertEquals("fallback", retrying.receive(failed.copy(lastReason = "encoder_init_failed")).resultSince(retrying))

        // A snapshot from before a new request repeats the old outcome. It is not that request's result.
        val again = second.request("hevc")
        val stale = again.receive(failed.copy(hostActualCodec = "h264", probing = true))
        assertNull(stale.resultSince(again))
        val pending = stale.receive(snapshot)
        val third = pending.receive(failed.copy(desiredCodec = "hevc", hostActualCodec = "h264"))
        assertEquals("fallback", third.resultSince(pending))
    }

    @Test fun confirmationIsAnnouncedOncePerAttempt() {
        val done = snapshot.copy(hostActualCodec = "hevc", clientRenderedCodec = "hevc", switchState = "confirmed")
        val frame = CodecSession(true, snapshot.copy(switchState = "idle")).request("hevc")
            .receive(snapshot.copy(hostActualCodec = "hevc", switchState = "pending_frame"))
        val confirmed = frame.receive(done)
        assertEquals("confirmed", confirmed.resultSince(frame))

        // Tapping the codec in effect again: a snapshot from before the request must not confirm it early.
        val retap = confirmed.request("hevc")
        val early = retap.receive(done.copy(probing = true))
        assertNull(early.resultSince(retap))
        val waiting = early.receive(snapshot.copy(hostActualCodec = "hevc", clientRenderedCodec = "hevc"))
        val again = waiting.receive(done)
        assertEquals("confirmed", again.resultSince(waiting))

        // A stream rebuilt without a request renders the same format again.
        val rebuilt = again.receive(done.copy(switchState = "pending_frame"))
        assertNull(rebuilt.receive(done).resultSince(rebuilt))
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
}
