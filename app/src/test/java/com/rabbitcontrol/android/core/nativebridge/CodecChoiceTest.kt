package com.rabbitcontrol.android.core.nativebridge

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CodecChoiceTest {
    private val payload = """{
        "v1_active":true,"probing":true,"desired_mode":"manual","desired_codec":"hevc",
        "host_actual_codec":"hevc","client_rendered_codec":"h264",
        "host_acceleration":"declared_hardware","client_acceleration":"verified_hardware",
        "switch_state":"pending_frame","last_reason":"none",
        "options":[{"codec":"av1","selectable":false,"recommended":false,
          "host_support":"unsupported","client_support":"supported","reason":"no_implementation",
          "host_acceleration":"unverified","client_acceleration":"software"}]
    }"""

    @Test fun decodesUpdateAndOptionalJniSnapshot() {
        val state = CodecChoiceSnapshot.parse(JSONObject(payload))!!
        assertEquals(state, readCodecChoiceSnapshot { """{"snapshot":$payload}""" })
        assertTrue(state.v1Active && state.probing)
        assertEquals("hevc", state.desiredCodec)
        assertEquals("hevc", state.hostActualCodec)
        assertEquals("h264", state.clientRenderedCodec)
        assertEquals("pending_frame", state.switchState)
        assertEquals("declared_hardware", state.hostAcceleration)
        assertEquals("verified_hardware", state.clientAcceleration)
        val option = state.options.getValue("av1")
        assertFalse(option.selectable)
        assertEquals("unsupported", option.hostSupport)
        assertEquals("software", option.clientAcceleration)
        assertNull(readCodecChoiceSnapshot { """{"snapshot":null}""" })
        assertNull(readCodecChoiceSnapshot { throw UnsatisfiedLinkError() })
        assertNull(readCodecChoiceSnapshot { "{}" })
    }

    @Test fun keepsTheOrderCoreSortedTheOptionsIn() {
        val state = CodecChoiceSnapshot.parse(JSONObject("""{"v1_active":true,"options":[
            {"codec":"h264","selectable":true},{"codec":"av1","selectable":false},{"codec":"hevc","selectable":false}
        ]}"""))!!
        assertEquals(listOf("h264", "av1", "hevc"), state.options.keys.toList())
    }

    @Test fun choiceCommandsAlwaysNameACodec() {
        assertEquals(JSONObject("""{"type":"set_codec_choice","mode":"manual","codec":"av1"}""").toString(),
            codecChoiceCommand("av1", true)?.toString())
        assertEquals(JSONObject("""{"type":"set_codec","codec":"hevc"}""").toString(),
            codecChoiceCommand("hevc", false)?.toString())
        assertNull(codecChoiceCommand("auto", true))
        assertNull(codecChoiceCommand("auto", false))
        assertNull(codecChoiceCommand("invalid", true))
    }
}
