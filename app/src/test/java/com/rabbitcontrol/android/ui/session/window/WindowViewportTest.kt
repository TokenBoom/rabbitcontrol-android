package com.rabbitcontrol.android.ui.session.window

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class WindowViewportTest {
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
