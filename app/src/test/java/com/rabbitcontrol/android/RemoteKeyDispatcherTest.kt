package com.rabbitcontrol.android.core.input

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteKeyDispatcherTest {
    private val sent = mutableListOf<Pair<Int, Boolean>>()
    private val keys = RemoteKeyDispatcher({ 0 }, {}, { sc, pressed, _ -> sent.add(sc to pressed) })
    private val pulse = listOf(0x3A to true, 0x3A to false)

    private fun caps(action: Int, on: Boolean, repeat: Int = 0) {
        val meta = if (on) KeyEvent.META_CAPS_LOCK_ON else 0
        keys.dispatch(KeyEvent.KEYCODE_CAPS_LOCK, action, repeat, meta, 1, false)
    }

    @Test
    fun longPressAndDuplicateStateProduceOnePulsePerChange() {
        caps(KeyEvent.ACTION_DOWN, false)
        caps(KeyEvent.ACTION_DOWN, false, repeat = 1)
        caps(KeyEvent.ACTION_UP, true)
        assertEquals(pulse, sent)
        caps(KeyEvent.ACTION_DOWN, true)
        caps(KeyEvent.ACTION_UP, true)
        assertEquals(pulse, sent)
        caps(KeyEvent.ACTION_DOWN, true)
        caps(KeyEvent.ACTION_UP, false)
        assertEquals(pulse + pulse, sent)
    }

    @Test
    fun losingFocusDuringPressDiscardsItWithoutSendingARelease() {
        caps(KeyEvent.ACTION_DOWN, true)
        keys.resetCapsLock()
        caps(KeyEvent.ACTION_UP, true)
        assertEquals(emptyList<Pair<Int, Boolean>>(), sent)
        caps(KeyEvent.ACTION_DOWN, false)
        caps(KeyEvent.ACTION_UP, false)
        assertEquals(pulse, sent)
    }

    @Test
    fun canceledCapsPressSendsNothing() {
        caps(KeyEvent.ACTION_DOWN, false)
        keys.dispatch(KeyEvent.KEYCODE_CAPS_LOCK, KeyEvent.ACTION_UP, 0, 0, 1, true)
        assertEquals(emptyList<Pair<Int, Boolean>>(), sent)
    }
}
