package com.rabbitcontrol.android.core.session

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class RemoteCursorShapeDecoderTest {
    private val pixels = ByteArray(2 * 3 * 4) { it.toByte() }
    private val b64 = Base64.getEncoder().encodeToString(pixels)

    private fun json(shapeId: Long, rgba: String?, visible: Boolean = true) = JSONObject()
        .put("visible", visible)
        .put("has_custom_shape", true)
        .put("shape_id", shapeId)
        .put("width", 2)
        .put("height", 3)
        .put("hotspot_x", 5)
        .put("hotspot_y", 1)
        .put("scale_pct", 200)
        .apply { if (rgba != null) put("rgba_b64", rgba) }

    @Test
    fun decodesCustomShapeAndReusesCachedPixels() {
        val decoder = RemoteCursorShapeDecoder()
        val first = decoder.decode(json(42, b64))
        assertTrue(first.hasCustomShape)
        assertArrayEquals(pixels, first.rgba)
        assertEquals(1, first.hotspotX)
        assertEquals(1, first.hotspotY)
        assertEquals(2f, first.pixelsPerPoint)

        val replay = decoder.decode(json(42, null, visible = false))
        assertFalse(replay.visible)
        assertArrayEquals(pixels, replay.rgba)
    }

    @Test
    fun fallsBackToDefaultArrowForUnknownOrInvalidShapes() {
        val decoder = RemoteCursorShapeDecoder()
        assertNull(decoder.decode(json(7, null)).rgba)
        assertNull(decoder.decode(json(8, Base64.getEncoder().encodeToString(ByteArray(5)))).rgba)
        val default = decoder.decode(JSONObject().put("visible", true).put("has_custom_shape", false).put("shape_id", 0))
        assertFalse(default.hasCustomShape)
        assertEquals(0L, default.shapeId)
        assertEquals(1f, default.pixelsPerPoint)

        decoder.decode(json(42, b64))
        decoder.clear()
        assertNull(decoder.decode(json(42, null)).rgba)
    }
}
