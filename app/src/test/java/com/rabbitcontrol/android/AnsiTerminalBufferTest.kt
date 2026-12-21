package com.rabbitcontrol.android.ui.screens.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnsiTerminalBufferTest {
    @Test
    fun parsesAnsiColorsCursorMoveAndErase() {
        val buf = AnsiTerminalBuffer(initialCols = 40, initialRows = 10)
        buf.feed("\u001B[32mhello\u001B[0m world\r\nline2".toByteArray())
        val text = buf.renderSnapshot().text
        assertTrue(text.contains("hello world"))
        assertTrue(text.contains("line2"))

        buf.feed("\u001B[2J\u001B[1;1Hfresh".toByteArray())
        val cleared = buf.renderSnapshot().text
        assertTrue(cleared.startsWith("fresh"))
    }

    @Test
    fun handlesCharsetDesignatorsAndCursorHorizontalAbsolute() {
        val buf = AnsiTerminalBuffer(initialCols = 40, initialRows = 10)
        buf.feed("\u001B(Bprompt$ \u001B[3Gxx".toByteArray())
        val text = buf.renderSnapshot().text
        assertEquals("prxxpt$", text.trimEnd('\n'))
    }

    @Test
    fun eraseCharacterBlanksCellsWithoutMovingTheCursor() {
        val buf = AnsiTerminalBuffer(initialCols = 40, initialRows = 10)
        buf.feed("abcdef\u001B[3G\u001B[2X".toByteArray())
        assertEquals("ab  ef", buf.renderSnapshot().text)
        buf.feed("Z".toByteArray())
        assertEquals("abZ ef", buf.renderSnapshot().text)

        // No count erases one cell, and a count past the line end stops there.
        buf.feed("\r\nnext\u001B[1;5H\u001B[X".toByteArray())
        assertEquals(listOf("abZ  f", "next"), buf.renderSnapshot().text.lines())
        buf.feed("\u001B[1;2H\u001B[999X".toByteArray())
        assertEquals(listOf("a", "next"), buf.renderSnapshot().text.lines().map { it.trimEnd() })
    }

    @Test
    fun backspaceThenEraseCharacterDropsTheTrailingCharacter() {
        // ConPTY clears the cell PSReadLine removed with ECH instead of writing a space over it.
        val buf = AnsiTerminalBuffer(initialCols = 40, initialRows = 10)
        buf.feed("PS C:\\> dirx\b\u001B[X".toByteArray())
        assertEquals("PS C:\\> dir", buf.renderSnapshot().text.trimEnd())
    }

    @Test
    fun resizesGridCleanly() {
        val buf = AnsiTerminalBuffer(80, 24)
        buf.resize(120, 40)
        assertEquals(120, buf.cols)
        assertEquals(40, buf.rows)
    }
}
