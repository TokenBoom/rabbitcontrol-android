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

    var zoom = 1f
    var panX = 0f
    var panY = 0f
    var cursor = 32768 to 32768
}

internal fun Modifier.windowViewport(
    viewport: WindowViewport, typing: Boolean, stage: NativeVideoStageView?,
) = clipToBounds().layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    if (!typing || viewport.full.width != width) viewport.full = IntSize(width, height)
    val fullHeight = maxOf(height, viewport.full.height)
    val content = measurable.measure(Constraints.fixed(width, fullHeight))
    layout(width, height) {
        val (x, y) = viewport.anchor
        val anchor = stage?.mapNormalizedToViewPoint(x, y)?.second ?: fullHeight / 2f
        content.place(0, if (typing) viewport.offset(height, anchor) else 0)
    }
}
