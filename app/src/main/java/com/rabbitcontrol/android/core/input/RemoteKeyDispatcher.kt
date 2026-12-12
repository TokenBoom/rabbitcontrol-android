package com.rabbitcontrol.android.core.input

import android.view.KeyEvent

internal class RemoteKeyDispatcher(
    private val stickyModifiersProvider: () -> Int,
    private val onConsumeStickyModifiers: () -> Unit,
    private val onSendKey: (scancode: Int, pressed: Boolean, modifiers: Int) -> Unit,
) {
    private val pendingCapsPress = mutableSetOf<Int>()
    private val lastCapsState = mutableMapOf<Int, Boolean>()

    fun resetCapsLock() {
        pendingCapsPress.clear()
        lastCapsState.clear()
    }

    fun dispatch(event: KeyEvent): Boolean = dispatch(
        event.keyCode, event.action, event.repeatCount, event.metaState, event.deviceId, event.isCanceled,
    )

    fun dispatch(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        metaState: Int,
        deviceId: Int,
        canceled: Boolean,
    ): Boolean {
        val (sc, needsShift) = ScancodeMapper.keyCodeToScancodeAndShift(keyCode) ?: return false
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) {
            return false
        }
        val pressed = action == KeyEvent.ACTION_DOWN
        val sticky = stickyModifiersProvider()
        val metaMods = ScancodeMapper.metaStateToModifierBits(metaState)
        val combinedMods = metaMods or sticky
        if (sc == ScancodeMapper.SC_CAPS_LOCK) {
            if (canceled) {
                pendingCapsPress.remove(deviceId)
            } else if (repeatCount == 0) {
                if (pressed) {
                    pendingCapsPress.add(deviceId)
                } else if (pendingCapsPress.remove(deviceId)) {
                    // Read the settled state on key-up. Some keyboards still report the old state on down.
                    val capsOn = metaState and KeyEvent.META_CAPS_LOCK_ON != 0
                    if (lastCapsState.put(deviceId, capsOn) != capsOn) {
                        onSendKey(sc, true, combinedMods)
                        onSendKey(sc, false, combinedMods)
                        onConsumeStickyModifiers()
                    }
                }
            }
            return true
        }

        val shiftAlreadyHeld = (combinedMods and (ScancodeMapper.MOD_LEFT_SHIFT or ScancodeMapper.MOD_RIGHT_SHIFT)) != 0
        val effectiveMods = if (needsShift) combinedMods or ScancodeMapper.MOD_LEFT_SHIFT else combinedMods

        if (pressed) {
            if (needsShift && !shiftAlreadyHeld) {
                onSendKey(ScancodeMapper.SC_LEFT_SHIFT, true, effectiveMods)
            }
            onSendKey(sc, true, effectiveMods)
        } else {
            onSendKey(sc, false, effectiveMods)
            if (needsShift && !shiftAlreadyHeld) {
                onSendKey(ScancodeMapper.SC_LEFT_SHIFT, false, combinedMods)
            }
            if (!ScancodeMapper.isModifierScancode(sc)) {
                onConsumeStickyModifiers()
            }
        }
        return true
    }
}
