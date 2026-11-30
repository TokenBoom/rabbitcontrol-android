package com.rabbitcontrol.android.core.host

import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.rabbitcontrol.android.session.Core
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

object HostWallpaperCapture {
    const val MAX_WIDTH = 640
    const val MAX_HEIGHT = 400
    private const val JPEG_QUALITY = 72

    fun cacheJpeg(bytes: ByteArray?): Boolean {
        if (bytes == null) return false
        val ok = runCatching { Core.setHostWallpaperJpeg(bytes) }.getOrDefault(false)
        Log.i("RC_DIAG", "HostWallpaperCapture cached bytes=${bytes.size} ok=$ok")
        return ok
    }

    /**
     * Installs the frame listener first, then calls [attach] to route the screen into [reader],
     * and waits up to [timeoutMs] for the first frame.
     */
    fun captureJpegBlocking(reader: ImageReader, timeoutMs: Long = 900, attach: () -> Unit): ByteArray? {
        val thread = HandlerThread("rc-wallpaper-reader").apply { start() }
        val latch = CountDownLatch(1)
        val imageRef = AtomicReference<Image?>()
        try {
            reader.setOnImageAvailableListener({ r ->
                if (imageRef.get() == null) {
                    val img = runCatching { r.acquireLatestImage() }.getOrNull()
                    if (img != null && !imageRef.compareAndSet(null, img)) img.close()
                    if (imageRef.get() != null) latch.countDown()
                }
            }, Handler(thread.looper))
            attach()
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            reader.setOnImageAvailableListener(null, null)
            val image = imageRef.getAndSet(null)
                ?: runCatching { reader.acquireLatestImage() }.getOrNull()
                ?: return null
            return try {
                runCatching { imageToJpeg(image) }.getOrNull()
            } finally {
                runCatching { image.close() }
            }
        } finally {
            imageRef.getAndSet(null)?.let { runCatching { it.close() } }
            thread.quitSafely()
        }
    }

    private fun imageToJpeg(image: Image): ByteArray? {
        val plane = image.planes.firstOrNull() ?: return null
        val width = image.width
        val height = image.height
        val pixelStride = plane.pixelStride.coerceAtLeast(1)
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * width
        val bitmap = Bitmap.createBitmap(width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(plane.buffer)
        val cropped = Bitmap.createBitmap(bitmap, 0, 0, width, height)
        return compressJpeg(cropped)
    }

    private fun compressJpeg(src: Bitmap): ByteArray? {
        if (src.width <= 0 || src.height <= 0) return null
        val scale = minOf(
            MAX_WIDTH.toFloat() / src.width.toFloat(),
            MAX_HEIGHT.toFloat() / src.height.toFloat(),
            1f,
        )
        val outW = (src.width * scale).toInt().coerceAtLeast(1)
        val outH = (src.height * scale).toInt().coerceAtLeast(1)
        val scaled = if (outW == src.width && outH == src.height) src else Bitmap.createScaledBitmap(src, outW, outH, true)
        val opaque = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        Canvas(opaque).drawBitmap(scaled, 0f, 0f, null)
        val out = ByteArrayOutputStream()
        opaque.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        return out.toByteArray().takeIf { it.isNotEmpty() && it.size <= 96 * 1024 }
    }
}
