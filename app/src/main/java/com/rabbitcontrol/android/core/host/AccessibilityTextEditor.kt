package com.rabbitcontrol.android.core.host

/**
 * Pure-Kotlin text editing, Set-1 scancode mapping, modifier decoding, and rapid-repeat shadow
 * cursor resolution for [RabbitAccessibilityService].
 */
internal object AccessibilityTextEditor {
    // rc-input modifier_bits (crates/rc-input/src/batch.rs)
    const val MOD_CTRL = 0x11          // LEFT_CTRL (0x01) | RIGHT_CTRL (0x10)
    const val MOD_SHIFT = 0x22         // LEFT_SHIFT (0x02) | RIGHT_SHIFT (0x20)
    const val MOD_ALT = 0x44           // LEFT_ALT (0x04) | RIGHT_ALT (0x40)
    const val MOD_GUI = 0x88           // LEFT_GUI (0x08) | RIGHT_GUI (0x80)
    const val MOD_PRIMARY_SHORTCUT = MOD_CTRL or MOD_GUI

    const val SC_ESC = 0x01
    const val SC_BACKSPACE = 0x0E
    const val SC_TAB = 0x0F
    const val SC_ENTER = 0x1C
    const val SC_NUMPAD_ENTER = 0xE01C
    const val SC_A = 0x1E
    const val SC_X = 0x2D
    const val SC_C = 0x2E
    const val SC_V = 0x2F
    const val SC_HOME = 0xE047
    const val SC_UP = 0xE048
    const val SC_LEFT = 0xE04B
    const val SC_RIGHT = 0xE04D
    const val SC_END = 0xE04F
    const val SC_DOWN = 0xE050
    const val SC_DELETE = 0xE053
    const val SC_LWIN = 0xE05B
    const val SC_RWIN = 0xE05C

    const val SHADOW_STALE_TEXT_COALESCE_MS = 250L
    const val SHADOW_CURSOR_GUARD_MS = 30_000L
    const val EVENT_SELECTION_RESTORE_WINDOW_MS = 500L

    data class TextEditResult(
        val newText: String,
        val newCursor: Int,
        val deleteStart: Int,
        val deleteEnd: Int,
        val changed: Boolean,
    )

    data class PendingEditShadow(
        val windowId: Int,
        val preText: String,
        val postText: String,
        val postCursor: Int,
        val timestampMs: Long,
        val lastInserted: String = "",
    )

    class GuiTapTracker {
        private var guiDown = false
        private var chordUsed = false

        val isGuiDown: Boolean
            get() = guiDown

        /**
         * Tracks GUI (Win/Cmd) press/release pairs.
         * Returns `true` ONLY when GUI is released after being tapped alone without any other key.
         */
        fun onKey(scancode: Int, pressed: Boolean, modifiers: Int = 0): Boolean {
            if (scancode == SC_LWIN || scancode == SC_RWIN) {
                return if (pressed) {
                    if (!guiDown) {
                        guiDown = true
                        chordUsed = false
                    }
                    false
                } else {
                    val shouldTriggerHome = guiDown && !chordUsed
                    guiDown = false
                    chordUsed = false
                    shouldTriggerHome
                }
            }
            if (pressed) {
                if ((modifiers and MOD_GUI) == 0) {
                    // Self-heal missed GUI release if the controller reports GUI modifier is no longer held.
                    guiDown = false
                    chordUsed = false
                } else if (guiDown) {
                    chordUsed = true
                }
            }
            return false
        }

        fun reset() {
            guiDown = false
            chordUsed = false
        }
    }

    /**
     * Returns true when a primary editing shortcut modifier (Ctrl, or actively tracked GUI/Cmd)
     * is held without Shift or Alt, preventing stale macOS Cmd bits from hijacking normal typing.
     */
    fun isPrimaryShortcutActive(modifiers: Int, guiDown: Boolean): Boolean {
        val ctrlHeld = (modifiers and MOD_CTRL) != 0
        val guiHeld = (modifiers and MOD_GUI) != 0 && guiDown
        return (ctrlHeld || guiHeld) && (modifiers and (MOD_SHIFT or MOD_ALT)) == 0
    }

