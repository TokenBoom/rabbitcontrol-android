package com.rabbitcontrol.android.ui.session

import com.rabbitcontrol.android.core.data.QuickActionKind
import com.rabbitcontrol.android.core.data.SidebarConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MouseModeTest {
    private val right = QuickActionKind.HoldRightClick
    private val drag = QuickActionKind.HoldDrag
    private val modes = MouseModeState()

    @Test
    fun tappingAnotherModeReplacesTheLockAndTappingAgainExits() {
        fun tap(mode: QuickActionKind) {
            assertTrue(modes.begin(mode))
            modes.finish(tap = true)
        }
        tap(right)
        assertEquals(right, modes.locked)
        tap(drag)
        assertEquals(drag, modes.locked)
        tap(drag)
        assertNull(modes.active)
    }

    @Test
    fun shortTwoHandedGestureIsNotMistakenForTapAndRestoresPreviousMode() {
        modes.toggle(right)
        assertTrue(modes.begin(drag))
        assertEquals(drag, modes.active)
        modes.desktopTouched()
        modes.finish(tap = true)
        assertEquals(right, modes.active)
    }

    @Test
    fun overlappingPressAndLateReleaseCannotReactivateModeAfterLeaving() {
        assertTrue(modes.begin(drag))
        assertFalse(modes.begin(right))
        modes.clear()
        modes.finish(tap = true)
        assertNull(modes.active)
        assertNull(modes.locked)
    }

    @Test
    fun reorderMovesOneSlotWithoutReassigningOtherSidebarOrPreferences() {
        val before = SidebarConfig(autoHideSidebars = false)
        val after = before.moveSlot(left = true, from = 0, to = 2)
        assertEquals(listOf(drag, QuickActionKind.ZoomIn, right), after.leftSlots)
        assertEquals(before.rightSlots, after.rightSlots)
        assertFalse(after.autoHideSidebars)
        assertEquals(before, after.moveSlot(left = true, from = 2, to = 0))
    }
}
