package com.rabbitcontrol.android.core.input

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.Selection
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager

/**
 * Transparent 1x1 IME proxy view for remote desktop sessions.
 * - Pure ASCII / hardware KeyEvents -> ordered PS/2 Set 1 scancode key taps.
 * - Non-ASCII / CJK / Emoji / long IME commits -> buffered briefly (35ms), sent silently via core
 *   clipboard channel (without touching Android system clipboard), followed by remote Cmd+V / Ctrl+V.
 */
class ImeInputBridge(
    context: Context,
    private val dispatchRemoteKeyEvent: (KeyEvent) -> Boolean,
    private val onTapScancode: (scancode: Int) -> Unit,
    private val onSendAsciiText: (String) -> Unit,
    private val onPushSilentIme: (String) -> Unit,
    private val onSendPasteShortcut: () -> Unit,
    private val onWindowCommit: ((String) -> Unit)? = null,
) : View(context) {

    private val handlerMain = Handler(Looper.getMainLooper())
    private val imeBuffer = StringBuilder()
    private val flushImeRunnable = Runnable { flushSilentImeBuffer() }

    // Sentinel buffer ensures OEM IMEs (Gboard, Xiaomi, Sogou) always see text before cursor
    // and therefore reliably dispatch deleteSurroundingText / KEYCODE_DEL for Backspace.
    private val sentinelEditable: Editable = Editable.Factory.getInstance().newEditable(" ")

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        ensureSentinel()
    }

    fun showSoftKeyboard() {
        requestFocus()
        ensureSentinel()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }

    fun hideSoftKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(windowToken, 0)
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        ensureSentinel()
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE
        return object : BaseInputConnection(this, true) {
            override fun getEditable(): Editable = sentinelEditable

            private fun composing() = getComposingSpanStart(sentinelEditable) >= 0

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (onWindowCommit != null) removeComposingSpans(sentinelEditable)
                if (!text.isNullOrEmpty()) {
                    handleCommittedText(text.toString())
                }
                ensureSentinel()
                return true
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                val res = super.setComposingText(text, newCursorPosition)
                if (sentinelEditable.isEmpty()) ensureSentinel()
                return res
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (onWindowCommit != null && composing()) return super.deleteSurroundingText(beforeLength, afterLength)
                if (beforeLength > 0) {
                    repeat(beforeLength.coerceAtMost(8)) {
                        onTapScancode(ScancodeMapper.SC_BACKSPACE)
                    }
                }
                ensureSentinel()
                return true
            }

            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
                if (onWindowCommit != null && composing()) return super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
                if (beforeLength > 0) {
                    repeat(beforeLength.coerceAtMost(8)) {
                        onTapScancode(ScancodeMapper.SC_BACKSPACE)
                    }
                }
                ensureSentinel()
                return true
            }

            override fun performEditorAction(actionCode: Int): Boolean {
                onTapScancode(ScancodeMapper.SC_ENTER)
                ensureSentinel()
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (onWindowCommit != null && composing() && event.keyCode == KeyEvent.KEYCODE_DEL) return true
                return dispatchRemoteKeyEvent(event) || super.sendKeyEvent(event)
            }
        }
    }

    private fun handleCommittedText(text: String) {
        onWindowCommit?.let { it(text); return }
        val isPureAscii = text.all { it == '\n' || it == '\r' || it == '\t' || it.code in 0x20..0x7E }
        if (isPureAscii && text.length <= 64) {
            onSendAsciiText(text)
            return
        }

        // Non-ASCII (CJK / Emoji / long paste): coalesce over 35ms and paste silently.
        imeBuffer.append(text)
        handlerMain.removeCallbacks(flushImeRunnable)
        handlerMain.postDelayed(flushImeRunnable, 35L)
    }

    private fun flushSilentImeBuffer() {
        if (imeBuffer.isEmpty()) return
        val phrase = imeBuffer.toString()
        imeBuffer.clear()
        onPushSilentIme(phrase)

        // Allow one short tick for the reliable clipboard frame to land before Cmd+V / Ctrl+V.
        handlerMain.postDelayed({
            onSendPasteShortcut()
        }, 45L)
    }

    private fun ensureSentinel() {
        if (sentinelEditable.length != 1 || sentinelEditable[0] != ' ') {
            sentinelEditable.replace(0, sentinelEditable.length, " ")
        }
        Selection.setSelection(sentinelEditable, 1)
    }
}
