package com.rabbitcontrol.android.core.nativebridge

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaDiagnosticsTest {
    @Test
    fun readsLegacyAndExpandedMediaPayloads() {
        val json = JSONObject("""{"streamCodec":"hevc","codecName":"decoder","hardware":true,"lowLatency":true,
            "decodedFrames":4,"renderedFrames":3,"droppedFrames":1,"surfaceAttached":true}""")
        val legacy = MediaDiagnosticsModel("hevc", "decoder", true, true, 4, 3, 1, true)
        assertEquals(legacy, MediaDiagnosticsModel.fromJson(json))
        json.put("inputDequeueRetries", 1).put("inputDequeueTimeouts", 2).put("inputDequeueErrors", 3)
            .put("inputBufferTooSmall", 4).put("needKeyframeReturns", 5)
            .put("inputDequeueMaxUs", 6).put("decodeMaxUs", 3_000_000_000L)
        assertEquals(
            legacy.copy(inputDequeueRetries = 1, inputDequeueTimeouts = 2, inputDequeueErrors = 3,
                inputBufferTooSmall = 4, needKeyframeReturns = 5, inputDequeueMaxUs = 6, decodeMaxUs = 3_000_000_000L),
            MediaDiagnosticsModel.fromJson(json),
        )
    }
}
