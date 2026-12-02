package com.rabbitcontrol.android.core.host

import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.GuiTapTracker
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.MOD_ALT
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.MOD_CTRL
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.MOD_GUI
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.MOD_SHIFT
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.PendingEditShadow
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_A
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_BACKSPACE
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_DOWN
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_END
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_HOME
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_LEFT
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_LWIN
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_RIGHT
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_UP
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.applyDeleteBackward
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.applyDeleteForward
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.applyInsert
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.computeCursorMove
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.computeSelectionRestoreTarget
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.isPrimaryShortcutActive
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.resolveEffectiveTextAndSelection
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.sanitizeEditableText
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.scancodeToAscii
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityTextEditorTest {

    @Test
    fun insertAtEndMiddleAndOverSelection() {
        val endRes = applyInsert("hello", 5, 5, "!")
        assertEquals("hello!", endRes.newText)
        assertEquals(6, endRes.newCursor)

        val midRes = applyInsert("helo", 2, 2, "l")
        assertEquals("hello", midRes.newText)
        assertEquals(3, midRes.newCursor)

        val selRes = applyInsert("hello world", 6, 11, "android")
        assertEquals("hello android", selRes.newText)
        assertEquals(13, selRes.newCursor)
        assertEquals(6, selRes.deleteStart)
        assertEquals(11, selRes.deleteEnd)
    }

    @Test
    fun backspaceEndMiddleSelectionLastCharEmojiWordAndLine() {
        val endDel = applyDeleteBackward("hello", 5, 5)
        assertEquals("hell", endDel.newText)
        assertEquals(4, endDel.newCursor)
        assertEquals(4 to 5, endDel.deleteStart to endDel.deleteEnd)

        val midDel = applyDeleteBackward("hello", 3, 3)
        assertEquals("helo", midDel.newText)
        assertEquals(2, midDel.newCursor)

        val selDel = applyDeleteBackward("hello", 1, 4)
        assertEquals("ho", selDel.newText)
        assertEquals(1, selDel.newCursor)

        val lastDel = applyDeleteBackward("a", 1, 1)
        assertTrue(lastDel.changed)
        assertEquals("", lastDel.newText)
        assertEquals(0, lastDel.newCursor)

        val atZero = applyDeleteBackward("abc", 0, 0)
        assertFalse(atZero.changed)

        // UTF-16 surrogate pair emoji should delete cleanly in one Backspace press
        val emojiText = "hi😀!"
        val emojiDel = applyDeleteBackward(emojiText, emojiText.length, emojiText.length)
        assertEquals("hi😀", emojiDel.newText)
        val emojiDel2 = applyDeleteBackward(emojiDel.newText, emojiDel.newCursor, emojiDel.newCursor)
        assertEquals("hi", emojiDel2.newText)
        assertEquals(2, emojiDel2.newCursor)

        // Option/Alt+Backspace deletes previous word
        val wordDel = applyDeleteBackward("hello world ", 12, 12, word = true)
        assertEquals("hello ", wordDel.newText)
        assertEquals(6, wordDel.newCursor)

        // Cmd/Ctrl+Backspace deletes to start of current line
        val lineDel = applyDeleteBackward("first\nsecond", 12, 12, toLineStart = true)
        assertEquals("first\n", lineDel.newText)
        assertEquals(6, lineDel.newCursor)
    }

    @Test
    fun forwardDeleteMiddleEndSelectionAndEmoji() {
        val mid = applyDeleteForward("hello", 2, 2)
        assertEquals("helo", mid.newText)
        assertEquals(2, mid.newCursor)
        assertEquals(2 to 3, mid.deleteStart to mid.deleteEnd)

        val atEnd = applyDeleteForward("hello", 5, 5)
        assertFalse(atEnd.changed)

        val sel = applyDeleteForward("hello", 1, 3)
        assertEquals("hlo", sel.newText)
        assertEquals(1, sel.newCursor)

        val emoji = applyDeleteForward("a😀b", 1, 1)
        assertEquals("ab", emoji.newText)
        assertEquals(1, emoji.newCursor)
    }

    @Test
    fun resolveShadowHandlesMiuiCursorResetAndRapidRepeatBackspace() {
        val shadow = PendingEditShadow(
            windowId = 42,
            preText = "hello",
            postText = "hell",
            postCursor = 4,
            timestampMs = 1_000L,
        )

        // Case 1: MIUI EditText reset selection to (0, 0) after ACTION_SET_TEXT("hell"),
        // even after a 5-second pause between keystrokes
        val afterReset = resolveEffectiveTextAndSelection(
            windowId = 42,
            rawText = "hell",
            rawSelStart = 0,
            rawSelEnd = 0,
            shadow = shadow,
            nowMs = 6_000L,
        )
        assertEquals(Triple("hell", 4, 4), afterReset)

        // Case 2: Rapid Backspace repeat within 250ms while IPC still returns stale "hello"
        val coalesced = resolveEffectiveTextAndSelection(
            windowId = 42,
            rawText = "hello",
            rawSelStart = 5,
            rawSelEnd = 5,
            shadow = shadow,
            nowMs = 1_080L,
        )
        assertEquals(Triple("hell", 4, 4), coalesced)

        // Stale preText coalescing stops after 250ms so slow changes aren't shadowed erroneously
        val notCoalescedAfter250 = resolveEffectiveTextAndSelection(
            windowId = 42,
            rawText = "hello",
            rawSelStart = 5,
            rawSelEnd = 5,
            shadow = shadow,
            nowMs = 1_350L,
        )
        assertEquals(Triple("hello", 5, 5), notCoalescedAfter250)

        // Next backspace in the chain works from "hell"@4 -> "hel"@3
        val nextBackspace = applyDeleteBackward(coalesced.first, coalesced.second, coalesced.third)
        assertEquals("hel", nextBackspace.newText)
        assertEquals(3, nextBackspace.newCursor)

        // Case 3: Widget stripped a placeholder when committing inserted char and reset cursor to 0
        val placeholderShadow = PendingEditShadow(
            windowId = 42,
            preText = "?",
            postText = "?a",
            postCursor = 2,
            timestampMs = 1_000L,
            lastInserted = "a",
        )
        val stripped = resolveEffectiveTextAndSelection(
            windowId = 42,
            rawText = "a",
            rawSelStart = 0,
            rawSelEnd = 0,
            shadow = placeholderShadow,
            nowMs = 1_500L,
        )
        assertEquals(Triple("a", 1, 1), stripped)

        // Case 4: Different window ignores shadow
        val otherWin = resolveEffectiveTextAndSelection(
            windowId = 99,
            rawText = "hell",
            rawSelStart = 0,
            rawSelEnd = 0,
            shadow = shadow,
            nowMs = 1_100L,
        )
        assertEquals(Triple("hell", 0, 0), otherWin)

        // Case 5: Guard expired after >30s falls back to raw values (or end-of-text when -1)
        val expired = resolveEffectiveTextAndSelection(
            windowId = 42,
            rawText = "hell",
            rawSelStart = -1,
            rawSelEnd = -1,
            shadow = shadow,
            nowMs = 40_000L,
        )
        assertEquals(Triple("hell", 4, 4), expired)
    }

    @Test
    fun webViewTrailingNewlineTrimPreservesEndCursorInsteadOfJumpingToZero() {
        val shadow = PendingEditShadow(
            windowId = 3802,
            preText = "hello\n",
            postText = "hellox\n",
            postCursor = 6,
            timestampMs = 1_000L,
            lastInserted = "x",
        )

        val resolved = resolveEffectiveTextAndSelection(
            windowId = 3802,
            rawText = "hellox",
            rawSelStart = 0,
            rawSelEnd = 0,
            shadow = shadow,
            nowMs = 1_200L,
        )
        assertEquals(Triple("hellox", 6, 6), resolved)

        val next = applyInsert(resolved.first, resolved.second, resolved.third, "y")
        assertEquals("helloxy", next.newText)
        assertEquals(7, next.newCursor)
    }

    @Test
    fun computeSelectionRestoreTargetHandlesResetMidTextAndMismatches() {
        // Stale pre-text must return null so async Compose widgets don't revert newText
        assertNull(
            computeSelectionRestoreTarget(
                currentText = "12",
                expectedText = "123",
                curSelStart = 2,
                curSelEnd = 2,
                targetCursor = 3,
            ),
        )

        // WebView/MIUI reset to 0..0 (including WebView trailing-newline trim) -> restore target cursor
        assertEquals(
            6,
            computeSelectionRestoreTarget(
                currentText = "hellox",
                expectedText = "hellox\n",
                curSelStart = 0,
                curSelEnd = 0,
                targetCursor = 6,
            ),
        )

        // Mid-text edit where widget placed cursor at end -> restore mid-text cursor
        assertEquals(
            2,
            computeSelectionRestoreTarget(
                currentText = "abxcd",
                expectedText = "abxcd",
                curSelStart = 5,
                curSelEnd = 5,
                targetCursor = 2,
            ),
        )

        // Already at target position -> no extra setSelection IPC
        assertNull(
            computeSelectionRestoreTarget(
                currentText = "hello",
                expectedText = "hello",
                curSelStart = 5,
                curSelEnd = 5,
                targetCursor = 5,
            ),
        )
    }

    @Test
    fun sanitizeEditableTextFiltersHintsAndZeroWidthPlaceholders() {
        assertEquals("", sanitizeEditableText("Search", isShowingHintText = true, hintText = "Search", lastCommittedText = null))
        assertEquals("", sanitizeEditableText("Search", isShowingHintText = false, hintText = "Search", lastCommittedText = null))
        assertEquals("Search", sanitizeEditableText("Search", isShowingHintText = false, hintText = "Search", lastCommittedText = "Search"))
        assertEquals("", sanitizeEditableText("\u200B\uFEFF", isShowingHintText = false, hintText = null, lastCommittedText = null))
        assertEquals("abc", sanitizeEditableText("abc", isShowingHintText = false, hintText = "Search", lastCommittedText = null))
    }

    @Test
    fun cursorMovementAcrossSingleAndMultiLineText() {
        assertEquals(1, computeCursorMove("abc", 2, 2, SC_LEFT))
        assertEquals(3, computeCursorMove("abc", 2, 2, SC_RIGHT))
        assertEquals(1, computeCursorMove("abcd", 1, 3, SC_LEFT))
        assertEquals(3, computeCursorMove("abcd", 1, 3, SC_RIGHT))

        val multi = "abc\ndefgh\nij"
        assertEquals(4, computeCursorMove(multi, 6, 6, SC_HOME))
        assertEquals(9, computeCursorMove(multi, 6, 6, SC_END))
        assertEquals(2, computeCursorMove(multi, 6, 6, SC_UP))
        assertEquals(12, computeCursorMove(multi, 6, 6, SC_DOWN))
    }

    @Test
    fun guiTapTrackerOnlyFiresOnStandaloneTapNotShortcutChord() {
        val tracker = GuiTapTracker()
        assertFalse(tracker.isGuiDown)
        // Standalone tap -> fires on release
        assertFalse(tracker.onKey(SC_LWIN, pressed = true))
        assertTrue(tracker.isGuiDown)
        assertTrue(tracker.onKey(SC_LWIN, pressed = false))
        assertFalse(tracker.isGuiDown)

        // Cmd+Backspace with active MOD_GUI -> must NEVER trigger Home on Cmd release
        assertFalse(tracker.onKey(SC_LWIN, pressed = true, modifiers = MOD_GUI))
        assertTrue(tracker.isGuiDown)
        assertFalse(tracker.onKey(SC_BACKSPACE, pressed = true, modifiers = MOD_GUI))
        assertTrue(tracker.isGuiDown)
        assertFalse(tracker.onKey(SC_BACKSPACE, pressed = false, modifiers = MOD_GUI))
        assertFalse(tracker.onKey(SC_LWIN, pressed = false, modifiers = 0))
        assertFalse(tracker.isGuiDown)

        // Cmd+A -> must NEVER trigger Home on Cmd release
        assertFalse(tracker.onKey(SC_LWIN, pressed = true, modifiers = MOD_GUI))
        assertFalse(tracker.onKey(SC_A, pressed = true, modifiers = MOD_GUI))
        assertFalse(tracker.onKey(SC_LWIN, pressed = false, modifiers = 0))
        assertFalse(tracker.isGuiDown)

        // Reset clears stuck GUI state
        assertFalse(tracker.onKey(SC_LWIN, pressed = true, modifiers = MOD_GUI))
        assertTrue(tracker.isGuiDown)
        tracker.reset()
        assertFalse(tracker.isGuiDown)
        assertFalse(tracker.onKey(SC_LWIN, pressed = false, modifiers = 0))

        // Missed Cmd release self-heals when a subsequent keypress arrives without MOD_GUI
        assertFalse(tracker.onKey(SC_LWIN, pressed = true, modifiers = MOD_GUI))
        assertTrue(tracker.isGuiDown)
        assertFalse(tracker.onKey(0x02, pressed = true, modifiers = 0))
        assertFalse(tracker.isGuiDown)
    }

    @Test
    fun primaryShortcutIgnoresStaleGuiOrShiftAltModifiers() {
        // Ctrl is always valid unless combined with Shift or Alt
        assertTrue(isPrimaryShortcutActive(modifiers = MOD_CTRL, guiDown = false))
        assertTrue(isPrimaryShortcutActive(modifiers = MOD_CTRL, guiDown = true))
        assertFalse(isPrimaryShortcutActive(modifiers = MOD_CTRL or MOD_SHIFT, guiDown = false))
        assertFalse(isPrimaryShortcutActive(modifiers = MOD_CTRL or MOD_ALT, guiDown = false))

        // GUI requires active tracking (guiDown == true) and no Shift/Alt
        assertTrue(isPrimaryShortcutActive(modifiers = MOD_GUI, guiDown = true))
        assertFalse(isPrimaryShortcutActive(modifiers = MOD_GUI or MOD_SHIFT, guiDown = true))
        assertFalse(isPrimaryShortcutActive(modifiers = MOD_GUI or MOD_ALT, guiDown = true))

        // Stale macOS MOD_GUI (0x08) or MOD_GUI|MOD_SHIFT (0x0a) when guiDown == false must NOT hijack typing
        assertFalse(isPrimaryShortcutActive(modifiers = 0x08, guiDown = false))
        assertFalse(isPrimaryShortcutActive(modifiers = 0x0A, guiDown = false))
        assertFalse(isPrimaryShortcutActive(modifiers = 0, guiDown = false))
    }

    @Test
    fun scancodeMappingCoversSymbolsAndNumpad() {
        assertEquals('a', scancodeToAscii(0x1E, shifted = false))
        assertEquals('A', scancodeToAscii(0x1E, shifted = true))
        assertEquals('[', scancodeToAscii(0x1A, shifted = false))
        assertEquals('{', scancodeToAscii(0x1A, shifted = true))
        assertEquals('|', scancodeToAscii(0x2B, shifted = true))
        assertEquals('~', scancodeToAscii(0x29, shifted = true))
        assertEquals('7', scancodeToAscii(0x47, shifted = false))
        assertEquals('+', scancodeToAscii(0x4E, shifted = false))
        assertEquals('/', scancodeToAscii(0xE035, shifted = false))
        assertNull(scancodeToAscii(SC_BACKSPACE, shifted = false))
    }
}
