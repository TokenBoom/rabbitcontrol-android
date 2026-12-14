package com.rabbitcontrol.android.core.input

import com.rabbitcontrol.android.session.Core

/** Desktop and window input have separate targets, including while switching tabs. */
object RemoteInputRouter {
    private const val KIND_MOVE = 1
    private const val KIND_BUTTON = 2
    private const val KIND_WHEEL = 3
    private const val KIND_KEY = 4

    fun key(scancode: Int, pressed: Boolean, modifiers: Int) = Core.sendKey(scancode, pressed, modifiers)

    fun button(button: Int, pressed: Boolean) = Core.sendMouseButton(button, pressed)

    fun wheel(delta: Int, horizontal: Boolean) = Core.sendMouseWheel(delta, horizontal)

    /** Normalized (0..65535) move inside a specific window; used by floating menus that are not the focused tab. */
    fun windowMove(windowId: Int, normX: Int, normY: Int) = Core.sendWindowInput(windowId, KIND_MOVE, normX, normY, 0)

    fun windowKey(windowId: Int, scancode: Int, pressed: Boolean, modifiers: Int) =
        Core.sendWindowInput(windowId, KIND_KEY, scancode, pressed.toInt(), modifiers)

    fun windowButton(windowId: Int, button: Int, pressed: Boolean) =
        Core.sendWindowInput(windowId, KIND_BUTTON, button, pressed.toInt(), 0)

    fun windowWheel(windowId: Int, delta: Int, horizontal: Boolean) =
        Core.sendWindowInput(windowId, KIND_WHEEL, delta, horizontal.toInt(), 0)

    private fun Boolean.toInt() = if (this) 1 else 0
}
