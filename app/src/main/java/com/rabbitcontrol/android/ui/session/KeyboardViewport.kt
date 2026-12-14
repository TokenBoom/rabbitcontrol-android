package com.rabbitcontrol.android.ui.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import com.rabbitcontrol.android.core.video.NativeVideoStageView
import kotlin.math.roundToInt

/** Vertical translation only. The video, pointer and hit testing keep their original scale. */
internal open class KeyboardViewport {
    var full = IntSize.Zero
    var scroll by mutableFloatStateOf(0f)

    fun offset(visible: Int, anchor: Float): Int =
        (visible / 2f - anchor + scroll).roundToInt().coerceIn((visible - full.height).coerceAtMost(0), 0)

    fun pan(dy: Float, visible: Int, anchor: Float) {
        val y = offset(visible, anchor)
        scroll = (y + dy).coerceIn((visible - full.height).coerceAtMost(0).toFloat(), 0f) + anchor - visible / 2f
    }
}

internal class DesktopTypingViewport : KeyboardViewport() {
    private var lastClick: Int? = null
    var anchorY by mutableIntStateOf(65535)
        private set
    var visibleHeight = 0
    private var mappedY = 0f

    fun clicked(y: Int) {
        lastClick = y
    }

    fun begin() {
        anchorY = lastClick ?: 65535
        scroll = 0f
    }

    fun place(height: Int, stage: NativeVideoStageView?): Int {
        visibleHeight = height.coerceIn(0, full.height)
        mappedY = stage?.mapNormalizedToViewPoint(32768, anchorY)?.second ?: full.height.toFloat()
        return offset(visibleHeight, mappedY)
    }

    fun drag(delta: Float) {
        pan(delta, visibleHeight, mappedY)
    }
}

/** Keep the same SurfaceView attached, even while the IME is animating. */
internal fun Modifier.desktopKeyboardViewport(
    viewport: DesktopTypingViewport,
    stage: NativeVideoStageView?,
    visible: Int,
) = clipToBounds().layout { measurable, constraints ->
    val video = measurable.measure(constraints)
    viewport.full = IntSize(video.width, video.height)
    layout(video.width, video.height) {
        video.place(0, viewport.place(visible, stage))
    }
}

/** Store a fraction of the actual free space, including cutouts and navigation insets. */
internal class FloatingKeyboardPosition {
    private var x by mutableFloatStateOf(1f)
    private var y by mutableFloatStateOf(0f)
    val nearTop get() = y < .5f

    fun offset(area: IntSize, panel: IntSize) = IntOffset(
        ((area.width - panel.width).coerceAtLeast(0) * x).roundToInt(),
        ((area.height - panel.height).coerceAtLeast(0) * y).roundToInt(),
    )

    fun drag(dx: Float, dy: Float, area: IntSize, panel: IntSize) {
        val horizontal = area.width - panel.width
        val vertical = area.height - panel.height
        if (horizontal > 0) x = (x + dx / horizontal).coerceIn(0f, 1f)
        if (vertical > 0) y = (y + dy / vertical).coerceIn(0f, 1f)
    }

    fun toggleDock() {
        y = if (nearTop) 1f else 0f
    }
}
