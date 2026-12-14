package com.rabbitcontrol.android.ui.session.window

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import com.rabbitcontrol.android.core.video.NativeVideoStageView
import com.rabbitcontrol.android.ui.session.KeyboardViewport

// Match the host bundle identifier, never a title that happens to mention a terminal.
internal fun isTerminalApp(appId: String) = when (appId.lowercase()) {
    "com.apple.terminal", "com.mitchellh.ghostty", "com.googlecode.iterm2",
    "net.kovidgoyal.kitty", "org.alacritty", "com.github.wez.wezterm", "dev.warp.warp-stable" -> true
    else -> false
}

/** Keep the video and floating menus in the same full-size coordinate space behind the IME. */
internal class WindowViewport : KeyboardViewport() {
    var original by mutableStateOf<IntSize?>(null)
    var point = 32768 to 0
    var anchor = point
        private set

    fun beginTyping(terminal: Boolean) {
        anchor = if (terminal) 32768 to 65535 else point
        scroll = 0f
    }

    // Fit can resize the SurfaceView after both the keyboard and the editor have settled.
    // Read this state during placement so the new bottom triggers another placement by itself.
    var surfaceBottom by mutableIntStateOf(0)

    fun typingOffset(visible: Int, portrait: Boolean, stage: NativeVideoStageView?): Int {
        if (!portrait) return place(visible, stage, anchor.second, portrait = false)
        // The parent column has already reserved the IME and the entire editor/shortcut strip.
        // Dock the picture itself here, even when the last click was near the top of the window.
        val bottom = surfaceBottom.takeIf { it > 0 } ?: full.height
        return offset(visible, bottom.toFloat(), videoBottom = bottom)
    }

    var zoom = 1f
    var panX = 0f
    var panY = 0f
    var cursor = 32768 to 32768
}

internal fun Modifier.windowViewport(
    viewport: WindowViewport, typing: Boolean, stage: NativeVideoStageView?, portrait: Boolean,
) = clipToBounds().layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    if (!typing || viewport.full.width != width) viewport.full = IntSize(width, height)
    val fullHeight = maxOf(height, viewport.full.height)
    val content = measurable.measure(Constraints.fixed(width, fullHeight))
    layout(width, height) {
        val offset = if (typing) viewport.typingOffset(height, portrait, stage) else 0
        content.place(0, offset)
    }
}
