package com.rabbitcontrol.android.ui.screens.home

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * Formats 9-digit RabbitControl device IDs as `"XXX XXX XXX"` directly in [TextFieldValue]
 * so Compose accessibility semantics text and selection indices use identical coordinates.
 */
internal object DeviceCodeInputFormatter {
    const val MAX_DIGITS = 9

    fun formatDigits(raw: String): String {
        val digits = raw.filter(Char::isDigit).take(MAX_DIGITS)
        return buildString(digits.length + 2) {
            digits.forEachIndexed { idx, ch ->
                if (idx == 3 || idx == 6) append(' ')
                append(ch)
            }
        }
    }

    fun digitIndexToFormattedOffset(digitIndex: Int, totalDigits: Int): Int {
        val clampedTotal = totalDigits.coerceIn(0, MAX_DIGITS)
        val d = digitIndex.coerceIn(0, clampedTotal)
        return when {
            d <= 3 -> d
            d <= 6 -> d + 1
            else -> d + 2
        }
    }

    fun applyEdit(previous: TextFieldValue, incoming: TextFieldValue): Pair<String, TextFieldValue> {
        if (incoming.text == previous.text) {
            val digits = previous.text.filter(Char::isDigit).take(MAX_DIGITS)
            return digits to incoming
        }

        val delPos = incoming.selection.start
        val deletedSingleSeparator =
            incoming.text.length == previous.text.length - 1 &&
                incoming.selection.collapsed &&
                delPos in 0 until previous.text.length &&
                previous.text[delPos] == ' ' &&
                previous.text.removeRange(delPos, delPos + 1) == incoming.text

        if (deletedSingleSeparator) {
            val digitsBefore = previous.text.substring(0, delPos).filter(Char::isDigit)
            val digitsAfter = previous.text.substring(delPos + 1).filter(Char::isDigit)
            val updatedBefore = if (digitsBefore.isNotEmpty()) digitsBefore.dropLast(1) else ""
            val combinedDigits = (updatedBefore + digitsAfter).take(MAX_DIGITS)
            val formatted = formatDigits(combinedDigits)
            val mappedCursor = digitIndexToFormattedOffset(updatedBefore.length, combinedDigits.length)
            return combinedDigits to TextFieldValue(formatted, TextRange(mappedCursor))
        }

        val digits = incoming.text.filter(Char::isDigit).take(MAX_DIGITS)
        val formatted = formatDigits(digits)
        val rawStart = incoming.selection.start.coerceIn(0, incoming.text.length)
        val rawEnd = incoming.selection.end.coerceIn(0, incoming.text.length)
        val digitsBeforeStart = incoming.text.substring(0, rawStart).count(Char::isDigit)
        val digitsBeforeEnd = incoming.text.substring(0, rawEnd).count(Char::isDigit)
        val mappedStart = digitIndexToFormattedOffset(digitsBeforeStart, digits.length)
        val mappedEnd = digitIndexToFormattedOffset(digitsBeforeEnd, digits.length)
        return digits to TextFieldValue(formatted, TextRange(mappedStart, mappedEnd))
    }
}
