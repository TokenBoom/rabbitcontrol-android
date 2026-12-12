package com.rabbitcontrol.android.core.session

import org.json.JSONObject
import java.util.Base64

/**
 * `SessionUpdate::CursorShapeState` pushed by the host in smart mouse mode. [rgba] holds RGBA8 pixels
 * (`width * height * 4` bytes) for a custom shape, or null for the default arrow.
 */
class RemoteCursorShape(
    val visible: Boolean,
    val shapeId: Long,
    val width: Int,
    val height: Int,
    val hotspotX: Int,
    val hotspotY: Int,
    val scalePct: Int,
    val rgba: ByteArray?,
) {
    val hasCustomShape: Boolean
        get() = rgba != null

    /** Bitmap pixels per logical point (`scale_pct` 0 = legacy host, treated as 1x). */
    val pixelsPerPoint: Float
        get() = if (scalePct > 0) scalePct / 100f else 1f
}

/** Parses cursor shape updates and reuses pixels for repeated `shape_id`s (core omits `rgba_b64` then). */
internal class RemoteCursorShapeDecoder(private val maxCachedShapes: Int = 16) {
    private val cache = LinkedHashMap<Long, ByteArray>(maxCachedShapes, 0.75f, true)

    fun decode(data: JSONObject): RemoteCursorShape {
        val visible = data.optBoolean("visible", true)
        val shapeId = data.optLong("shape_id", 0L)
        val width = data.optInt("width", 0)
        val height = data.optInt("height", 0)
        val custom = data.optBoolean("has_custom_shape", false) && shapeId != 0L &&
            width in 1..MAX_CURSOR_EDGE && height in 1..MAX_CURSOR_EDGE
        val rgba = if (custom) resolvePixels(shapeId, width, height, data.opt("rgba_b64") as? String) else null
        return RemoteCursorShape(
            visible = visible,
            shapeId = if (rgba != null) shapeId else 0L,
            width = if (rgba != null) width else 0,
            height = if (rgba != null) height else 0,
            hotspotX = if (rgba != null) data.optInt("hotspot_x", 0).coerceIn(0, width - 1) else 0,
            hotspotY = if (rgba != null) data.optInt("hotspot_y", 0).coerceIn(0, height - 1) else 0,
            scalePct = data.optInt("scale_pct", 0).coerceIn(0, 400),
            rgba = rgba,
        )
    }

    fun clear() = cache.clear()

    private fun resolvePixels(shapeId: Long, width: Int, height: Int, b64: String?): ByteArray? {
        val expected = width * height * 4
        if (!b64.isNullOrBlank()) {
            val bytes = runCatching { Base64.getDecoder().decode(b64.trim()) }.getOrNull()
            if (bytes == null || bytes.size != expected) return null
            cache[shapeId] = bytes
            while (cache.size > maxCachedShapes) cache.remove(cache.keys.first())
            return bytes
        }
        return cache[shapeId]?.takeIf { it.size == expected }
    }

    private companion object {
        const val MAX_CURSOR_EDGE = 256
    }
}
