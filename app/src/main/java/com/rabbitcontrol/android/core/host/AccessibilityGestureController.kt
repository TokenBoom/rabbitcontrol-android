package com.rabbitcontrol.android.core.host

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sign

/**
 * Pure-Kotlin touch gesture state machine for [RabbitAccessibilityService].
 *
 * Threading invariant: all methods are invoked sequentially on `RabbitAccessibilityService`'s
 * single `inputHandler` thread (zero locks, zero blocking IPC).
 *
 * Responsibilities:
 * - Continuous scroll-wheel gesture chaining (`willContinue = true` + `continueStroke`) with
 *   safe interior margins (avoiding Android edge gestures), seamless edge re-anchoring with
 *   anti-phantom-tap minimum travel, and 90ms idle release (well below 400ms long-press).
 * - Smooth live dragging with buffered multi-point paths while a stroke is in flight, DPI-scaled
 *   tap slop, and velocity-preserving release segments so Android's `VelocityTracker` triggers
 *   native fling inertia on quick swipes without causing overshoot on slow/paused drags.
 * - Mutual exclusion between drag, tap, wheel, and non-pointer actions guarded by a strictly
 *   monotonic [activeToken] so stale async gesture callbacks can never corrupt newer state.
 */
internal class AccessibilityGestureController {

    data class DisplayMetricsSnapshot(
        val widthPx: Int,
        val heightPx: Int,
        val density: Float,
    ) {
        val safeWidth: Int = widthPx.coerceAtLeast(2)
        val safeHeight: Int = heightPx.coerceAtLeast(2)
        val maxX: Float = (safeWidth - 1).toFloat()
        val maxY: Float = (safeHeight - 1).toFloat()
        val safeDensity: Float = if (density.isFinite() && density > 0f) {
            density.coerceIn(0.75f, 6f)
        } else {
            DEFAULT_DENSITY
        }
    }

    data class GesturePoint(val x: Float, val y: Float)

    enum class GestureKind {
        DRAG,
        WHEEL,
        TAP,
    }

    sealed class GestureAction {
        data class StartStroke(
            val token: Long,
            val kind: GestureKind,
            val points: List<GesturePoint>,
            val durationMs: Long,
            val willContinue: Boolean,
        ) : GestureAction()

        data class ContinueStroke(
            val token: Long,
            val kind: GestureKind,
            val points: List<GesturePoint>,
            val durationMs: Long,
            val willContinue: Boolean,
        ) : GestureAction()

        data class Tap(
            val token: Long,
            val x: Float,
            val y: Float,
            val durationMs: Long,
        ) : GestureAction()

        data class ScheduleWheelIdleRelease(
            val token: Long,
            val delayMs: Long,
        ) : GestureAction()

        data object CancelWheelIdleRelease : GestureAction()
    }

    private data class VelocitySample(
        val x: Float,
        val y: Float,
        val timeMs: Long,
    )

    private data class PendingWheelAxisSwitch(
        val horizontal: Boolean,
        val pendingPx: Float,
    )

    private data class ReleaseVelocity(
        val vxPxPerMs: Float,
        val vyPxPerMs: Float,
        val hasFling: Boolean,
    )

    private var metrics = DisplayMetricsSnapshot(1080, 2400, DEFAULT_DENSITY)
    var cursorX: Float = 540f
        private set
    var cursorY: Float = 1200f
        private set

    private var activeToken: Long = 0L
    private var activeKind: GestureKind? = null

    // Drag state
    private var leftButtonDown = false
    private var downX = 0f
    private var downY = 0f
    private var dragActive = false
    private var dragInFlight = false
    private var dragFinalizing = false
    private var dragReleasePending = false
    private var dragEndX = 0f
    private var dragEndY = 0f
    private val dragBufferedPoints = ArrayDeque<GesturePoint>(MAX_BUFFERED_POINTS)
    private val dragVelocitySamples = ArrayDeque<VelocitySample>(MAX_VELOCITY_SAMPLES)
    private var releaseSnapshot: ReleaseVelocity? = null

    // Wheel state
    private var wheelActive = false
    private var wheelInFlight = false
    private var wheelFinalizing = false
    private var wheelReleasePending = false
    private var wheelReanchorPending = false
    private var wheelHorizontal = false
    private var wheelPosX = 0f
    private var wheelPosY = 0f
    private var wheelPendingPx = 0f
    private var wheelNextAxisSwitch: PendingWheelAxisSwitch? = null
    private var wheelIdleTimerToken = 0L

    fun updateDisplayMetrics(snapshot: DisplayMetricsSnapshot, centerCursor: Boolean = false) {
        metrics = snapshot
        if (centerCursor) {
            cursorX = snapshot.safeWidth * 0.5f
            cursorY = snapshot.safeHeight * 0.5f
        } else {
            cursorX = clampX(cursorX)
            cursorY = clampY(cursorY)
        }
        downX = clampX(downX)
        downY = clampY(downY)
        dragEndX = clampX(dragEndX)
        dragEndY = clampY(dragEndY)
        wheelPosX = clampX(wheelPosX)
        wheelPosY = clampY(wheelPosY)
    }

