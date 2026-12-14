package com.rabbitcontrol.android.core.video

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import com.rabbitcontrol.android.core.session.RemoteCursorShape
import kotlin.math.roundToInt

/**
 * Pure native FrameLayout hosting:
 * 1. Hardware-composited zero-copy [SurfaceView] (120Hz display mode + `Surface.setFrameRate`).
 * 2. Dedicated tiny hardware-layer [HardwareCursorOverlayView] updated strictly via RenderNode
 *    `translationX`/`translationY` (zero full-screen Canvas invalidation or overdraw).
 * 3. Lightweight [TapRippleOverlayView] animated on RenderThread and `GONE` when idle.
 */
class NativeVideoStageView(
    context: Context,
    private val onSurfaceReady: (Surface) -> Unit,
    private val onSurfaceLost: (Surface) -> Unit,
) : FrameLayout(context), SurfaceHolder.Callback {

    val surfaceView: SurfaceView = SurfaceView(context)
    private val density = resources.displayMetrics.density
    private val cursorHotspotPx = 2f * density
    private val cursorView = HardwareCursorOverlayView(context, density, cursorHotspotPx)
    private val defaultCursorW = (20f * density).roundToInt().coerceAtLeast(16)
    private val defaultCursorH = (26f * density).roundToInt().coerceAtLeast(20)
    private var cursorHotspotX = cursorHotspotPx
    private var cursorHotspotY = cursorHotspotPx
    private var remoteCursorHidden = false
    private var remoteCursorShapeId = 0L
    private val maxCursorPx = (64f * density).roundToInt()
    private val rippleSizePx = (52f * density).roundToInt().coerceAtLeast(32)
    private val rippleView = TapRippleOverlayView(context, density)
    private val dragRing = TapRippleOverlayView(context, density).apply {
        setRippleColor(0xFF34C759.toInt())
    }
    private val ringSize = (34f * density).roundToInt()

    private var videoWidth = 1920
    private var videoHeight = 1080
    private var targetFps = 120f

    var zoomScale: Float = 1f
        private set
    var panX: Float = 0f
        private set
    var panY: Float = 0f
        private set
    var onZoomChanged: ((Float) -> Unit)? = null
    var onVideoBottomChanged: ((Int) -> Unit)? = null

    var baseStageWidth: Int = 1
        private set
    var baseStageHeight: Int = 1
        private set

    private var cursorNormX: Int = 32768
    private var cursorNormY: Int = 32768
    private var cursorVisible: Boolean = true

    init {
        setBackgroundColor(0xFF000000.toInt())
        clipChildren = true
        clipToPadding = true
        addView(surfaceView, LayoutParams(1, 1, Gravity.CENTER))
        surfaceView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> reportVideoBottom() }

        addView(dragRing, LayoutParams(ringSize, ringSize, Gravity.TOP or Gravity.START))
        addView(cursorView, LayoutParams(defaultCursorW, defaultCursorH, Gravity.TOP or Gravity.START))
        addView(rippleView, LayoutParams(rippleSizePx, rippleSizePx, Gravity.TOP or Gravity.START))

        surfaceView.holder.addCallback(this)
    }

    fun updateStreamGeometry(width: Int, height: Int, fps: Int) {
        val w = width.coerceAtLeast(2)
        val h = height.coerceAtLeast(2)
        val f = fps.coerceAtLeast(30).toFloat()
        val sizeChanged = w != videoWidth || h != videoHeight
        val fpsChanged = f != targetFps
        videoWidth = w
        videoHeight = h
        targetFps = f
        if (sizeChanged) {
            post {
                if (this.width > 0 && this.height > 0) {
                    layoutVideoSurface(this.width, this.height)
                }
                requestLayout()
                setZoomAndPan(zoomScale, panX, panY)
            }
        }
        if (fpsChanged) {
            applySurfaceFrameRate()
        }
    }

    // Fit changes the laid-out bounds asynchronously. Zoom and pan change only the transform.
    private fun reportVideoBottom() {
        val notify = onVideoBottomChanged ?: return
        if (surfaceView.height <= 1) return
        val scaledExtra = (surfaceView.height - surfaceView.pivotY) * (surfaceView.scaleY - 1f)
        notify((surfaceView.bottom + surfaceView.translationY + scaledExtra).roundToInt())
    }

    fun setZoomAndPan(scale: Float, newPanX: Float, newPanY: Float) {
        val clampedScale = scale.coerceIn(1f, 4f)
        val changed = kotlin.math.abs(clampedScale - zoomScale) > 0.005f
        zoomScale = clampedScale
        val maxPanX = ((baseStageWidth * (clampedScale - 1f)) / 2f).coerceAtLeast(0f)
        val maxPanY = ((baseStageHeight * (clampedScale - 1f)) / 2f).coerceAtLeast(0f)
        panX = if (clampedScale <= 1.01f) 0f else newPanX.coerceIn(-maxPanX, maxPanX)
        panY = if (clampedScale <= 1.01f) 0f else newPanY.coerceIn(-maxPanY, maxPanY)
        surfaceView.scaleX = zoomScale
        surfaceView.scaleY = zoomScale
        surfaceView.translationX = panX
        surfaceView.translationY = panY
        reportVideoBottom()
        syncCursorTranslation()
        if (changed) {
            onZoomChanged?.invoke(zoomScale)
        }
    }

    fun updateCursorOverlay(normX: Int, normY: Int, visible: Boolean = cursorVisible) {
        cursorNormX = normX.coerceIn(0, 65535)
        cursorNormY = normY.coerceIn(0, 65535)
        setCursorVisibility(visible)
        syncCursorTranslation()
    }

    fun setCursorVisibility(visible: Boolean) {
        val shown = visible && !remoteCursorHidden
        if (cursorVisible == visible && (cursorView.visibility == View.VISIBLE) == shown) {
            return
        }
        cursorVisible = visible
        cursorView.visibility = if (shown) View.VISIBLE else View.GONE
        if (shown) {
            syncCursorTranslation()
        }
    }

    /**
     * Mirrors the host's smart-mode cursor: hides the local pointer while the remote one is hidden and
     * swaps the arrow for the remote shape, sized by logical points so it matches the default arrow.
     */
    fun applyRemoteCursorShape(shape: RemoteCursorShape?) {
        remoteCursorHidden = shape?.visible == false
        val custom = shape?.takeIf { it.hasCustomShape }
        if ((custom?.shapeId ?: 0L) != remoteCursorShapeId) {
            remoteCursorShapeId = custom?.shapeId ?: 0L
            val bitmap = custom?.let(::rgbaToBitmap)
            val lp = cursorView.layoutParams
            if (bitmap != null && custom != null) {
                val pxPerDp = density / custom.pixelsPerPoint
                lp.width = (custom.width * pxPerDp).roundToInt().coerceIn(4, maxCursorPx)
                lp.height = (custom.height * pxPerDp).roundToInt().coerceIn(4, maxCursorPx)
                cursorHotspotX = custom.hotspotX * lp.width / custom.width.toFloat()
                cursorHotspotY = custom.hotspotY * lp.height / custom.height.toFloat()
            } else {
                lp.width = defaultCursorW
                lp.height = defaultCursorH
                cursorHotspotX = cursorHotspotPx
                cursorHotspotY = cursorHotspotPx
            }
            cursorView.layoutParams = lp
            cursorView.setShapeBitmap(bitmap)
        }
        val shown = cursorVisible && !remoteCursorHidden
        cursorView.visibility = if (shown) View.VISIBLE else View.GONE
        if (shown) syncCursorTranslation()
    }

    private fun rgbaToBitmap(shape: RemoteCursorShape): Bitmap? {
        val rgba = shape.rgba ?: return null
        val pixels = IntArray(shape.width * shape.height) { i ->
            val o = i * 4
            ((rgba[o + 3].toInt() and 0xFF) shl 24) or
                ((rgba[o].toInt() and 0xFF) shl 16) or
                ((rgba[o + 1].toInt() and 0xFF) shl 8) or
                (rgba[o + 2].toInt() and 0xFF)
        }
        return runCatching { Bitmap.createBitmap(pixels, shape.width, shape.height, Bitmap.Config.ARGB_8888) }.getOrNull()
    }

    fun setDragIndicator(dragging: Boolean) {
        dragRing.visibility = if (dragging) View.VISIBLE else View.GONE
        if (dragging) syncCursorTranslation()
    }

    private fun syncCursorTranslation() {
        if ((!cursorVisible && dragRing.visibility != View.VISIBLE) || width <= 0 || height <= 0 || baseStageWidth <= 1 || baseStageHeight <= 1) {
            return
        }
        val (vx, vy) = mapNormalizedToViewPoint(cursorNormX, cursorNormY)
        if (dragRing.visibility == View.VISIBLE) {
            dragRing.translationX = vx - ringSize / 2f
            dragRing.translationY = vy - ringSize / 2f
        }
        cursorView.translationX = vx - cursorHotspotX
        cursorView.translationY = vy - cursorHotspotY
    }

    fun triggerTapRipple(normX: Int, normY: Int, color: Int, durationMs: Long = 220L) {
        if (width <= 0 || height <= 0 || baseStageWidth <= 1 || baseStageHeight <= 1) return
        val (vx, vy) = mapNormalizedToViewPoint(normX, normY)
        val half = rippleSizePx * 0.5f
        rippleView.animate().cancel()
        rippleView.setRippleColor(color)
        rippleView.translationX = vx - half
        rippleView.translationY = vy - half
        rippleView.scaleX = 0.35f
        rippleView.scaleY = 0.35f
        rippleView.alpha = 0.88f
        rippleView.visibility = View.VISIBLE
        rippleView.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(0f)
            .setDuration(durationMs)
            .setInterpolator(RIPPLE_INTERPOLATOR)
            .withEndAction { rippleView.visibility = View.GONE }
            .start()
    }

    fun toggleZoomAt(x: Float, y: Float) {
        if (zoomScale > 1.02f) {
            resetZoom()
            return
        }
        // Keep the tapped point under the same spot as the video expands.
        setZoomAndPan(2f, width / 2f - x, height / 2f - y)
    }

    fun locateCursor() {
        if (zoomScale > 1.02f) {
            val (x, y) = mapNormalizedToViewPoint(cursorNormX, cursorNormY)
            setZoomAndPan(zoomScale, panX + width / 2f - x, panY + height / 2f - y)
        }
        triggerTapRipple(cursorNormX, cursorNormY, 0xFF4C8DFF.toInt(), durationMs = 750L)
    }

    fun stepZoomIn(): Float {
        val steps = floatArrayOf(1f, 1.5f, 2f, 2.5f, 3f, 4f)
        val next = steps.firstOrNull { it > zoomScale + 0.08f } ?: 4f
        setZoomAndPan(next, panX, panY)
        return zoomScale
    }

    fun stepZoomOut(): Float {
        val steps = floatArrayOf(1f, 1.5f, 2f, 2.5f, 3f, 4f)
        val prev = steps.lastOrNull { it < zoomScale - 0.08f } ?: 1f
        if (prev <= 1.01f) {
            resetZoom()
        } else {
            setZoomAndPan(prev, panX, panY)
        }
        return zoomScale
    }

    fun resetZoom() {
        setZoomAndPan(1f, 0f, 0f)
    }

    /**
     * When zoomed in (>1x), keeps the remote cursor `(normX, normY)` comfortably inside the
     * visible viewport with a ~14% safety margin by smoothly panning the zoomed stage.
     */
    fun ensureCursorVisible(normX: Int, normY: Int) {
        if (zoomScale <= 1.02f || width <= 0 || height <= 0 || baseStageWidth <= 1 || baseStageHeight <= 1) {
            return
        }
        val relX = (normX / 65535f - 0.5f) * baseStageWidth
        val relY = (normY / 65535f - 0.5f) * baseStageHeight
        val screenCursorX = width * 0.5f + relX * zoomScale + panX
        val screenCursorY = height * 0.5f + relY * zoomScale + panY

        val marginX = width * 0.14f
        val marginY = height * 0.14f
        var dx = 0f
        var dy = 0f
        if (screenCursorX < marginX) dx = marginX - screenCursorX
        else if (screenCursorX > width - marginX) dx = (width - marginX) - screenCursorX
        if (screenCursorY < marginY) dy = marginY - screenCursorY
        else if (screenCursorY > height - marginY) dy = (height - marginY) - screenCursorY

        if (dx != 0f || dy != 0f) {
            setZoomAndPan(zoomScale, panX + dx, panY + dy)
        }
    }

    /**
     * Maps touch `(viewX, viewY)` in this container's coordinates through the inverse zoom/pan
     * transform onto normalized `0..65535` remote screen coordinates.
     */
    fun mapViewPointToNormalized(viewX: Float, viewY: Float): Pair<Int, Int>? {
        if (width <= 0 || height <= 0 || baseStageWidth <= 1 || baseStageHeight <= 1) return null
        val localFromCenterX = (viewX - width * 0.5f - panX) / zoomScale
        val localFromCenterY = (viewY - height * 0.5f - panY) / zoomScale
        val surfaceX = localFromCenterX + baseStageWidth * 0.5f
        val surfaceY = localFromCenterY + baseStageHeight * 0.5f
        val nx = ((surfaceX / baseStageWidth) * 65535f).roundToInt().coerceIn(0, 65535)
        val ny = ((surfaceY / baseStageHeight) * 65535f).roundToInt().coerceIn(0, 65535)
        return nx to ny
    }

    /** Maps remote normalized `(normX, normY)` back to screen pixel coordinates inside this stage. */
    fun mapNormalizedToViewPoint(normX: Int, normY: Int): Pair<Float, Float> {
        val relX = (normX / 65535f - 0.5f) * baseStageWidth
        val relY = (normY / 65535f - 0.5f) * baseStageHeight
        val vx = width * 0.5f + relX * zoomScale + panX
        val vy = height * 0.5f + relY * zoomScale + panY
        return vx to vy
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val containerW = MeasureSpec.getSize(widthMeasureSpec)
        val containerH = MeasureSpec.getSize(heightMeasureSpec)
        if (containerW > 0 && containerH > 0) {
            layoutVideoSurface(containerW, containerH)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val prevW = baseStageWidth
        val prevH = baseStageHeight
        layoutVideoSurface(w, h)
        if ((prevW <= 1 || prevH <= 1) && w > 0 && h > 0) {
            post { requestLayout() }
        }
        setZoomAndPan(zoomScale, panX, panY)
        syncCursorTranslation()
    }

    private fun layoutVideoSurface(containerW: Int, containerH: Int) {
        if (containerW <= 0 || containerH <= 0) return
        val factor = minOf(
            containerW.toDouble() / videoWidth.toDouble(),
            containerH.toDouble() / videoHeight.toDouble(),
        )
        val w = (factor * videoWidth).roundToInt().coerceAtLeast(2)
        val h = (factor * videoHeight).roundToInt().coerceAtLeast(2)
        baseStageWidth = w
        baseStageHeight = h
        val lp = surfaceView.layoutParams as? LayoutParams
        if (lp == null || lp.width != w || lp.height != h) {
            surfaceView.layoutParams = LayoutParams(w, h, Gravity.CENTER)
        }
        setZoomAndPan(zoomScale, panX, panY)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        Log.d(
            "RC_DIAG",
            "NativeVideoStageView surfaceCreated size=${surfaceView.width}x${surfaceView.height} stage=${baseStageWidth}x${baseStageHeight}",
        )
        applyPreferredDisplayRefreshRate()
        applySurfaceFrameRate()
        onSurfaceReady(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        applySurfaceFrameRate()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        Log.d("RC_DIAG", "NativeVideoStageView surfaceDestroyed")
        onSurfaceLost(holder.surface)
    }

    private fun applySurfaceFrameRate() {
        val surface = surfaceView.holder.surface
        if (Build.VERSION.SDK_INT >= 30 && surface.isValid) {
            runCatching {
                surface.setFrameRate(
                    targetFps,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                    Surface.CHANGE_FRAME_RATE_ALWAYS,
                )
            }
        }
    }

    private fun applyPreferredDisplayRefreshRate() {
        val activity = context as? Activity ?: return
        val window = activity.window ?: return
        val display = if (Build.VERSION.SDK_INT >= 30) activity.display else @Suppress("DEPRECATION") window.windowManager.defaultDisplay
        display ?: return
        val cur = display.mode
        val best = display.supportedModes
            .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            .maxByOrNull { it.refreshRate }
        if (best != null && best.refreshRate >= 89f && window.attributes.preferredDisplayModeId != best.modeId) {
            val attrs = window.attributes
            attrs.preferredDisplayModeId = best.modeId
            window.attributes = attrs
        }
    }

    private companion object {
        val RIPPLE_INTERPOLATOR = DecelerateInterpolator()
    }
}

private class HardwareCursorOverlayView(
    context: Context,
    density: Float,
    hotspotPx: Float,
) : View(context) {
    private val arrowPath = Path().apply {
        val x = hotspotPx
        val y = hotspotPx
        moveTo(x, y)
        lineTo(x, y + 17f * density)
        lineTo(x + 4.3f * density, y + 13.2f * density)
        lineTo(x + 7.5f * density, y + 19.6f * density)
        lineTo(x + 10.1f * density, y + 18.3f * density)
        lineTo(x + 6.9f * density, y + 12.0f * density)
        lineTo(x + 12.2f * density, y + 11.8f * density)
        close()
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF10141A.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        strokeJoin = Paint.Join.ROUND
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    private var shapeBitmap: Bitmap? = null
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bitmapDst = Rect()

    fun setShapeBitmap(bitmap: Bitmap?) {
        shapeBitmap = bitmap
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val bitmap = shapeBitmap
        if (bitmap != null) {
            bitmapDst.set(0, 0, width, height)
            canvas.drawBitmap(bitmap, null, bitmapDst, bitmapPaint)
            return
        }
        canvas.drawPath(arrowPath, fillPaint)
        canvas.drawPath(arrowPath, strokePaint)
    }
}

private class TapRippleOverlayView(
    context: Context,
    private val density: Float,
) : View(context) {
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    fun setRippleColor(color: Int) {
        if (ringPaint.color != color) {
            ringPaint.color = color
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val radius = (minOf(cx, cy) - 2f * density).coerceAtLeast(4f)
        canvas.drawCircle(cx, cy, radius, ringPaint)
    }
}
