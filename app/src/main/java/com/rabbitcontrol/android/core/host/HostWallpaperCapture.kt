package com.rabbitcontrol.android.core.host

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import androidx.core.graphics.drawable.toBitmap
import com.rabbitcontrol.android.session.Core
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Captures and caches a low-resolution JPEG host preview for `DisplayControlMsg::Wallpaper`.
 * Uses a two-tier strategy: optional system wallpaper (if accessible without extra permissions),
 * disk cache warm-up, and MediaProjection first-frame capture as zero-permission fallback.
 */
object HostWallpaperCapture {
    const val MAX_WIDTH = 640
    const val MAX_HEIGHT = 400
    const val MAX_WALLPAPER_BYTES = 96 * 1024

    private const val DISK_CACHE_NAME = "host-wallpaper-preview.jpg"
    private val QUALITY_LADDER = intArrayOf(75, 62, 50, 38, 26)
    private val FALLBACK_QUALITY_LADDER = intArrayOf(45, 25)

    data class PrewarmResult(
        val cached: Boolean,
        val fromSystemWallpaper: Boolean,
    )

    fun computeScaledSize(
        srcWidth: Int,
        srcHeight: Int,
        maxWidth: Int = MAX_WIDTH,
        maxHeight: Int = MAX_HEIGHT,
        evenDimensions: Boolean = false,
    ): Pair<Int, Int> {
        val minDim = if (evenDimensions) 2 else 1
        if (srcWidth <= 0 || srcHeight <= 0) {
            return minDim to minDim
        }
        val sw = srcWidth.toDouble()
        val sh = srcHeight.toDouble()
        val mw = maxWidth.coerceAtLeast(minDim).toDouble()
        val mh = maxHeight.coerceAtLeast(minDim).toDouble()
        val scale = minOf(mw / sw, mh / sh, 1.0)
        var outW = (sw * scale).toInt().coerceAtLeast(1)
        var outH = (sh * scale).toInt().coerceAtLeast(1)
        if (evenDimensions) {
            outW = outW.coerceAtLeast(2) and 1.inv()
            outH = outH.coerceAtLeast(2) and 1.inv()
        }
        return outW to outH
    }

    fun isValidWallpaperJpeg(bytes: ByteArray?): Boolean {
        if (bytes == null || bytes.size !in 4..MAX_WALLPAPER_BYTES) return false
        return bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
    }

    fun selectFittingJpeg(attempts: Sequence<ByteArray>): ByteArray? =
        attempts.firstOrNull(::isValidWallpaperJpeg)