    fun denormalize(normX: Int, normY: Int): GesturePoint {
        val x = ((normX.coerceIn(0, 65535) / 65535f) * metrics.maxX).coerceIn(0f, metrics.maxX)
        val y = ((normY.coerceIn(0, 65535) / 65535f) * metrics.maxY).coerceIn(0f, metrics.maxY)
        return GesturePoint(x, y)
    }

    fun reset(): List<GestureAction> {
        val actions = ArrayList<GestureAction>(1)
        if (wheelIdleTimerToken != 0L) {
            wheelIdleTimerToken = 0L
            actions.add(GestureAction.CancelWheelIdleRelease)
        }
        activeToken++
        activeKind = null
        clearDragState(clearButtonDown = true)
        clearWheelState()
        return actions
    }

    fun onMouseMove(normX: Int, normY: Int, nowMs: Long): List<GestureAction> {
        val pt = denormalize(normX, normY)
        return onMouseMovePx(pt.x, pt.y, nowMs)
    }

    fun onMouseMovePx(rawX: Float, rawY: Float, nowMs: Long): List<GestureAction> {
        val px = clampX(rawX)
        val py = clampY(rawY)
        cursorX = px
        cursorY = py
        if (!leftButtonDown) return emptyList()

        recordVelocitySample(px, py, nowMs)

        if (!dragActive) {
            if (hypot(px - downX, py - downY) >= tapSlopPx()) {
                return startDragStroke()
            }
            return emptyList()
        }

        if (dragFinalizing) {
            return emptyList()
        }

        if (dragInFlight) {
            bufferDragPoint(px, py)
            return emptyList()
        }

        return dispatchDragContinue(final = false)
    }

    fun onLeftButton(pressed: Boolean, nowMs: Long): List<GestureAction> {
        val actions = ArrayList<GestureAction>(2)
        if (pressed) {
            // If an old drag stroke is still active/finalizing, invalidate its token so stale
            // completion callbacks cannot interfere with the new button press.
            if (dragActive || dragFinalizing) {
                if (activeKind == GestureKind.DRAG) {
                    activeToken++
                    activeKind = null
                }
                clearDragState(clearButtonDown = false)
            }
            leftButtonDown = true
            downX = cursorX
            downY = cursorY
            dragBufferedPoints.clear()
            dragVelocitySamples.clear()
            releaseSnapshot = null
            recordVelocitySample(downX, downY, nowMs)

            if (wheelActive) {
                actions.addAll(requestWheelRelease(dropPending = true))
            }
            return actions
        }

        if (!leftButtonDown) return emptyList()
        leftButtonDown = false

        if (!dragActive) {
            val tapX = cursorX
            val tapY = cursorY
            dragVelocitySamples.clear()
            dragBufferedPoints.clear()
            if (wheelActive) {
                actions.addAll(cancelWheelForSupersedingGesture())
            }
            val token = nextToken(GestureKind.TAP)
            actions.add(GestureAction.Tap(token, tapX, tapY, TAP_DURATION_MS))
            return actions
        }

        if (dragFinalizing) {
            return emptyList()
        }

        releaseSnapshot = computeReleaseVelocity(nowMs)
        dragReleasePending = true
        if (!dragInFlight) {
            actions.addAll(dispatchDragContinue(final = true))
        }
        return actions
    }

    /**
     * Releases any open wheel gesture before non-left-button or keyboard actions so a virtual
     * finger never stays held down across Back/Home/Recents or key input.
     */
    fun onNonDragInteraction(): List<GestureAction> {
        if (!wheelActive) return emptyList()
        return requestWheelRelease(dropPending = true)
    }

