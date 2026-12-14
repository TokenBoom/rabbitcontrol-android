package com.rabbitcontrol.android.ui.session.window

import android.view.KeyEvent
import com.rabbitcontrol.android.core.input.RemoteKeyDispatcher
import com.rabbitcontrol.android.core.input.ScancodeMapper as Scan
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue

/** A session-only draft. The host does not acknowledge the contents of the focused field. */
internal class WindowEditor {
    var value by mutableStateOf(TextFieldValue())
    var live by mutableStateOf(false)
    private var previous by mutableStateOf<TextFieldValue?>(null)
    val canRestore get() = value.text.isEmpty() && previous != null

    fun write(insert: (String) -> Boolean): Boolean {
        val draft = value
        if (draft.text.isEmpty() || draft.composition != null || !insert(draft.text)) return false
        previous = draft
        value = TextFieldValue()
        return true
    }

    // Enter acts on the host. Never run its previous line while a new local draft is pending.
    fun enter(send: () -> Unit): Boolean {
        if (!live && (value.text.isNotEmpty() || value.composition != null)) return false
        send()
        return true
    }

    fun restore() {
        if (canRestore) value = previous ?: return
    }
}

/** Enqueue synchronously into the native per-window input queue. Never resolve a later focus. */
internal class WindowInput(
    private val id: Int,
    private val allowed: () -> Boolean,
    private val text: (Int, String) -> Boolean,
    private val key: (Int, Int, Boolean, Int) -> Unit,
    private val onHideKeyboard: () -> Unit = {},
) {
    var hideOnEnter by mutableStateOf(false)
    private val held = mutableSetOf<Int>()
    private val dispatcher = RemoteKeyDispatcher({ 0 }, {}, ::hardware)
    private var closed = false
    private fun ready() = !closed && id != 0 && allowed()

    fun insert(value: String, unicode: Boolean): Boolean {
        if (!ready() || value.isEmpty()) return false
        if (unicode) return text(id, value)
        // A newline in a draft must never become a physical Enter on older hosts.
        val keys = value.map { if (it !in ' '..'~') return false else Scan.asciiToScancode(it) ?: return false }
        for ((code, shift) in keys) {
            if (!ready()) return false
            tap(code, if (shift) Scan.SC_LEFT_SHIFT else 0)
        }
        return true
    }

    fun tap(code: Int, modifier: Int = 0) {
        if (!ready()) return
        val mods = Scan.modifierBitForScancode(modifier)
        val press = mods != 0 && modifier !in held
        if (press) key(id, modifier, true, mods)
        key(id, code, true, mods)
        key(id, code, false, mods)
        if (press) key(id, modifier, false, 0)
        afterKeyUp(code, mods)
    }

    fun dispatch(event: KeyEvent) = ready() && dispatcher.dispatch(event)

    fun hardware(code: Int, down: Boolean, modifiers: Int) {
        if (!ready()) return
        if (down) held.add(code) else if (!held.remove(code)) return
        key(id, code, down, modifiers)
        if (!down) afterKeyUp(code, modifiers)
    }

    private fun afterKeyUp(code: Int, modifiers: Int) {
        if (hideOnEnter && modifiers == 0 && (code == Scan.SC_ENTER || code == Scan.SC_NUMPAD_ENTER)) {
            onHideKeyboard()
        }
    }

    fun release() {
        held.reversed().forEach { key(id, it, false, 0) }
        held.clear()
        dispatcher.resetCapsLock()
    }

    fun close() {
        closed = true
        release()
    }
}