    fun savePreviewToFile(file: File, bytes: ByteArray): Boolean {
        if (!isValidWallpaperJpeg(bytes)) return false
        return runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) {
                file.writeBytes(bytes)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    fun loadPreviewFromFile(file: File): ByteArray? {
        if (!file.isFile) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        return bytes.takeIf(::isValidWallpaperJpeg)
    }

    fun prewarm(context: Context): PrewarmResult {
        val diskFile = File(context.cacheDir, DISK_CACHE_NAME)
        val systemBytes = captureSystemWallpaperJpeg(context)
        if (systemBytes != null) {
            savePreviewToFile(diskFile, systemBytes)
            val cached = cacheJpeg(systemBytes, source = "system_wallpaper")
            return PrewarmResult(cached = cached, fromSystemWallpaper = cached)
        }
        val diskBytes = loadPreviewFromFile(diskFile)
        if (diskBytes != null) {
            val cached = cacheJpeg(diskBytes, source = "disk_cache")
            return PrewarmResult(cached = cached, fromSystemWallpaper = false)
        }
        return PrewarmResult(cached = false, fromSystemWallpaper = false)
    }

    fun cacheScreenPreview(context: Context, bytes: ByteArray?): Boolean {
        if (!isValidWallpaperJpeg(bytes)) return false
        savePreviewToFile(File(context.cacheDir, DISK_CACHE_NAME), bytes!!)
        return cacheJpeg(bytes, source = "media_projection")
    }

    fun cacheJpeg(bytes: ByteArray?, source: String = "memory"): Boolean {
        if (!isValidWallpaperJpeg(bytes)) return false
        val ok = runCatching { Core.setHostWallpaperJpeg(bytes) }.getOrDefault(false)
        Log.i("RC_DIAG", "HostWallpaperCapture cached source=$source bytes=${bytes!!.size} ok=$ok")
        return ok
    }

    @SuppressLint("MissingPermission")
    private fun captureSystemWallpaperJpeg(context: Context): ByteArray? {
        val wm = runCatching { WallpaperManager.getInstance(context) }.getOrNull() ?: return null
        val drawable = runCatching { wm.peekFastDrawable() }.getOrNull()
            ?: runCatching { wm.drawable }
                .onFailure { err ->
                    Log.d("RC_DIAG", "HostWallpaperCapture system wallpaper unavailable: ${err.javaClass.simpleName}")
                }
                .getOrNull()
            ?: return null

        val bmpDrawableBitmap = (drawable as? BitmapDrawable)?.bitmap
        if (bmpDrawableBitmap != null && !bmpDrawableBitmap.isRecycled) {
            return runCatching { compressJpeg(bmpDrawableBitmap, recycleSrc = false) }.getOrNull()
        }

        val (targetW, targetH) = if (drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0) {
            computeScaledSize(drawable.intrinsicWidth, drawable.intrinsicHeight)
        } else {
            MAX_WIDTH to MAX_HEIGHT
        }
        val bitmap = runCatching {
            drawable.toBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        }.getOrNull() ?: return null
        return runCatching { compressJpeg(bitmap, recycleSrc = true) }.getOrNull()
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
        if (width <= 0 || height <= 0) return null
        val pixelStride = plane.pixelStride.coerceAtLeast(1)
        val rowPadding = (plane.rowStride - pixelStride * width).coerceAtLeast(0)
        val buffer = plane.buffer
        buffer.rewind()
        val padded = Bitmap.createBitmap(width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888)
        var cropped: Bitmap? = null
        return try {
            padded.copyPixelsFromBuffer(buffer)
            cropped = if (padded.width == width && padded.height == height) {
                padded
            } else {
                Bitmap.createBitmap(padded, 0, 0, width, height)
            }
            compressJpeg(cropped, recycleSrc = false)
        } finally {
            if (cropped != null && cropped !== padded) {
                cropped.recycle()
            }
            padded.recycle()
        }
    }

    private fun compressJpeg(src: Bitmap, recycleSrc: Boolean): ByteArray? {
        var scaled: Bitmap? = null
        var opaque: Bitmap? = null
        var fallbackBitmap: Bitmap? = null
        try {
            if (src.width <= 0 || src.height <= 0) return null
            val (outW, outH) = computeScaledSize(src.width, src.height)
            scaled = if (outW == src.width && outH == src.height) {
                src
            } else {
                Bitmap.createScaledBitmap(src, outW, outH, true)
            }
            opaque = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            Canvas(opaque).apply {
                drawColor(Color.BLACK)
                drawBitmap(scaled, 0f, 0f, null)
            }

            val attempts = sequence {
                for (q in QUALITY_LADDER) {
                    val out = ByteArrayOutputStream()
                    opaque.compress(Bitmap.CompressFormat.JPEG, q, out)
                    yield(out.toByteArray())
                }
                val fw = (outW * 3 / 4).coerceAtLeast(1)
                val fh = (outH * 3 / 4).coerceAtLeast(1)
                if (fw < outW || fh < outH) {
                    val reduced = Bitmap.createScaledBitmap(opaque, fw, fh, true)
                    fallbackBitmap = reduced
                    for (q in FALLBACK_QUALITY_LADDER) {
                        val out = ByteArrayOutputStream()
                        reduced.compress(Bitmap.CompressFormat.JPEG, q, out)
                        yield(out.toByteArray())
                    }
                }
            }
            return selectFittingJpeg(attempts)
        } finally {
            fallbackBitmap?.recycle()
            opaque?.recycle()
            if (scaled != null && scaled !== src) {
                scaled.recycle()
            }
            if (recycleSrc) {
                src.recycle()
            }
        }
    }
}