    fun sanitizeEditableText(
        rawText: String?,
        isShowingHintText: Boolean,
        hintText: String?,
        lastCommittedText: String?,
    ): String {
        if (isShowingHintText) return ""
        val text = rawText.orEmpty()
        if (text.isEmpty()) return ""
        if (text.all { it == '\u200B' || it == '\u200C' || it == '\u200D' || it == '\uFEFF' }) {
            return ""
        }
        if (!hintText.isNullOrEmpty() && text == hintText && text != lastCommittedText) {
            return ""
        }
        return text
    }

    fun matchesCommittedText(actualText: String, expectedText: String): Boolean {
        if (actualText == expectedText) return true
        return actualText.trimEnd('\n', '\r', '\u200B', '\u200C', '\u200D', '\uFEFF') ==
            expectedText.trimEnd('\n', '\r', '\u200B', '\u200C', '\u200D', '\uFEFF')
    }

    /**
     * Returns the cursor offset to apply when [currentText] matches [expectedText] and the widget
     * either reset selection to `0..0` after `ACTION_SET_TEXT` or misplaced a mid-text edit cursor.
     */
    fun computeSelectionRestoreTarget(
        currentText: String,
        expectedText: String,
        curSelStart: Int,
        curSelEnd: Int,
        targetCursor: Int,
    ): Int? {
        if (!matchesCommittedText(currentText, expectedText)) return null
        val targetPos = targetCursor.coerceIn(0, currentText.length)
        val resetToZero = curSelStart == 0 && curSelEnd == 0 && targetPos > 0
        val misplacedMidText = targetPos < currentText.length &&
            (curSelStart != targetPos || curSelEnd != targetPos)
        return if (resetToZero || misplacedMidText) targetPos else null
    }

    fun resolveEffectiveTextAndSelection(
        windowId: Int,
        rawText: String,
        rawSelStart: Int,
        rawSelEnd: Int,
        shadow: PendingEditShadow?,
        nowMs: Long,
    ): Triple<String, Int, Int> {
        if (shadow != null &&
            shadow.windowId == windowId &&
            nowMs - shadow.timestampMs in 0L..SHADOW_CURSOR_GUARD_MS
        ) {
            if (rawText == shadow.preText &&
                rawText != shadow.postText &&
                nowMs - shadow.timestampMs <= SHADOW_STALE_TEXT_COALESCE_MS
            ) {
                val c = shadow.postCursor.coerceIn(0, shadow.postText.length)
                return Triple(shadow.postText, c, c)
            }
            if (matchesCommittedText(rawText, shadow.postText) &&
                rawSelStart == 0 &&
                rawSelEnd == 0 &&
                shadow.postCursor > 0
            ) {
                val c = shadow.postCursor.coerceIn(0, rawText.length)
                return Triple(rawText, c, c)
            }
            if (shadow.lastInserted.isNotEmpty() &&
                rawText == shadow.lastInserted &&
                rawSelStart == 0 &&
                rawSelEnd == 0
            ) {
                return Triple(rawText, rawText.length, rawText.length)
            }
        }

        var start = rawSelStart
        var end = rawSelEnd
        if (start < 0 || end < 0 || start > rawText.length || end > rawText.length) {
            start = rawText.length
            end = rawText.length
        }
        if (end < start) {
            val tmp = start
            start = end
            end = tmp
        }
        return Triple(rawText, start, end)
    }

    fun applyInsert(text: String, selStart: Int, selEnd: Int, inserted: String): TextEditResult {
        val s = selStart.coerceIn(0, text.length)
        val e = selEnd.coerceIn(s, text.length)
        val newText = text.substring(0, s) + inserted + text.substring(e)
        return TextEditResult(
            newText = newText,
            newCursor = s + inserted.length,
            deleteStart = s,
            deleteEnd = e,
            changed = true,
        )
    }