    fun onMouseWheel(delta: Int, horizontal: Boolean): List<GestureAction> {
        if (delta == 0) return emptyList()
        // Never interrupt an active left-button drag with accidental trackpad scroll.
        if (leftButtonDown || dragActive) return emptyList()

        val stepPx = stepPerLinePx()
        val deltaPx = delta.coerceIn(-MAX_WHEEL_LINES_PER_EVENT, MAX_WHEEL_LINES_PER_EVENT) * stepPx
        val maxPending = maxWheelPendingPx(horizontal)

        val actions = ArrayList<GestureAction>(2)
        if (wheelIdleTimerToken != 0L) {
            wheelIdleTimerToken = 0L
            actions.add(GestureAction.CancelWheelIdleRelease)
        }

        // Case 1: No wheel stroke currently active -> start a fresh continuous wheel stroke.
        if (!wheelActive) {
            wheelHorizontal = horizontal
            wheelPendingPx = deltaPx.coerceIn(-maxPending, maxPending)
            wheelReanchorPending = false
            wheelReleasePending = false
            wheelNextAxisSwitch = null
            actions.addAll(startWheelStroke(fromReanchor = false))
            return actions
        }

        // Case 2: Currently finalizing (lifting) an existing wheel stroke -> buffer for onCompleted.
        if (wheelFinalizing) {
            if (horizontal == wheelHorizontal && wheelNextAxisSwitch == null) {
                wheelPendingPx = mergePendingPx(wheelPendingPx, deltaPx, maxPending)
            } else {
                val prev = wheelNextAxisSwitch
                val merged = if (prev != null && prev.horizontal == horizontal) {
                    mergePendingPx(prev.pendingPx, deltaPx, maxPending)
                } else {
                    deltaPx.coerceIn(-maxPending, maxPending)
                }
                wheelNextAxisSwitch = PendingWheelAxisSwitch(horizontal, merged)
            }
            return actions
        }

        // Case 3: Active wheel stroke on a different axis -> smoothly lift and switch on completion.
        if (horizontal != wheelHorizontal) {
            val prev = wheelNextAxisSwitch
            val merged = if (prev != null && prev.horizontal == horizontal) {
                mergePendingPx(prev.pendingPx, deltaPx, maxPending)
            } else {
                deltaPx.coerceIn(-maxPending, maxPending)
            }
            wheelNextAxisSwitch = PendingWheelAxisSwitch(horizontal, merged)
            wheelPendingPx = 0f
            wheelReanchorPending = false
            if (!wheelInFlight) {
                actions.addAll(dispatchWheelLift())
            }
            return actions
        }

        // Case 4: Active wheel stroke on the same axis -> accumulate (resetting on direction reversal).
        wheelNextAxisSwitch = null
        wheelReleasePending = false
        wheelPendingPx = mergePendingPx(wheelPendingPx, deltaPx, maxPending)

        if (!wheelInFlight) {
            actions.addAll(advanceActiveWheelStroke())
        }
        return actions
    }

    fun onWheelIdleTimeout(token: Long): List<GestureAction> {
        if (token == 0L || token != wheelIdleTimerToken) return emptyList()
        wheelIdleTimerToken = 0L
        if (!wheelActive || token != activeToken || wheelInFlight || wheelFinalizing) {
            return emptyList()
        }
        return dispatchWheelLift()
    }

    fun onGestureCompleted(token: Long): List<GestureAction> {
        if (token != activeToken) return emptyList()

        return when (activeKind) {
            GestureKind.DRAG -> handleDragCompleted()
            GestureKind.WHEEL -> handleWheelCompleted()
            GestureKind.TAP -> {
                activeKind = null
                emptyList()
            }
            null -> emptyList()
        }
    }

    fun onGestureCancelled(token: Long): List<GestureAction> {
        if (token != activeToken) return emptyList()

        return when (activeKind) {
            GestureKind.DRAG -> {
                clearDragState(clearButtonDown = false)
                activeKind = null
                // Match existing recovery behavior: if button is still held, restart from cursor.
                downX = cursorX
                downY = cursorY
                emptyList()
            }
            GestureKind.WHEEL -> {
                val actions = cancelWheelIdleTimerIfSet()
                clearWheelState()
                activeKind = null
                actions
            }
            GestureKind.TAP -> {
                activeKind = null
                emptyList()
            }
            null -> emptyList()
        }
    }

    fun onDispatchFailed(token: Long): List<GestureAction> {
        if (token != activeToken) return emptyList()
        val actions = cancelWheelIdleTimerIfSet()
        when (activeKind) {
            GestureKind.DRAG -> clearDragState(clearButtonDown = false)
            GestureKind.WHEEL -> clearWheelState()
            GestureKind.TAP, null -> Unit
        }
        activeKind = null
        return actions
    }

    // ── Drag internals ──────────────────────────────────────────────────────────

    private fun startDragStroke(): List<GestureAction> {
        val actions = ArrayList<GestureAction>(2)
        if (wheelActive) {
            actions.addAll(cancelWheelForSupersedingGesture())
        }
        val sx = clampX(downX)
        val sy = clampY(downY)
        val ex = clampX(cursorX)
        val ey = clampY(cursorY)
        val token = nextToken(GestureKind.DRAG)
        dragActive = true
        dragInFlight = true
        dragFinalizing = false
        dragReleasePending = false
        dragEndX = ex
        dragEndY = ey
        dragBufferedPoints.clear()
        actions.add(
            GestureAction.StartStroke(
                token = token,
                kind = GestureKind.DRAG,
                points = listOf(GesturePoint(sx, sy), GesturePoint(ex, ey)),
                durationMs = DRAG_SEGMENT_MS,
                willContinue = true,
            ),
        )
        return actions
    }

