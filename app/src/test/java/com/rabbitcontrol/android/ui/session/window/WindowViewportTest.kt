package com.rabbitcontrol.android.ui.session.window

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class WindowViewportTest {
    @Test fun portraitChatFitsAboveEditorAndExpandedShortcutsRegardlessOfLastClick() {
        val view = WindowViewport()
        view.full = IntSize(1200, 2300)
        // A centered 1100px window. Only the previous click changes between keyboard openings.
        val bottom = 1700
        for (click in listOf(62000, 32768, 0, 3000)) {
            view.point = 32768 to click
            view.beginTyping(isTerminalApp("com.tencent.xinWeChat"))
            view.surfaceBottom = bottom
            fun bottomAt(height: Int) = bottom + view.typingOffset(height, portrait = true, stage = null)
            assertEquals("click=$click", 1443, bottomAt(1443))
            assertEquals("expanded: click=$click", 1316, bottomAt(1316))
            assertEquals("collapsed: click=$click", 1443, bottomAt(1443))
            assertEquals(bottom, bottomAt(2300))
        }
    }

    @Test fun fittingBeforeDuringOrAfterImeAnimationAlwaysEndsAboveTheToolbar() {
        val view = WindowViewport()
        view.full = IntSize(1200, 2300)
        view.point = 12000 to 3000
        val heights = listOf(2300, 1920, 1580, 1443, 1443, 1316, 1443)
        for (fitAt in 0..4) {
            view.beginTyping(terminal = false)
            view.surfaceBottom = 1700
            for ((step, height) in heights.withIndex()) {
                // The host changes aspect ratio independently of the Android IME animation.
                if (step == fitAt) view.surfaceBottom = 2124
                val offset = view.typingOffset(height, portrait = true, stage = null)
                assertEquals("fitAt=$fitAt step=$step", minOf(height, view.surfaceBottom), view.surfaceBottom + offset)
            }
            view.drag(100f)
            assertEquals(1543, view.surfaceBottom + view.typingOffset(1443, true, null))
            view.beginTyping(terminal = false)
            assertEquals(1443, view.surfaceBottom + view.typingOffset(1443, true, null))
        }
    }

    @Test fun portraitTerminalStopsAtTheEditorInsteadOfScrollingIntoTheBlackBars() {
        val view = WindowViewport()
        view.full = IntSize(1200, 2300)
        view.beginTyping(terminal = true)
        // 934 px terminal centered in the portrait stage. The editor starts at y=1443.
        val bottom = 1617
        view.surfaceBottom = bottom
        fun position() = bottom + view.typingOffset(1443, portrait = true, stage = null)
        assertEquals(1443, position())
        view.drag(-1000f)
        assertEquals(1443, position())
        view.drag(40f)
        assertEquals(1483, position())
        view.drag(-40f)
        assertEquals(1443, position())
        assertEquals(0, view.offset(2300, bottom.toFloat(), videoBottom = bottom))
    }

    @Test fun keyboardKeepsBottomFieldVisibleWithoutResizingMac() {
        val view = WindowViewport()
        view.full = IntSize(2400, 1080)
        assertEquals(-780, view.offset(300, 1050f))
        assertEquals(0, view.offset(300, 20f))
        assertEquals(-390, view.offset(300, 540f))
        assertEquals(0, view.offset(1080, 540f))
    }

    @Test fun terminalsStartAtBottomAndOtherWindowsKeepTheLastClick() {
        val view = WindowViewport()
        val click = 21000 to 11000
        view.point = click
        view.scroll = 93f
        for (id in listOf("com.mitchellh.ghostty", "com.apple.Terminal", "com.googlecode.iterm2")) {
            view.beginTyping(isTerminalApp(id))
            assertEquals(65535, view.anchor.second)
            assertEquals(0f, view.scroll)
        }
        view.beginTyping(isTerminalApp("com.apple.TextEdit"))
        assertEquals(click, view.anchor)
    }
}
