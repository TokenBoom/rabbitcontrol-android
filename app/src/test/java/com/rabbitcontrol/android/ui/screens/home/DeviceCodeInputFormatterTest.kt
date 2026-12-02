package com.rabbitcontrol.android.ui.screens.home

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceCodeInputFormatterTest {

    @Test
    fun sequentialTypingFormatsGroupsAndCapsAtNineDigits() {
        var current = TextFieldValue("", TextRange(0))
        val typed = "1234567890"
        val states = mutableListOf<Pair<String, TextFieldValue>>()

        for (ch in typed) {
            val pos = current.selection.end
            val incomingText = current.text.substring(0, pos) + ch + current.text.substring(pos)
            val incoming = TextFieldValue(incomingText, TextRange(pos + 1))
            val (digits, next) = DeviceCodeInputFormatter.applyEdit(current, incoming)
            states.add(digits to next)
            current = next
        }

        // Crosses 3rd -> 4th digit boundary cleanly
        assertEquals("123" to TextFieldValue("123", TextRange(3)), states[2])
        assertEquals("1234" to TextFieldValue("123 4", TextRange(5)), states[3])

        // Crosses 6th -> 7th digit boundary cleanly
        assertEquals("123456" to TextFieldValue("123 456", TextRange(7)), states[5])
        assertEquals("1234567" to TextFieldValue("123 456 7", TextRange(9)), states[6])

        // Caps at 9 digits even when a 10th digit is typed
        assertEquals("123456789" to TextFieldValue("123 456 789", TextRange(11)), states[8])
        assertEquals("123456789" to TextFieldValue("123 456 789", TextRange(11)), states[9])
    }

    @Test
    fun sequentialBackspaceDeletesAllNineDigitsCleanlyToZero() {
        var digits = "123456789"
        var current = TextFieldValue("123 456 789", TextRange(11))

        val history = mutableListOf<Pair<String, TextFieldValue>>()
        while (current.text.isNotEmpty()) {
            val pos = current.selection.start
            val incomingText = current.text.removeRange(pos - 1, pos)
            val incoming = TextFieldValue(incomingText, TextRange(pos - 1))
            val result = DeviceCodeInputFormatter.applyEdit(current, incoming)
            digits = result.first
            current = result.second
            history.add(result)
        }

        // Verify crossing 7->6 and 4->3 separator boundaries and reaching empty at cursor 0
        assertEquals("12345678" to TextFieldValue("123 456 78", TextRange(10)), history[0])
        assertEquals("123456" to TextFieldValue("123 456", TextRange(7)), history[2])
        assertEquals("1234" to TextFieldValue("123 4", TextRange(5)), history[4])
        assertEquals("123" to TextFieldValue("123", TextRange(3)), history[5])
        assertEquals("1" to TextFieldValue("1", TextRange(1)), history[7])
        assertEquals("" to TextFieldValue("", TextRange(0)), history[8])
        assertEquals("", digits)
        assertEquals(9, history.size)
    }

    @Test
    fun backspaceDirectlyOnSeparatorSpaceDeletesPrecedingDigit() {
        // Simulates Backspace when caret is right after first space: "123 |456" -> deletes space at index 3
        val previous = TextFieldValue("123 456", TextRange(4))
        val incoming = TextFieldValue("123456", TextRange(3))

        val (digits, next) = DeviceCodeInputFormatter.applyEdit(previous, incoming)

        assertEquals("12456", digits)
        assertEquals("124 56", next.text)
        assertEquals(TextRange(2), next.selection)
    }

    @Test
    fun midTextInsertionAndSelectAllPreserveExpectedSelection() {
        // Insert '9' right before first space: "123| 456" -> "123 945 6" with cursor after '9' (index 5)
        val previous = TextFieldValue("123 456", TextRange(3))
        val incomingInsert = TextFieldValue("1239 456", TextRange(4))
        val (insertDigits, afterInsert) = DeviceCodeInputFormatter.applyEdit(previous, incomingInsert)
        assertEquals("1239456", insertDigits)
        assertEquals("123 945 6", afterInsert.text)
        assertEquals(TextRange(5), afterInsert.selection)

        // Select All on formatted 9-digit text preserves 0..11 range unchanged
        val full = TextFieldValue("123 456 789", TextRange(11))
        val selectAll = TextFieldValue("123 456 789", TextRange(0, 11))
        val (selDigits, afterSelectAll) = DeviceCodeInputFormatter.applyEdit(full, selectAll)
        assertEquals("123456789", selDigits)
        assertEquals(TextFieldValue("123 456 789", TextRange(0, 11)), afterSelectAll)
    }
}