    private fun dispatchDragContinue(final: Boolean): List<GestureAction> {
        if (!dragActive) return emptyList()

        val start = GesturePoint(dragEndX, dragEndY)
        val points = ArrayList<GesturePoint>(dragBufferedPoints.size + 3)
        points.add(start)

        // Append buffered intermediate points that arrived while previous segment was in flight.
        while (dragBufferedPoints.isNotEmpty()) {
            val pt = dragBufferedPoints.removeFirst()
            val last = points.last()
            if (hypot(pt.x - last.x, pt.y - last.y) >= MIN_POLYLINE_POINT_SPACING_PX) {
                points.add(pt)
            }
        }
        val latest = GesturePoint(clampX(cursorX), clampY(cursorY))
        if (hypot(latest.x - points.last().x, latest.y - points.last().y) >= MIN_POLYLINE_POINT_SPACING_PX) {
            points.add(latest)
        }

        val realDist = pathLength(points)

        val durationMs: Long
        if (!final) {
            if (points.size < 2 || realDist < MIN_DRAG_CONTINUE_PX) {
                return emptyList()
            }
            durationMs = DRAG_SEGMENT_MS
        } else {
            val snap = releaseSnapshot
            releaseSnapshot = null
            if (snap != null && snap.hasFling) {
                val speed = hypot(snap.vxPxPerMs, snap.vyPxPerMs)
                val maxExtrap = maxFlingExtrapPx()
                val desiredDist = (speed * FINAL_FLING_RELEASE_MS).coerceAtMost(maxExtrap)
                if (realDist >= desiredDist * FLING_EXISTING_DIST_RATIO && speed > 0f) {
                    durationMs = (realDist / speed).roundToLong()
                        .coerceIn(FINAL_STATIC_RELEASE_MS, DRAG_SEGMENT_MS)
                } else {
                    val needed = (desiredDist - realDist).coerceAtLeast(0f)
                    if (needed > 0f && speed > 0f) {
                        val ux = snap.vxPxPerMs / speed
                        val uy = snap.vyPxPerMs / speed
                        val anchor = points.last()
                        val extrap = GesturePoint(
                            clampX(anchor.x + ux * needed),
                            clampY(anchor.y + uy * needed),
                        )
                        if (hypot(extrap.x - anchor.x, extrap.y - anchor.y) >= 0.5f) {
                            points.add(extrap)
                        }
                    }
                    durationMs = FINAL_FLING_RELEASE_MS
                }
            } else {
                durationMs = if (realDist >= 20f) DRAG_SEGMENT_MS else FINAL_STATIC_RELEASE_MS
            }

            if (points.size < 2 || pathLength(points) < 0.5f) {
                points.clear()
                points.add(start)
                points.add(safeNudgePoint(start.x, start.y))
            }
        }

        val endPt = points.last()
        dragEndX = endPt.x
        dragEndY = endPt.y
        dragInFlight = true
        dragFinalizing = final
        val token = nextToken(GestureKind.DRAG)
        return listOf(
            GestureAction.ContinueStroke(
                token = token,
                kind = GestureKind.DRAG,
                points = points,
                durationMs = durationMs,
                willContinue = !final,
            ),
        )
    }

    private fun handleDragCompleted(): List<GestureAction> {
        dragInFlight = false
        if (dragFinalizing) {
            clearDragState(clearButtonDown = false)
            activeKind = null
            return emptyList()
        }
        if (dragReleasePending) {
            return dispatchDragContinue(final = true)
        }
        if (dragBufferedPoints.isNotEmpty() || hypot(cursorX - dragEndX, cursorY - dragEndY) >= MIN_DRAG_CONTINUE_PX) {
            return dispatchDragContinue(final = false)
        }
        return emptyList()
    }

    private fun bufferDragPoint(x: Float, y: Float) {
        val last = dragBufferedPoints.lastOrNull() ?: GesturePoint(dragEndX, dragEndY)
        if (hypot(x - last.x, y - last.y) < MIN_POLYLINE_POINT_SPACING_PX) return
        if (dragBufferedPoints.size >= MAX_BUFFERED_POINTS) {
            // Preserve the earliest transition point (index 0) and drop index 1 so the path
            // stays bounded in O(1) while retaining the latest target coordinate at the tail.
            val first = dragBufferedPoints.removeFirst()
            dragBufferedPoints.removeFirst()
            dragBufferedPoints.addFirst(first)
        }
        dragBufferedPoints.addLast(GesturePoint(x, y))
    }

    private fun recordVelocitySample(x: Float, y: Float, nowMs: Long) {
        val last = dragVelocitySamples.lastOrNull()
        if (last != null) {
            val moved = hypot(x - last.x, y - last.y)
            if (moved < MIN_POLYLINE_POINT_SPACING_PX) {
                // Keep timestamp fresh only when pointer actually moved; stationary events
                // should not falsely keep a paused finger looking "recently moving".
                return
            }
            if (nowMs < last.timeMs) {
                dragVelocitySamples.clear()
            }
        }
        if (dragVelocitySamples.size >= MAX_VELOCITY_SAMPLES) {
            dragVelocitySamples.removeFirst()
        }
        dragVelocitySamples.addLast(VelocitySample(x, y, nowMs))
    }