    fun applyDeleteBackward(
        text: String,
        selStart: Int,
        selEnd: Int,
        word: Boolean = false,
        toLineStart: Boolean = false,
    ): TextEditResult {
        val s = selStart.coerceIn(0, text.length)
        val e = selEnd.coerceIn(s, text.length)
        if (e > s) {
            return TextEditResult(
                newText = text.removeRange(s, e),
                newCursor = s,
                deleteStart = s,
                deleteEnd = e,
                changed = true,
            )
        }
        if (s == 0) {
            return TextEditResult(text, 0, 0, 0, changed = false)
        }

        val delStart = when {
            toLineStart -> {
                val prevNewline = text.lastIndexOf('\n', startIndex = s - 1)
                if (prevNewline >= 0) prevNewline + 1 else 0
            }
            word -> {
                var idx = s
                while (idx > 0 && text[idx - 1].isWhitespace() && text[idx - 1] != '\n') {
                    idx--
                }
                while (idx > 0 && !text[idx - 1].isWhitespace()) {
                    idx--
                }
                if (idx == s && s > 0) prevCodePointBoundary(text, s) else idx
            }
            else -> prevCodePointBoundary(text, s)
        }

        return TextEditResult(
            newText = text.removeRange(delStart, s),
            newCursor = delStart,
            deleteStart = delStart,
            deleteEnd = s,
            changed = true,
        )
    }

    fun applyDeleteForward(text: String, selStart: Int, selEnd: Int): TextEditResult {
        val s = selStart.coerceIn(0, text.length)
        val e = selEnd.coerceIn(s, text.length)
        if (e > s) {
            return TextEditResult(
                newText = text.removeRange(s, e),
                newCursor = s,
                deleteStart = s,
                deleteEnd = e,
                changed = true,
            )
        }
        if (e >= text.length) {
            return TextEditResult(text, e, e, e, changed = false)
        }
        val delEnd = nextCodePointBoundary(text, e)
        return TextEditResult(
            newText = text.removeRange(e, delEnd),
            newCursor = e,
            deleteStart = e,
            deleteEnd = delEnd,
            changed = true,
        )
    }

    fun computeCursorMove(text: String, selStart: Int, selEnd: Int, scancode: Int): Int {
        val s = selStart.coerceIn(0, text.length)
        val e = selEnd.coerceIn(s, text.length)
        return when (scancode) {
            SC_LEFT -> if (e > s) s else prevCodePointBoundary(text, s)
            SC_RIGHT -> if (e > s) e else nextCodePointBoundary(text, e)
            SC_HOME -> lineStartOffset(text, s)
            SC_END -> lineEndOffset(text, e)
            SC_UP -> {
                val curLineStart = lineStartOffset(text, s)
                if (curLineStart == 0) {
                    0
                } else {
                    val col = s - curLineStart
                    val prevLineEnd = curLineStart - 1
                    val prevLineStart = lineStartOffset(text, prevLineEnd)
                    (prevLineStart + col).coerceAtMost(prevLineEnd)
                }
            }
            SC_DOWN -> {
                val curLineStart = lineStartOffset(text, e)
                val curLineEnd = lineEndOffset(text, e)
                if (curLineEnd >= text.length) {
                    text.length
                } else {
                    val col = e - curLineStart
                    val nextLineStart = curLineEnd + 1
                    val nextLineEnd = lineEndOffset(text, nextLineStart)
                    (nextLineStart + col).coerceAtMost(nextLineEnd)
                }
            }
            else -> e
        }
    }

