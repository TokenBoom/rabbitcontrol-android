package com.rabbitcontrol.android.core.host

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.util.Log
import androidx.core.graphics.drawable.toBitmap
import com.rabbitcontrol.android.session.Core
import java.io.ByteArrayOutputStream

object HostWallpaperCapture {
    private const val MAX_WIDTH = 640
    private const val MAX_HEIGHT = 400
    private const val JPEG_QUALITY = 72

    fun captureAndCache(context: Context) {
        val bytes = runCatching { captureJpeg(context) }.getOrNull()
        if (bytes != null) {
            val ok = runCatching { Core.setHostWallpaperJpeg(bytes) }.getOrDefault(false)
            Log.i("RC_DIAG", "HostWallpaperCapture cached bytes=${bytes.size} ok=$ok")
        }
    }

    private fun captureJpeg(context: Context): ByteArray? {
        val wm = WallpaperManager.getInstance(context) ?: return null
        val drawable = runCatching { wm.drawable }.getOrNull() ?: return null
        val src = when (drawable) {
            is BitmapDrawable -> drawable.bitmap
            else -> drawable.toBitmap()
        } ?: return null
        if (src.width <= 0 || src.height <= 0) return null

        val scale = minOf(
            MAX_WIDTH.toFloat() / src.width.toFloat(),
            MAX_HEIGHT.toFloat() / src.height.toFloat(),
            1f,
        )
        val outW = (src.width * scale).toInt().coerceAtLeast(1)
        val outH = (src.height * scale).toInt().coerceAtLeast(1)
        val scaled = if (outW == src.width && outH == src.height) {
            src
        } else {
            Bitmap.createScaledBitmap(src, outW, outH, true)
        }
        val opaque = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        Canvas(opaque).drawBitmap(scaled, 0f, 0f, null)
        val out = ByteArrayOutputStream()
        opaque.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        return out.toByteArray().takeIf { it.isNotEmpty() }
    }
}