    private fun computeReleaseVelocity(nowMs: Long): ReleaseVelocity {
        if (dragVelocitySamples.size < 2) {
            return ReleaseVelocity(0f, 0f, hasFling = false)
        }
        val newest = dragVelocitySamples.last()
        val ageMs = nowMs - newest.timeMs
        if (ageMs < 0L || ageMs >= FLING_STALE_MS) {
            return ReleaseVelocity(0f, 0f, hasFling = false)
        }

        // Determine final movement direction from the last two samples.
        val prevSample = dragVelocitySamples[dragVelocitySamples.size - 2]
        if (newest.timeMs - prevSample.timeMs > VELOCITY_WINDOW_MS * 2L) {
            return ReleaseVelocity(0f, 0f, hasFling = false)
        }
        val tailDx = newest.x - prevSample.x
        val tailDy = newest.y - prevSample.y
        if (hypot(tailDx, tailDy) < 0.5f) {
            return ReleaseVelocity(0f, 0f, hasFling = false)
        }

        // Walk backward within VELOCITY_WINDOW_MS while direction stays consistent (dot >= 0).
        var anchor = prevSample
        for (i in dragVelocitySamples.size - 3 downTo 0) {
            val candidate = dragVelocitySamples[i]
            if (newest.timeMs - candidate.timeMs > VELOCITY_WINDOW_MS) break
            val segDx = anchor.x - candidate.x
            val segDy = anchor.y - candidate.y
            if (segDx * tailDx + segDy * tailDy < 0f) break
            anchor = candidate
        }

        val dtMs = newest.timeMs - anchor.timeMs
        if (dtMs < MIN_VELOCITY_DT_MS) {
            return ReleaseVelocity(0f, 0f, hasFling = false)
        }

        var vx = (newest.x - anchor.x) / dtMs.toFloat()
        var vy = (newest.y - anchor.y) / dtMs.toFloat()
        val speed = hypot(vx, vy)
        if (!speed.isFinite() || speed < minFlingSpeedPxPerMs()) {
            return ReleaseVelocity(0f, 0f, hasFling = false)
        }

        val maxSpeed = maxFlingSpeedPxPerMs()
        if (speed > maxSpeed) {
            val scale = maxSpeed / speed
            vx *= scale
            vy *= scale
        }
        return ReleaseVelocity(vx, vy, hasFling = true)
    }

    private fun clearDragState(clearButtonDown: Boolean) {
        if (clearButtonDown) leftButtonDown = false
        dragActive = false
        dragInFlight = false
        dragFinalizing = false
        dragReleasePending = false
        dragBufferedPoints.clear()
        dragVelocitySamples.clear()
        releaseSnapshot = null
    }

    // ── Wheel internals ─────────────────────────────────────────────────────────

    private fun startWheelStroke(fromReanchor: Boolean): List<GestureAction> {
        val minStart = minInitialScrollPx(wheelHorizontal)
        if (abs(wheelPendingPx) < minStart) {
            wheelPendingPx = 0f
            return emptyList()
        }

        val anchor = computeSafeWheelAnchor(wheelHorizontal, wheelPendingPx, fromReanchor)
        val runway = availableRunwayPx(anchor.x, anchor.y, wheelHorizontal, wheelPendingPx)
        val moveMag = minOf(abs(wheelPendingPx), maxWheelSegmentPx(), runway)
        if (moveMag < minStart) {
            wheelPendingPx = 0f
            return emptyList()
        }

        val signedMove = moveMag * sign(wheelPendingPx)
        wheelPendingPx -= signedMove
        if (abs(wheelPendingPx) < 0.5f) wheelPendingPx = 0f

        val endX = if (wheelHorizontal) clampX(anchor.x + signedMove) else anchor.x
        val endY = if (wheelHorizontal) anchor.y else clampY(anchor.y + signedMove)
        val durationMs = wheelSegmentDurationMs(moveMag)

        wheelActive = true
        wheelInFlight = true
        wheelFinalizing = false
        wheelReleasePending = false
        wheelReanchorPending = false
        wheelPosX = endX
        wheelPosY = endY
        val token = nextToken(GestureKind.WHEEL)
        return listOf(
            GestureAction.StartStroke(
                token = token,
                kind = GestureKind.WHEEL,
                points = listOf(anchor, GesturePoint(endX, endY)),
                durationMs = durationMs,
                willContinue = true,
            ),
        )
    }

