package com.rabbitcontrol.android.ui.session

import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class DesktopKeyboardTest {
    @Test fun keyboardLeavesClickedLineVisibleAndClosingRestoresDesktop() {
        val view = DesktopTypingViewport()
        view.full = IntSize(2670, 1200)
        view.begin()
        assertEquals(65535, view.anchorY)
        assertEquals(-716, view.offset(484, 1140f))
        view.pan(100f, 484, 1140f)
        assertEquals(-616, view.offset(484, 1140f))
        view.pan(5000f, 484, 1140f)
        assertEquals(0, view.offset(484, 1140f))
        view.pan(-5000f, 484, 1140f)
        assertEquals(-716, view.offset(484, 1140f))
        assertEquals(0, view.offset(1200, 1140f))
        view.clicked(8000)
        view.begin()
        assertEquals(8000, view.anchorY)
        assertEquals(0, view.offset(484, 146f))
        assertEquals(-358, view.offset(484, 600f))
    }

    @Test fun smallKeyboardStaysOnScreenAndKeepsItsPositionAcrossResize() {
        val position = FloatingKeyboardPosition()
        val phone = IntSize(2500, 1200)
        val panel = IntSize(1400, 600)
        position.drag(-550f, 300f, phone, panel)
        assertEquals(IntOffset(550, 300), position.offset(phone, panel))
        assertEquals(IntOffset(100, 300), position.offset(IntSize(1600, 1200), panel))
        position.drag(-3000f, 4000f, phone, panel)
        assertEquals(IntOffset(0, 600), position.offset(phone, panel))
        position.toggleDock()
        assertEquals(IntOffset(0, 0), position.offset(phone, panel))
        assertEquals(IntOffset.Zero, position.offset(IntSize(800, 300), panel))
    }
}
