package com.rabbitcontrol.android.ui.session.window

import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import org.junit.Assert.*
import org.junit.Test

class WindowEditorTest {
    @Test fun writingEditedChineseDoesNotSendEnterAndCanBeRecovered() {
        val editor = WindowEditor()
        val text = "中".repeat(256) + "改了这里\n" + "文".repeat(256) + "😀"
        editor.value = TextFieldValue(text, TextRange(257))
        val writes = mutableListOf<String>()
        editor.write { writes.add(it) }
        assertEquals(listOf(text), writes)
        assertEquals("", editor.value.text)
        editor.restore()
        assertEquals(text, editor.value.text)
        assertEquals(257, editor.value.selection.start)
    }

    @Test fun composingOrRejectedTextStaysInTheDraft() {
        val editor = WindowEditor()
        editor.value = TextFieldValue("ni", composition = TextRange(0, 2))
        assertFalse(editor.write { error("unconfirmed pinyin") })
        editor.value = TextFieldValue("你")
        assertFalse(editor.write { false })
        assertEquals("你", editor.value.text)
    }

    @Test fun keysAndTextStayOnTheOriginalWindow() {
        var focused = 7
        val sent = mutableListOf<String>()
        val input = WindowInput(7, { focused == 7 }, { w, t -> sent.add("$w $t") },
            { w, sc, down, _ -> sent.add("$w $sc $down") })
        assertTrue(input.insert("你好", true))
        input.tap(28)
        input.hardware(29, true, 1)
        focused = 8
        input.close()
        input.tap(28)
        assertFalse(input.insert("no", true))
        assertEquals(listOf("7 你好", "7 28 true", "7 28 false", "7 29 true", "7 29 false"), sent)
    }

    @Test fun fallbackRejectsTheWholeDraftBeforeSendingUnsupportedCharacters() {
        val sent = mutableListOf<Int>()
        val input = WindowInput(7, { true }, { _, _ -> error("no Unicode") },
            { _, sc, down, _ -> if (down) sent.add(sc) })
        assertFalse(input.insert("abc中文", false))
        assertFalse(input.insert("run\n", false))
        assertTrue(sent.isEmpty())
        assertTrue(input.insert("aA", false))
        assertEquals(listOf(30, 42, 30), sent)
    }

    @Test fun draftAndModeAreIndependentForEachWindow() {
        val first = WindowEditor()
        first.live = true
        first.value = TextFieldValue("first")
        val second = WindowEditor()
        assertFalse(second.live)
        second.value = TextFieldValue("second")
        second.write { true }
        assertEquals("first", first.value.text)
        assertTrue(first.live)
        assertFalse(first.canRestore)
    }

    @Test fun remoteEnterWaitsForExplicitWriteAndDoesNotReplayTheDraft() {
        val editor = WindowEditor()
        val sent = mutableListOf<String>()
        editor.value = TextFieldValue("ls")
        assertFalse(editor.enter { sent.add("enter") })
        assertTrue(sent.isEmpty())
        assertTrue(editor.write { sent.add(it) })
        assertEquals(listOf("ls"), sent)
        assertTrue(editor.enter { sent.add("enter") })
        assertEquals(listOf("ls", "enter"), sent)
        editor.restore()
        assertEquals("ls", editor.value.text)
        assertFalse(editor.enter { sent.add("enter") })
        editor.live = true
        assertTrue(editor.enter { sent.add("enter") })
        assertEquals("ls", editor.value.text)
    }

    @Test fun remoteEnterKeepsKeyboardOpenByDefaultForToolbarAndLiveInput() {
        val events = mutableListOf<String>()
        val input = WindowInput(4, { true }, { _, _ -> true },
            { _, code, down, _ -> events.add("$code $down") }, onHideKeyboard = { events.add("hide") })
        input.tap(28)
        input.hardware(28, true, 0)
        input.hardware(28, false, 0)
        assertEquals(listOf("28 true", "28 false", "28 true", "28 false"), events)
    }

    @Test fun remoteEnterClosesAfterKeyUpOnlyWhenDeliveredWithoutModifiers() {
        val events = mutableListOf<String>()
        val input = WindowInput(4, { true }, { _, _ -> true },
            { _, code, down, _ -> events.add("$code $down") }, onHideKeyboard = { events.add("hide") })
        input.hideOnEnter = true
        input.tap(28)
        assertEquals(listOf("28 true", "28 false", "hide"), events)
        events.clear()
        input.hardware(28, true, 0)
        input.hardware(28, false, 0)
        input.hardware(28, false, 0)
        assertEquals(listOf("28 true", "28 false", "hide"), events)
        events.clear()
        input.tap(28, 42)
        input.hideOnEnter = false
        input.tap(28)
        input.hideOnEnter = true
        input.close()
        input.tap(28)
        assertFalse("hide" in events)
    }
}