    private fun advanceActiveWheelStroke(): List<GestureAction> {
        if (!wheelActive || wheelInFlight || wheelFinalizing) return emptyList()

        if (wheelReleasePending || leftButtonDown || dragActive) {
            wheelPendingPx = 0f
            wheelNextAxisSwitch = null
            wheelReanchorPending = false
            return dispatchWheelLift()
        }

        if (wheelNextAxisSwitch != null) {
            wheelPendingPx = 0f
            wheelReanchorPending = false
            return dispatchWheelLift()
        }

        if (abs(wheelPendingPx) < 1f) {
            wheelPendingPx = 0f
            wheelIdleTimerToken = activeToken
            return listOf(GestureAction.ScheduleWheelIdleRelease(activeToken, WHEEL_IDLE_RELEASE_MS))
        }

        val runway = availableRunwayPx(wheelPosX, wheelPosY, wheelHorizontal, wheelPendingPx)
        if (runway < MIN_WHEEL_CONTINUE_RUNWAY_PX) {
            // Reached safe screen edge: lift cleanly; re-anchor ONLY if remaining travel clears touchSlop.
            val minStart = minInitialScrollPx(wheelHorizontal)
            if (abs(wheelPendingPx) >= minStart) {
                wheelReanchorPending = true
            } else {
                wheelPendingPx = 0f
                wheelReanchorPending = false
            }
            return dispatchWheelLift()
        }

        val moveMag = minOf(abs(wheelPendingPx), maxWheelSegmentPx(), runway)
        val signedMove = moveMag * sign(wheelPendingPx)
        wheelPendingPx -= signedMove
        if (abs(wheelPendingPx) < 0.5f) wheelPendingPx = 0f

        val start = GesturePoint(wheelPosX, wheelPosY)
        val endX = if (wheelHorizontal) clampX(wheelPosX + signedMove) else wheelPosX
        val endY = if (wheelHorizontal) wheelPosY else clampY(wheelPosY + signedMove)
        val durationMs = wheelSegmentDurationMs(moveMag)

        wheelPosX = endX
        wheelPosY = endY
        wheelInFlight = true
        wheelFinalizing = false
        val token = nextToken(GestureKind.WHEEL)
        return listOf(
            GestureAction.ContinueStroke(
                token = token,
                kind = GestureKind.WHEEL,
                points = listOf(start, GesturePoint(endX, endY)),
                durationMs = durationMs,
                willContinue = true,
            ),
        )
    }

    private fun dispatchWheelLift(): List<GestureAction> {
        if (!wheelActive || wheelInFlight) return emptyList()
        val actions = cancelWheelIdleTimerIfSet()
        val start = GesturePoint(wheelPosX, wheelPosY)
        val end = safeNudgePoint(start.x, start.y)
        wheelPosX = end.x
        wheelPosY = end.y
        wheelInFlight = true
        wheelFinalizing = true
        wheelReleasePending = false
        val token = nextToken(GestureKind.WHEEL)
        actions.add(
            GestureAction.ContinueStroke(
                token = token,
                kind = GestureKind.WHEEL,
                points = listOf(start, end),
                durationMs = WHEEL_LIFT_DURATION_MS,
                willContinue = false,
            ),
        )
        return actions
    }

    private fun handleWheelCompleted(): List<GestureAction> {
        wheelInFlight = false
        if (!wheelFinalizing) {
            return advanceActiveWheelStroke()
        }

        // The wheel lift stroke just completed -> OS virtual finger is now UP.
        val pendingSwitch = wheelNextAxisSwitch
        val shouldReanchor = wheelReanchorPending
        val remainingPx = wheelPendingPx
        val prevHorizontal = wheelHorizontal

        clearWheelState()
        activeKind = null

        if (leftButtonDown || dragActive) {
            return emptyList()
        }

        if (pendingSwitch != null) {
            wheelHorizontal = pendingSwitch.horizontal
            wheelPendingPx = pendingSwitch.pendingPx
            return startWheelStroke(fromReanchor = false)
        }

        if (abs(remainingPx) >= minInitialScrollPx(prevHorizontal)) {
            wheelHorizontal = prevHorizontal
            wheelPendingPx = remainingPx
            return startWheelStroke(fromReanchor = shouldReanchor)
        }

        return emptyList()
    }

    private fun requestWheelRelease(dropPending: Boolean): List<GestureAction> {
        val actions = cancelWheelIdleTimerIfSet()
        if (dropPending) {
            wheelPendingPx = 0f
            wheelNextAxisSwitch = null
            wheelReanchorPending = false
        }
        if (!wheelActive) return actions
        if (wheelFinalizing) return actions
        if (wheelInFlight) {
            wheelReleasePending = true
            return actions
        }
        actions.addAll(dispatchWheelLift())
        return actions
    }

    private fun cancelWheelForSupersedingGesture(): List<GestureAction> {
        val actions = cancelWheelIdleTimerIfSet()
        clearWheelState()
        return actions
    }

    private fun cancelWheelIdleTimerIfSet(): ArrayList<GestureAction> {
        val actions = ArrayList<GestureAction>(1)
        if (wheelIdleTimerToken != 0L) {
            wheelIdleTimerToken = 0L
            actions.add(GestureAction.CancelWheelIdleRelease)
        }
        return actions
    }

    private fun clearWheelState() {
        wheelActive = false
        wheelInFlight = false
        wheelFinalizing = false
        wheelReleasePending = false
        wheelReanchorPending = false
        wheelPendingPx = 0f
        wheelNextAxisSwitch = null
        wheelIdleTimerToken = 0L
    }

    // ── Geometry & tuning helpers ───────────────────────────────────────────────

    private fun safeMarginX(): Float {
        val w = metrics.safeWidth.toFloat()
        return min(MAX_SAFE_MARGIN_X_PX, max(min(MIN_SAFE_MARGIN_X_PX, w * 0.15f), w * SAFE_MARGIN_X_RATIO))
    }

