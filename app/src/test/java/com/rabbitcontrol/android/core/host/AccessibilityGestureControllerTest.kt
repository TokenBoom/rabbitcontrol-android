package com.rabbitcontrol.android.core.host

import com.rabbitcontrol.android.core.host.AccessibilityGestureController.DisplayMetricsSnapshot
import com.rabbitcontrol.android.core.host.AccessibilityGestureController.GestureAction
import com.rabbitcontrol.android.core.host.AccessibilityGestureController.GestureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class AccessibilityGestureControllerTest {

    private fun newController(
        w: Int = 1080,
        h: Int = 2400,
        density: Float = 2.625f,
    ): AccessibilityGestureController = AccessibilityGestureController().apply {
        updateDisplayMetrics(DisplayMetricsSnapshot(w, h, density), centerCursor = true)
    }

    @Test
    fun highFrequencyWheelEventsChainViaContinueStrokeWithoutCancelling() {
        val ctrl = newController()

        // First wheel event starts a continuous stroke (willContinue = true).
        val startActions = ctrl.onMouseWheel(delta = -1, horizontal = false)
        assertEquals(1, startActions.size)
        val first = startActions[0] as GestureAction.StartStroke
        assertEquals(GestureKind.WHEEL, first.kind)
        assertTrue(first.willContinue)
        assertTrue(first.points.last().y < first.points.first().y)

        // Rapid wheel events arrive while the first stroke is in flight: MUST NOT dispatch overlapping strokes!
        assertTrue(ctrl.onMouseWheel(delta = -1, horizontal = false).isEmpty())
        assertTrue(ctrl.onMouseWheel(delta = -2, horizontal = false).isEmpty())

        // Once the first stroke completes, accumulated delta is dispatched via ContinueStroke (willContinue = true).
        val contActions = ctrl.onGestureCompleted(first.token)
        assertEquals(1, contActions.size)
        val cont = contActions[0] as GestureAction.ContinueStroke
        assertEquals(GestureKind.WHEEL, cont.kind)
        assertTrue(cont.willContinue)
        assertEquals(first.points.last().x, cont.points.first().x, 0.001f)
        assertEquals(first.points.last().y, cont.points.first().y, 0.001f)
        assertTrue(cont.points.last().y < cont.points.first().y)

        // Drain any remaining segments until idle release is scheduled.
        var curToken = cont.token
        var scheduledIdle: GestureAction.ScheduleWheelIdleRelease? = null
        var steps = 0
        while (scheduledIdle == null && steps < 10) {
            val next = ctrl.onGestureCompleted(curToken)
            steps++
            val idle = next.filterIsInstance<GestureAction.ScheduleWheelIdleRelease>().firstOrNull()
            if (idle != null) {
                scheduledIdle = idle
            } else {
                val nextStroke = next.filterIsInstance<GestureAction.ContinueStroke>().single()
                assertTrue(nextStroke.willContinue)
                curToken = nextStroke.token
            }
        }
        assertTrue("Expected wheel idle timer to be scheduled", scheduledIdle != null)
        assertEquals(AccessibilityGestureController.WHEEL_IDLE_RELEASE_MS, scheduledIdle!!.delayMs)

        // Idle timeout lifts the virtual finger cleanly (willContinue = false).
        val liftActions = ctrl.onWheelIdleTimeout(scheduledIdle.token)
        val lift = liftActions.filterIsInstance<GestureAction.ContinueStroke>().single()
        assertEquals(GestureKind.WHEEL, lift.kind)
        assertFalse(lift.willContinue)
        assertTrue(ctrl.onGestureCompleted(lift.token).isEmpty())
    }

    @Test
    fun wheelAtScreenEdgePullsAnchorIntoSafeInteriorAndPreservesDirection() {
        val ctrl = newController(w = 1080, h = 2400, density = 2.625f)

        // Place cursor at extreme top-left corner (edge gesture zone).
        ctrl.onMouseMovePx(5f, 10f, nowMs = 100L)

        // Scroll down (delta < 0 -> finger swipes UP). Must pull anchor down from top edge and stay inside X margins.
        val actions = ctrl.onMouseWheel(delta = -1, horizontal = false)
        val stroke = actions.single() as GestureAction.StartStroke
        val start = stroke.points.first()
        val end = stroke.points.last()
        assertTrue("Anchor X must avoid left edge back gesture zone: ${start.x}", start.x >= 100f)
        assertTrue("Anchor Y must provide runway above it: ${start.y}", start.y >= 400f)
        assertTrue("End Y must stay below top status bar margin: ${end.y}", end.y >= 200f)
        assertTrue("Swipe must move upward for delta < 0", end.y < start.y)
        assertTrue("Swipe travel must comfortably exceed touchSlop", start.y - end.y >= 100f)
    }

    @Test
    fun longContinuousWheelReanchorsAtSafeBoundaryWithoutStormOrPhantomTap() {
        val ctrl = newController(w = 1080, h = 2400, density = 2.625f)
        ctrl.onMouseMovePx(540f, 500f, nowMs = 10L)

        // Large scroll burst upward toward safeTop; must hit boundary, lift, re-anchor, and terminate cleanly.
        var actions = ctrl.onMouseWheel(delta = -10, horizontal = false)
        var startCount = 0
        var liftCount = 0
        var iterations = 0
        var lastToken = 0L

        while (actions.isNotEmpty() && iterations < 40) {
            iterations++
            val start = actions.filterIsInstance<GestureAction.StartStroke>().firstOrNull()
            val cont = actions.filterIsInstance<GestureAction.ContinueStroke>().firstOrNull()
            val idle = actions.filterIsInstance<GestureAction.ScheduleWheelIdleRelease>().firstOrNull()
            when {
                start != null -> {
                    startCount++
                    val dist = hypot(
                        start.points.last().x - start.points.first().x,
                        start.points.last().y - start.points.first().y,
                    )
                    // Anti-phantom-tap invariant: every fresh/re-anchored stroke MUST exceed 3x touchSlop.
                    assertTrue("Fresh/re-anchored wheel stroke too short ($dist px)", dist >= 60f)
                    lastToken = start.token
                    actions = ctrl.onGestureCompleted(lastToken)
                }
                cont != null -> {
                    if (!cont.willContinue) liftCount++
                    lastToken = cont.token
                    actions = ctrl.onGestureCompleted(lastToken)
                }
                idle != null -> {
                    actions = ctrl.onWheelIdleTimeout(idle.token)
                }
                else -> actions = emptyList()
            }
        }

        assertTrue("Expected at least one re-anchor (startCount=$startCount)", startCount >= 2)
        assertTrue("Expected clean lifts on re-anchor and idle (liftCount=$liftCount)", liftCount >= 2)
        assertTrue("Must terminate well within bound (iterations=$iterations)", iterations < 30)
    }

    @Test
    fun wheelAxisSwitchLiftsOldAxisBeforeStartingNewAxis() {
        val ctrl = newController()
        val verticalStart = ctrl.onMouseWheel(delta = -2, horizontal = false).single() as GestureAction.StartStroke
        assertEquals(verticalStart.points.first().x, verticalStart.points.last().x, 0.001f)

        // Horizontal wheel arrives while vertical is in flight -> deferred until vertical lifts.
        assertTrue(ctrl.onMouseWheel(delta = 2, horizontal = true).isEmpty())

        // Vertical segment completes -> must dispatch lift (willContinue = false), NOT horizontal StartStroke directly.
        val liftActions = ctrl.onGestureCompleted(verticalStart.token)
        val lift = liftActions.filterIsInstance<GestureAction.ContinueStroke>().single()
        assertFalse(lift.willContinue)

        // Lift completes -> starts horizontal stroke (delta > 0 swipes RIGHT: endX > startX).
        val horizActions = ctrl.onGestureCompleted(lift.token)
        val horizStart = horizActions.single() as GestureAction.StartStroke
        assertEquals(horizStart.points.first().y, horizStart.points.last().y, 0.001f)
        assertTrue("Horizontal delta > 0 must swipe right", horizStart.points.last().x > horizStart.points.first().x)
    }

    @Test
    fun wheelReverseDirectionContinuesSameFingerWithoutLiftWhenRunwayAvailable() {
        val ctrl = newController()
        val downSwipe = ctrl.onMouseWheel(delta = -1, horizontal = false).single() as GestureAction.StartStroke
        val idle = ctrl.onGestureCompleted(downSwipe.token).single() as GestureAction.ScheduleWheelIdleRelease

        // Reverse direction before idle timer fires -> cancels idle timer and continues same stroke downward!
        val revActions = ctrl.onMouseWheel(delta = 1, horizontal = false)
        assertTrue(revActions.any { it is GestureAction.CancelWheelIdleRelease })
        val revCont = revActions.filterIsInstance<GestureAction.ContinueStroke>().single()
        assertTrue(revCont.willContinue)
        assertTrue("Reversed wheel must continue smoothly downward", revCont.points.last().y > revCont.points.first().y)

        // Stale idle timeout from previous token must be ignored.
        assertTrue(ctrl.onWheelIdleTimeout(idle.token).isEmpty())
    }

    @Test
    fun wheelIgnoredWhileLeftDragIsActive() {
        val ctrl = newController()
        ctrl.onMouseMovePx(500f, 1000f, nowMs = 0L)
        ctrl.onLeftButton(pressed = true, nowMs = 0L)
        val dragStart = ctrl.onMouseMovePx(500f, 940f, nowMs = 10L).single() as GestureAction.StartStroke
        assertEquals(GestureKind.DRAG, dragStart.kind)

        // Accidental trackpad scroll during drag must be ignored.
        assertTrue(ctrl.onMouseWheel(delta = -3, horizontal = false).isEmpty())
    }

    @Test
    fun clickDuringActiveWheelSupersedesCleanlyAndIgnoresStaleCallbacks() {
        val ctrl = newController()
        val wheelStart = ctrl.onMouseWheel(delta = -1, horizontal = false).single() as GestureAction.StartStroke
        // Wheel is in-flight. User presses and quickly releases left mouse button -> tap!
        val downActions = ctrl.onLeftButton(pressed = true, nowMs = 5L)
        // Wheel was in-flight so no duplicate lift dispatched synchronously yet.
        assertTrue(downActions.isEmpty())

        val upActions = ctrl.onLeftButton(pressed = false, nowMs = 15L)
        val tap = upActions.filterIsInstance<GestureAction.Tap>().single()
        assertTrue(tap.token > wheelStart.token)

        // Stale wheel cancellation callback arrives after tap started -> must be ignored!
        assertTrue(ctrl.onGestureCancelled(wheelStart.token).isEmpty())
        assertTrue(ctrl.onGestureCompleted(tap.token).isEmpty())
    }

    @Test
    fun nonDragInteractionLiftsIdleHeldWheelFinger() {
        val ctrl = newController()
        val wheelStart = ctrl.onMouseWheel(delta = -1, horizontal = false).single() as GestureAction.StartStroke
        ctrl.onGestureCompleted(wheelStart.token) // Now idle with virtual finger held down

        // Right-click / Back / Key arrives -> immediately lifts wheel finger so it doesn't stay stuck down.
        val releaseActions = ctrl.onNonDragInteraction()
        assertTrue(releaseActions.any { it is GestureAction.CancelWheelIdleRelease })
        val lift = releaseActions.filterIsInstance<GestureAction.ContinueStroke>().single()
        assertFalse(lift.willContinue)
    }

    @Test
    fun quickSwipeReleasePreservesFlingVelocityEvenWhenFinalCursorMatchesStrokeEnd() {
        val ctrl = newController(w = 1080, h = 2400, density = 2.625f)
        ctrl.onMouseMovePx(540f, 1600f, nowMs = 100L)
        ctrl.onLeftButton(pressed = true, nowMs = 100L)

        // Fast upward swipe (~3.0 px/ms = 3000 px/s)
        val s1 = ctrl.onMouseMovePx(540f, 1540f, nowMs = 120L).single() as GestureAction.StartStroke
        assertTrue(ctrl.onMouseMovePx(540f, 1480f, nowMs = 140L).isEmpty()) // buffered in flight
        val s2 = ctrl.onGestureCompleted(s1.token).single() as GestureAction.ContinueStroke
        assertTrue(ctrl.onMouseMovePx(540f, 1420f, nowMs = 160L).isEmpty()) // buffered in flight
        val s3 = ctrl.onGestureCompleted(s2.token).single() as GestureAction.ContinueStroke
        assertTrue(ctrl.onGestureCompleted(s3.token).isEmpty()) // strokeEnd is now (540, 1420), idle

        // User releases immediately at the EXACT same coordinate (540, 1420) 5ms later!
        val finalStroke = ctrl.onLeftButton(pressed = false, nowMs = 165L)
            .single() as GestureAction.ContinueStroke
        assertFalse(finalStroke.willContinue)
        assertEquals(AccessibilityGestureController.FINAL_FLING_RELEASE_MS, finalStroke.durationMs)

        val dy = finalStroke.points.last().y - finalStroke.points.first().y
        val releaseSpeedPxPerSec = abs(dy) / (finalStroke.durationMs / 1000f)
        assertTrue("Final fling stroke must continue upward (dy=$dy)", dy < -15f)
        assertTrue(
            "Final release velocity must preserve fling (> 1500 px/s, actual=$releaseSpeedPxPerSec)",
            releaseSpeedPxPerSec >= 1500f,
        )
    }

    @Test
    fun slowOrPausedDragReleaseDoesNotExtrapolateOrOvershoot() {
        val ctrl = newController(w = 1080, h = 2400, density = 2.625f)
        ctrl.onMouseMovePx(540f, 1200f, nowMs = 100L)
        ctrl.onLeftButton(pressed = true, nowMs = 100L)

        // Fast drag, then user PAUSES for 80ms (> FLING_STALE_MS) to carefully position drop target.
        val s1 = ctrl.onMouseMovePx(540f, 1100f, nowMs = 120L).single() as GestureAction.StartStroke
        assertTrue(ctrl.onGestureCompleted(s1.token).isEmpty())

        // Release after 80ms pause at (540, 1100): MUST NOT fling/extrapolate!
        val finalStroke = ctrl.onLeftButton(pressed = false, nowMs = 200L)
            .single() as GestureAction.ContinueStroke
        assertFalse(finalStroke.willContinue)
        assertEquals(AccessibilityGestureController.FINAL_STATIC_RELEASE_MS, finalStroke.durationMs)
        val travel = hypot(
            finalStroke.points.last().x - finalStroke.points.first().x,
            finalStroke.points.last().y - finalStroke.points.first().y,
        )
        assertTrue("Paused drag release must stay within 1px (actual=$travel)", travel <= 1.0f)
    }

    @Test
    fun inFlightPointerUpSnapshotsVelocityAtReleaseTimeNotCompletionTime() {
        val ctrl = newController(w = 1080, h = 2400, density = 2.625f)
        ctrl.onMouseMovePx(540f, 1500f, nowMs = 0L)
        ctrl.onLeftButton(pressed = true, nowMs = 0L)

        val s1 = ctrl.onMouseMovePx(540f, 1440f, nowMs = 20L).single() as GestureAction.StartStroke
        // User releases 10ms later while s1 is STILL in flight.
        assertTrue(ctrl.onLeftButton(pressed = false, nowMs = 30L).isEmpty())

        // Completion arrives -> final stroke must use the velocity snapshotted at t=30ms!
        val finalStroke = ctrl.onGestureCompleted(s1.token).single() as GestureAction.ContinueStroke
        assertFalse(finalStroke.willContinue)
        assertTrue(
            "In-flight release must still preserve upward fling velocity",
            finalStroke.points.last().y < finalStroke.points.first().y - 10f,
        )
    }

    @Test
    fun dragBuffersIntermediateCurvePointsDuringInFlightStroke() {
        val ctrl = newController()
        ctrl.onMouseMovePx(200f, 500f, nowMs = 0L)
        ctrl.onLeftButton(pressed = true, nowMs = 0L)

        val s1 = ctrl.onMouseMovePx(230f, 500f, nowMs = 10L).single() as GestureAction.StartStroke
        // Multiple curved points arrive while s1 is in flight.
        assertTrue(ctrl.onMouseMovePx(260f, 520f, nowMs = 14L).isEmpty())
        assertTrue(ctrl.onMouseMovePx(290f, 560f, nowMs = 18L).isEmpty())
        assertTrue(ctrl.onMouseMovePx(310f, 610f, nowMs = 22L).isEmpty())

        val s2 = ctrl.onGestureCompleted(s1.token).single() as GestureAction.ContinueStroke
        assertTrue("Polyline must preserve intermediate points (size=${s2.points.size})", s2.points.size >= 4)
        assertEquals(230f, s2.points.first().x, 0.001f)
        assertEquals(310f, s2.points.last().x, 0.001f)
        assertEquals(610f, s2.points.last().y, 0.001f)
    }

    @Test
    fun boundaryCoordinatesNeverExceedScreenBoundsOnFinalRelease() {
        val ctrl = newController(w = 1080, h = 2400, density = 2.625f)
        // Drag right up to the bottom-right corner (1079, 2399)
        ctrl.onMouseMovePx(1050f, 2380f, nowMs = 0L)
        ctrl.onLeftButton(pressed = true, nowMs = 0L)
        val s1 = ctrl.onMouseMovePx(1079f, 2399f, nowMs = 20L).single() as GestureAction.StartStroke
        ctrl.onGestureCompleted(s1.token)

        // Release at right edge -> safeNudgePoint must step inward (<= 1079), never overflow to 1079.5!
        val finalStroke = ctrl.onLeftButton(pressed = false, nowMs = 120L)
            .single() as GestureAction.ContinueStroke
        for (pt in finalStroke.points) {
            assertTrue("X out of bounds: ${pt.x}", pt.x in 0f..1079f)
            assertTrue("Y out of bounds: ${pt.y}", pt.y in 0f..2399f)
        }
        val dist = hypot(
            finalStroke.points.last().x - finalStroke.points.first().x,
            finalStroke.points.last().y - finalStroke.points.first().y,
        )
        assertTrue("Final continueStroke must remain non-zero length", dist >= 0.5f)
    }

    @Test
    fun tinyScreenAndDispatchFailureNeverDeadlockOrLoop() {
        val ctrl = newController(w = 120, h = 120, density = 2.625f)
        val actions = ctrl.onMouseWheel(delta = -5, horizontal = false)
        val start = actions.single() as GestureAction.StartStroke
        assertTrue(start.points.all { it.x in 0f..119f && it.y in 0f..119f })

        // Simulate dispatchGesture returning false synchronously -> state resets cleanly.
        ctrl.onDispatchFailed(start.token)
        // Next wheel works cleanly without wedged wheelInFlight = true.
        val next = ctrl.onMouseWheel(delta = -1, horizontal = false)
        assertEquals(1, next.size)
        assertTrue(next[0] is GestureAction.StartStroke)
    }
}