    fun scancodeToAscii(sc: Int, shifted: Boolean): Char? = when (sc) {
        0x1E -> if (shifted) 'A' else 'a'
        0x30 -> if (shifted) 'B' else 'b'
        0x2E -> if (shifted) 'C' else 'c'
        0x20 -> if (shifted) 'D' else 'd'
        0x12 -> if (shifted) 'E' else 'e'
        0x21 -> if (shifted) 'F' else 'f'
        0x22 -> if (shifted) 'G' else 'g'
        0x23 -> if (shifted) 'H' else 'h'
        0x17 -> if (shifted) 'I' else 'i'
        0x24 -> if (shifted) 'J' else 'j'
        0x25 -> if (shifted) 'K' else 'k'
        0x26 -> if (shifted) 'L' else 'l'
        0x32 -> if (shifted) 'M' else 'm'
        0x31 -> if (shifted) 'N' else 'n'
        0x18 -> if (shifted) 'O' else 'o'
        0x19 -> if (shifted) 'P' else 'p'
        0x10 -> if (shifted) 'Q' else 'q'
        0x13 -> if (shifted) 'R' else 'r'
        0x1F -> if (shifted) 'S' else 's'
        0x14 -> if (shifted) 'T' else 't'
        0x16 -> if (shifted) 'U' else 'u'
        0x2F -> if (shifted) 'V' else 'v'
        0x11 -> if (shifted) 'W' else 'w'
        0x2D -> if (shifted) 'X' else 'x'
        0x15 -> if (shifted) 'Y' else 'y'
        0x2C -> if (shifted) 'Z' else 'z'
        0x02 -> if (shifted) '!' else '1'
        0x03 -> if (shifted) '@' else '2'
        0x04 -> if (shifted) '#' else '3'
        0x05 -> if (shifted) '$' else '4'
        0x06 -> if (shifted) '%' else '5'
        0x07 -> if (shifted) '^' else '6'
        0x08 -> if (shifted) '&' else '7'
        0x09 -> if (shifted) '*' else '8'
        0x0A -> if (shifted) '(' else '9'
        0x0B -> if (shifted) ')' else '0'
        0x39 -> ' '
        0x0C -> if (shifted) '_' else '-'
        0x0D -> if (shifted) '+' else '='
        0x33 -> if (shifted) '<' else ','
        0x34 -> if (shifted) '>' else '.'
        0x35 -> if (shifted) '?' else '/'
        0x27 -> if (shifted) ':' else ';'
        0x28 -> if (shifted) '"' else '\''
        0x1A -> if (shifted) '{' else '['
        0x1B -> if (shifted) '}' else ']'
        0x2B -> if (shifted) '|' else '\\'
        0x29 -> if (shifted) '~' else '`'
        // Numpad arithmetic & digits
        0x37 -> '*'
        0x4A -> '-'
        0x4E -> '+'
        0xE035 -> '/'
        0x47 -> '7'
        0x48 -> '8'
        0x49 -> '9'
        0x4B -> '4'
        0x4C -> '5'
        0x4D -> '6'
        0x4F -> '1'
        0x50 -> '2'
        0x51 -> '3'
        0x52 -> '0'
        0x53 -> '.'
        else -> null
    }

    private fun prevCodePointBoundary(text: String, index: Int): Int {
        if (index <= 0) return 0
        var i = index - 1
        if (i > 0 && text[i].isLowSurrogate() && text[i - 1].isHighSurrogate()) {
            i--
        }
        return i
    }

    private fun nextCodePointBoundary(text: String, index: Int): Int {
        if (index >= text.length) return text.length
        var i = index + 1
        if (i < text.length && text[index].isHighSurrogate() && text[i].isLowSurrogate()) {
            i++
        }
        return i
    }

    private fun lineStartOffset(text: String, pos: Int): Int {
        if (pos <= 0) return 0
        val idx = text.lastIndexOf('\n', startIndex = (pos - 1).coerceAtLeast(0))
        return if (idx >= 0) idx + 1 else 0
    }

    private fun lineEndOffset(text: String, pos: Int): Int {
        if (pos >= text.length) return text.length
        val idx = text.indexOf('\n', startIndex = pos.coerceAtLeast(0))
        return if (idx >= 0) idx else text.length
    }
}