    private fun safeMarginY(): Float {
        val h = metrics.safeHeight.toFloat()
        return min(MAX_SAFE_MARGIN_Y_PX, max(min(MIN_SAFE_MARGIN_Y_PX, h * 0.15f), h * SAFE_MARGIN_Y_RATIO))
    }

    private fun safeBounds(horizontal: Boolean): Pair<Float, Float> {
        return if (horizontal) {
            val m = safeMarginX()
            m to (metrics.maxX - m).coerceAtLeast(m)
        } else {
            val m = safeMarginY()
            m to (metrics.maxY - m).coerceAtLeast(m)
        }
    }

    private fun computeSafeWheelAnchor(
        horizontal: Boolean,
        pendingPx: Float,
        fromReanchor: Boolean,
    ): GesturePoint {
        val (minX, maxX) = safeBounds(horizontal = true)
        val (minY, maxY) = safeBounds(horizontal = false)

        if (horizontal) {
            val safeSpan = (maxX - minX).coerceAtLeast(1f)
            val desiredRunway = min(safeSpan, max(stepPerLinePx(), safeSpan * MIN_ANCHOR_RUNWAY_RATIO))
            val ay = cursorY.coerceIn(minY, maxY)
            val ax = if (fromReanchor) {
                if (pendingPx > 0f) minX + safeSpan * REANCHOR_INSET_RATIO
                else maxX - safeSpan * REANCHOR_INSET_RATIO
            } else {
                val base = cursorX.coerceIn(minX, maxX)
                if (pendingPx > 0f) {
                    if (maxX - base >= desiredRunway) base else (maxX - desiredRunway).coerceIn(minX, maxX)
                } else {
                    if (base - minX >= desiredRunway) base else (minX + desiredRunway).coerceIn(minX, maxX)
                }
            }
            return GesturePoint(clampX(ax), clampY(ay))
        } else {
            val safeSpan = (maxY - minY).coerceAtLeast(1f)
            val desiredRunway = min(safeSpan, max(stepPerLinePx(), safeSpan * MIN_ANCHOR_RUNWAY_RATIO))
            val ax = cursorX.coerceIn(minX, maxX)
            val ay = if (fromReanchor) {
                if (pendingPx > 0f) minY + safeSpan * REANCHOR_INSET_RATIO
                else maxY - safeSpan * REANCHOR_INSET_RATIO
            } else {
                val base = cursorY.coerceIn(minY, maxY)
                if (pendingPx > 0f) {
                    if (maxY - base >= desiredRunway) base else (maxY - desiredRunway).coerceIn(minY, maxY)
                } else {
                    if (base - minY >= desiredRunway) base else (minY + desiredRunway).coerceIn(minY, maxY)
                }
            }
            return GesturePoint(clampX(ax), clampY(ay))
        }
    }

    private fun availableRunwayPx(
        x: Float,
        y: Float,
        horizontal: Boolean,
        pendingPx: Float,
    ): Float {
        val (minB, maxB) = safeBounds(horizontal)
        val pos = if (horizontal) x else y
        return if (pendingPx > 0f) {
            (maxB - pos).coerceAtLeast(0f)
        } else {
            (pos - minB).coerceAtLeast(0f)
        }
    }

    private fun mergePendingPx(current: Float, deltaPx: Float, maxPending: Float): Float {
        val base = if (current != 0f && (current > 0f) != (deltaPx > 0f)) 0f else current
        return (base + deltaPx).coerceIn(-maxPending, maxPending)
    }

    private fun tapSlopPx(): Float =
        (TAP_SLOP_DP * metrics.safeDensity).coerceIn(MIN_TAP_SLOP_PX, MAX_TAP_SLOP_PX)

    private fun stepPerLinePx(): Float =
        (WHEEL_STEP_PER_LINE_DP * metrics.safeDensity).coerceIn(MIN_WHEEL_STEP_PX, MAX_WHEEL_STEP_PX)

    private fun maxWheelSegmentPx(): Float =
        (WHEEL_MAX_SEGMENT_DP * metrics.safeDensity).coerceIn(MIN_WHEEL_MAX_SEG_PX, MAX_WHEEL_MAX_SEG_PX)

    private fun maxWheelPendingPx(horizontal: Boolean): Float {
        val dim = if (horizontal) metrics.safeWidth.toFloat() else metrics.safeHeight.toFloat()
        return (dim * MAX_WHEEL_PENDING_SCREEN_RATIO).coerceAtLeast(stepPerLinePx() * 2f)
    }

    private fun minInitialScrollPx(horizontal: Boolean): Float {
        val (minB, maxB) = safeBounds(horizontal)
        val safeSpan = (maxB - minB).coerceAtLeast(2f)
        val dpBased = (WHEEL_MIN_INITIAL_SCROLL_DP * metrics.safeDensity).coerceIn(36f, 100f)
        return min(dpBased, safeSpan * 0.45f).coerceAtLeast(1f)
    }

    private fun wheelSegmentDurationMs(distancePx: Float): Long {
        val pxPerMs = WHEEL_TARGET_SPEED_DP_PER_MS * metrics.safeDensity
        val est = (distancePx / pxPerMs).roundToLong()
        return est.coerceIn(WHEEL_MIN_SEGMENT_MS, WHEEL_MAX_SEGMENT_MS)
    }

    private fun minFlingSpeedPxPerMs(): Float = FLING_MIN_SPEED_DP_PER_MS * metrics.safeDensity

    private fun maxFlingSpeedPxPerMs(): Float = FLING_MAX_SPEED_DP_PER_MS * metrics.safeDensity

    private fun maxFlingExtrapPx(): Float = FLING_MAX_EXTRAP_DP * metrics.safeDensity

    private fun nextToken(kind: GestureKind): Long {
        activeToken++
        activeKind = kind
        return activeToken
    }

    private fun clampX(x: Float): Float {
        if (!x.isFinite()) return 0f
        return x.coerceIn(0f, metrics.maxX)
    }

    private fun clampY(y: Float): Float {
        if (!y.isFinite()) return 0f
        return y.coerceIn(0f, metrics.maxY)
    }

    private fun safeNudgePoint(x: Float, y: Float): GesturePoint {
        val cx = clampX(x)
        val cy = clampY(y)
        val nx = when {
            cx + 0.5f <= metrics.maxX -> cx + 0.5f
            cx - 0.5f >= 0f -> cx - 0.5f
            else -> cx
        }
        return GesturePoint(nx, cy)
    }

    private fun pathLength(points: List<GesturePoint>): Float {
        var total = 0f
        for (i in 1 until points.size) {
            total += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        }
        return total
    }

    companion object {
        private const val DEFAULT_DENSITY = 2.625f // 420dpi reference

        // Drag tuning
        internal const val TAP_DURATION_MS = 45L
        internal const val DRAG_SEGMENT_MS = 16L
        internal const val FINAL_STATIC_RELEASE_MS = 8L
        internal const val FINAL_FLING_RELEASE_MS = 12L
        private const val TAP_SLOP_DP = 5.5f
        private const val MIN_TAP_SLOP_PX = 10f
        private const val MAX_TAP_SLOP_PX = 16f
        private const val MIN_POLYLINE_POINT_SPACING_PX = 1.0f
        private const val MIN_DRAG_CONTINUE_PX = 0.5f
        private const val MAX_BUFFERED_POINTS = 8
        private const val MAX_VELOCITY_SAMPLES = 8
        internal const val VELOCITY_WINDOW_MS = 80L
        internal const val FLING_STALE_MS = 60L
        private const val MIN_VELOCITY_DT_MS = 4L
        private const val FLING_MIN_SPEED_DP_PER_MS = 0.15f // ~394 px/s @ 420dpi
        private const val FLING_MAX_SPEED_DP_PER_MS = 8.0f
        private const val FLING_MAX_EXTRAP_DP = 48f
        private const val FLING_EXISTING_DIST_RATIO = 0.75f

        // Wheel tuning
        internal const val WHEEL_IDLE_RELEASE_MS = 90L
        internal const val WHEEL_LIFT_DURATION_MS = 10L
        internal const val WHEEL_MIN_SEGMENT_MS = 16L
        internal const val WHEEL_MAX_SEGMENT_MS = 40L
        private const val WHEEL_STEP_PER_LINE_DP = 44f
        private const val MIN_WHEEL_STEP_PX = 72f
        private const val MAX_WHEEL_STEP_PX = 180f
        private const val WHEEL_MAX_SEGMENT_DP = 120f
        private const val MIN_WHEEL_MAX_SEG_PX = 220f
        private const val MAX_WHEEL_MAX_SEG_PX = 420f
        private const val WHEEL_TARGET_SPEED_DP_PER_MS = 2.2f // ~5.8 px/ms @ 420dpi -> ~20ms/line
        private const val WHEEL_MIN_INITIAL_SCROLL_DP = 24f // 3x Android 8dp touchSlop
        private const val MIN_WHEEL_CONTINUE_RUNWAY_PX = 8f
        private const val MAX_WHEEL_LINES_PER_EVENT = 12
        private const val MAX_WHEEL_PENDING_SCREEN_RATIO = 1.5f

        // Safe interior margins (avoid Android 10+ edge back / status bar / nav bar gestures)
        private const val SAFE_MARGIN_X_RATIO = 0.12f
        private const val MIN_SAFE_MARGIN_X_PX = 48f
        private const val MAX_SAFE_MARGIN_X_PX = 160f
        private const val SAFE_MARGIN_Y_RATIO = 0.14f
        private const val MIN_SAFE_MARGIN_Y_PX = 80f
        private const val MAX_SAFE_MARGIN_Y_PX = 260f
        private const val MIN_ANCHOR_RUNWAY_RATIO = 0.35f
        private const val REANCHOR_INSET_RATIO = 0.08f
    }
}
