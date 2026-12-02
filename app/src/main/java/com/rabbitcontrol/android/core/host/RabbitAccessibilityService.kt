package com.rabbitcontrol.android.core.host

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.MOD_ALT
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.MOD_CTRL
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.MOD_SHIFT
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.PendingEditShadow
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_A
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_BACKSPACE
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_C
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_DELETE
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_DOWN
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_END
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_ENTER
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_ESC
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_HOME
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_LEFT
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_LWIN
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_NUMPAD_ENTER
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_RIGHT
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_RWIN
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_TAB
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_UP
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_V
import com.rabbitcontrol.android.core.host.AccessibilityTextEditor.SC_X
import com.rabbitcontrol.android.core.i18n.AppLocaleManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.hypot

/**
 * Accessibility service enabling touch taps, drags, scroll gestures, system navigation keys,
 * text editing, and screen locking when this Android phone acts as a remote-controlled host.
 */
class RabbitAccessibilityService : AccessibilityService() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    private var cursorX = 540f
    private var cursorY = 1200f
    private var leftButtonDown = false
    private var downX = 0f
    private var downY = 0f

    // Live drag & keyboard/accessibility IPC run on a dedicated HandlerThread so same-process
    // calls against MainActivity's ViewRootImpl never deadlock on Looper.getMainLooper().
    private val inputThread = HandlerThread("RabbitA11yInput").apply { start() }
    private val inputHandler = Handler(inputThread.looper)
    private var activeStroke: GestureDescription.StrokeDescription? = null
    private var strokeInFlight = false
    private var strokeEndX = 0f
    private var strokeEndY = 0f
    private var releasePending = false

    private var pendingEditShadow: PendingEditShadow? = null
    private var editGeneration: Long = 0L
    private val guiTapTracker = AccessibilityTextEditor.GuiTapTracker()
    private var lastFocusedEditableNode: AccessibilityNodeInfo? = null

    private fun clearEditShadow() {
        pendingEditShadow = null
        editGeneration++
    }

    private fun clearCachedFocusedNode() {
        lastFocusedEditableNode?.recycle()
        lastFocusedEditableNode = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
        inputHandler.post {
            val (w, h) = screenSizePx()
            cursorX = w * 0.5f
            cursorY = h * 0.5f
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val type = event?.eventType ?: return
        when (type) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                inputHandler.post {
                    clearEditShadow()
                    clearCachedFocusedNode()
                }
            }
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> {
                val winId = event.windowId
                @Suppress("DEPRECATION")
                val copy = AccessibilityEvent.obtain(event)
                inputHandler.post {
                    try {
                        val shadow = pendingEditShadow
                        if (shadow != null && winId != shadow.windowId) {
                            clearEditShadow()
                        }
                        cacheFocusedEditableFromEvent(copy)
                    } finally {
                        copy.recycle()
                    }
                }
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> {
                val cacheFocus = type == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED
                @Suppress("DEPRECATION")
                val copy = AccessibilityEvent.obtain(event)
                inputHandler.post {
                    try {
                        handleTextOrSelectionEvent(copy, cacheFocus = cacheFocus)
                    } finally {
                        copy.recycle()
                    }
                }
            }
        }
    }

    private fun handleTextOrSelectionEvent(event: AccessibilityEvent, cacheFocus: Boolean) {
        val src = runCatching { event.source }.getOrNull() ?: return
        try {
            if (cacheFocus) {
                updateCachedFocusedNodeFromSource(src)
            }

            val shadow = pendingEditShadow ?: return
            val elapsedMs = SystemClock.elapsedRealtime() - shadow.timestampMs
            if (elapsedMs !in 0L..AccessibilityTextEditor.EVENT_SELECTION_RESTORE_WINDOW_MS) return
            if (src.windowId != shadow.windowId || !isNodeTextEditable(src)) return

            runCatching { src.refresh() }
            val currentText = editableText(src)
            val targetPos = AccessibilityTextEditor.computeSelectionRestoreTarget(
                currentText = currentText,
                expectedText = shadow.postText,
                curSelStart = src.textSelectionStart,
                curSelEnd = src.textSelectionEnd,
                targetCursor = shadow.postCursor,
            )
            if (targetPos != null) {
                setSelection(src, targetPos, targetPos)
            }
        } finally {
            src.recycle()
        }
    }

    private fun cacheFocusedEditableFromEvent(event: AccessibilityEvent) {
        val src = runCatching { event.source }.getOrNull() ?: return
        try {
            updateCachedFocusedNodeFromSource(src)
        } finally {
            src.recycle()
        }
    }

    private fun updateCachedFocusedNodeFromSource(src: AccessibilityNodeInfo) {
        var resolved: AccessibilityNodeInfo? = null
        try {
            if (isNodeTextEditable(src)) {
                @Suppress("DEPRECATION")
                resolved = AccessibilityNodeInfo.obtain(src)
            } else if (src.isFocused) {
                resolved = findEditableInSubtree(src, requireFocused = true)
                    ?: findUniqueEditableInSubtree(src)
            }
            if (resolved != null) {
                lastFocusedEditableNode?.recycle()
                lastFocusedEditableNode = resolved
                resolved = null
            }
        } finally {
            resolved?.recycle()
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        inputHandler.removeCallbacksAndMessages(null)
        val latch = CountDownLatch(1)
        val posted = inputHandler.post {
            clearEditShadow()
            clearCachedFocusedNode()
            guiTapTracker.reset()
            resetDragStroke()
            latch.countDown()
        }
        if (posted) {
            runCatching { latch.await(200L, TimeUnit.MILLISECONDS) }
        }
        inputThread.quitSafely()
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        super.onDestroy()
    }

    fun handleMouseMove(normX: Int, normY: Int) {
        val (px, py) = denormalize(normX, normY)
        inputHandler.post {
            cursorX = px
            cursorY = py
            if (!leftButtonDown) return@post
            if (activeStroke == null) {
                if (hypot(px - downX, py - downY) >= TAP_SLOP_PX) startDragStroke()
            } else if (!strokeInFlight) {
                dispatchDragSegment(final = false)
            }
        }
    }

    fun handleMouseButton(button: Int, pressed: Boolean) {
        when (button) {
            0 -> inputHandler.post { // Left button -> tap or live drag stroke
                clearEditShadow()
                if (pressed) {
                    guiTapTracker.reset()
                    leftButtonDown = true
                    releasePending = false
                    downX = cursorX
                    downY = cursorY
                } else if (leftButtonDown) {
                    leftButtonDown = false
                    if (activeStroke == null) {
                        dispatchTap(cursorX, cursorY)
                    } else {
                        releasePending = true
                        if (!strokeInFlight) dispatchDragSegment(final = true)
                    }
                }
            }
            1, 3 -> if (!pressed) { // Right / Back -> Android Back
                inputHandler.post {
                    clearEditShadow()
                    performGlobalAction(GLOBAL_ACTION_BACK)
                }
            }
            2 -> if (!pressed) { // Middle -> Home
                inputHandler.post {
                    clearEditShadow()
                    performGlobalAction(GLOBAL_ACTION_HOME)
                }
            }
            4 -> if (!pressed) { // X2 -> Recents
                inputHandler.post {
                    clearEditShadow()
                    performGlobalAction(GLOBAL_ACTION_RECENTS)
                }
            }
        }
    }

    fun handleMouseWheel(delta: Int, horizontal: Boolean) {
        inputHandler.post { doMouseWheel(delta, horizontal) }
    }

    private fun doMouseWheel(delta: Int, horizontal: Boolean) {
        if (delta == 0) return
        val (w, h) = screenSizePx()
        val step = (delta.coerceIn(-8, 8) * 110f)
        val sx = cursorX.coerceIn(20f, (w - 20).toFloat().coerceAtLeast(20f))
        val sy = cursorY.coerceIn(20f, (h - 20).toFloat().coerceAtLeast(20f))
        val ex = if (horizontal) (sx + step).coerceIn(10f, (w - 10).toFloat().coerceAtLeast(10f)) else sx
        val ey = if (horizontal) sy else (sy + step).coerceIn(10f, (h - 10).toFloat().coerceAtLeast(10f))
        if (hypot(ex - sx, ey - sy) < 8f) return
        val p = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        dispatchPath(p, 110L)
    }

    fun handleKey(scancode: Int, pressed: Boolean, modifiers: Int) {
        // Same dedicated thread as taps: a click that focuses a field must land before the next keystroke.
        inputHandler.post { doKey(scancode, pressed, modifiers) }
    }

    private fun doKey(scancode: Int, pressed: Boolean, modifiers: Int) {
        val standaloneGuiHome = guiTapTracker.onKey(scancode, pressed, modifiers)
        if (scancode == SC_LWIN || scancode == SC_RWIN) {
            if (standaloneGuiHome) {
                clearEditShadow()
                performGlobalAction(GLOBAL_ACTION_HOME)
            }
            return
        }
        if (!pressed) return

        val primaryShortcut = AccessibilityTextEditor.isPrimaryShortcutActive(modifiers, guiTapTracker.isGuiDown)
        val alt = (modifiers and MOD_ALT) != 0
        if (primaryShortcut) {
            when (scancode) {
                SC_A, SC_C, SC_V, SC_X, SC_BACKSPACE, SC_DELETE -> {
                    val focused = findFocusedEditableNode()
                    if (focused == null) {
                        logNoFocusedNode("shortcut", scancode, modifiers)
                        return
                    }
                    try {
                        when (scancode) {
                            SC_A -> {
                                clearEditShadow()
                                val len = editableText(focused).length
                                val ok = setSelection(focused, 0, len)
                                Log.d(
                                    "RC_DIAG",
                                    "a11yKey selectAll sc=0x${scancode.toString(16)} mods=0x${modifiers.toString(16)} " +
                                        "guiDown=${guiTapTracker.isGuiDown} cls=${focused.className} win=${focused.windowId} len=$len ok=$ok",
                                )
                            }
                            SC_C -> {
                                val ok = focused.performAction(AccessibilityNodeInfo.ACTION_COPY)
                                Log.d(
                                    "RC_DIAG",
                                    "a11yKey copy sc=0x${scancode.toString(16)} mods=0x${modifiers.toString(16)} " +
                                        "guiDown=${guiTapTracker.isGuiDown} cls=${focused.className} win=${focused.windowId} ok=$ok",
                                )
                            }
                            SC_V -> {
                                clearEditShadow()
                                val ok = focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                                Log.d(
                                    "RC_DIAG",
                                    "a11yKey paste sc=0x${scancode.toString(16)} mods=0x${modifiers.toString(16)} " +
                                        "guiDown=${guiTapTracker.isGuiDown} cls=${focused.className} win=${focused.windowId} ok=$ok",
                                )
                            }
                            SC_X -> {
                                clearEditShadow()
                                val ok = focused.performAction(AccessibilityNodeInfo.ACTION_CUT)
                                Log.d(
                                    "RC_DIAG",
                                    "a11yKey cut sc=0x${scancode.toString(16)} mods=0x${modifiers.toString(16)} " +
                                        "guiDown=${guiTapTracker.isGuiDown} cls=${focused.className} win=${focused.windowId} ok=$ok",
                                )
                            }
                            SC_BACKSPACE -> deleteTextInNode(
                                node = focused,
                                forward = false,
                                toLineStart = true,
                                scancode = scancode,
                                modifiers = modifiers,
                            )
                            SC_DELETE -> deleteTextInNode(
                                node = focused,
                                forward = true,
                                scancode = scancode,
                                modifiers = modifiers,
                            )
                        }
                    } finally {
                        focused.recycle()
                    }
                }
                else -> {
                    if ((modifiers and MOD_CTRL) != 0 || guiTapTracker.isGuiDown) {
                        Log.d(
                            "RC_DIAG",
                            "a11yKey ignored_shortcut sc=0x${scancode.toString(16)} mods=0x${modifiers.toString(16)} guiDown=${guiTapTracker.isGuiDown}",
                        )
                    }
                }
            }
            return
        }

        when (scancode) {
            SC_ESC -> {
                clearEditShadow()
                performGlobalAction(GLOBAL_ACTION_BACK)
                return
            }
            SC_ENTER, SC_NUMPAD_ENTER -> {
                val focused = findFocusedEditableNode()
                if (focused == null) {
                    logNoFocusedNode("enter", scancode, modifiers)
                    return
                }
                try {
                    clearEditShadow()
                    val imeEntered = if (Build.VERSION.SDK_INT >= 30) {
                        focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    } else {
                        false
                    }
                    if (!imeEntered) {
                        insertTextIntoNode(focused, "\n", scancode = scancode, modifiers = modifiers)
                    } else {
                        Log.d(
                            "RC_DIAG",
                            "a11yKey ime_enter sc=0x${scancode.toString(16)} mods=0x${modifiers.toString(16)} " +
                                "guiDown=${guiTapTracker.isGuiDown} cls=${focused.className} win=${focused.windowId} ok=true",
                        )
                    }
                } finally {
                    focused.recycle()
                }
                return
            }
            SC_BACKSPACE -> {
                val focused = findFocusedEditableNode()
                if (focused == null) {
                    logNoFocusedNode("backspace", scancode, modifiers)
                    return
                }
                try {
                    deleteTextInNode(focused, forward = false, word = alt, scancode = scancode, modifiers = modifiers)
                } finally {
                    focused.recycle()
                }
                return
            }
            SC_DELETE -> {
                val focused = findFocusedEditableNode()
                if (focused == null) {
                    logNoFocusedNode("delete", scancode, modifiers)
                    return
                }
                try {
                    deleteTextInNode(focused, forward = true, scancode = scancode, modifiers = modifiers)
                } finally {
                    focused.recycle()
                }
                return
            }
            SC_TAB -> {
                val focused = findFocusedEditableNode()
                if (focused == null) {
                    logNoFocusedNode("tab", scancode, modifiers)
                    return
                }
                try {
                    insertTextIntoNode(focused, "\t", scancode = scancode, modifiers = modifiers)
                } finally {
                    focused.recycle()
                }
                return
            }
            SC_UP, SC_DOWN, SC_LEFT, SC_RIGHT, SC_HOME, SC_END -> {
                moveCursor(scancode)
                return
            }
        }

        val shifted = (modifiers and MOD_SHIFT) != 0
        val ch = AccessibilityTextEditor.scancodeToAscii(scancode, shifted) ?: return
        val focused = findFocusedEditableNode()
        if (focused == null) {
            logNoFocusedNode("char", scancode, modifiers)
            return
        }
        try {
            insertTextIntoNode(focused, ch.toString(), scancode = scancode, modifiers = modifiers)
        } finally {
            focused.recycle()
        }
    }

    fun handleLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        }
    }

    private fun editableText(node: AccessibilityNodeInfo): String {
        return AccessibilityTextEditor.sanitizeEditableText(
            rawText = node.text?.toString(),
            isShowingHintText = Build.VERSION.SDK_INT >= 26 && node.isShowingHintText,
            hintText = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString() else null,
            lastCommittedText = pendingEditShadow?.postText,
        )
    }

    private fun setSelection(node: AccessibilityNodeInfo, start: Int, end: Int): Boolean {
        val args = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
    }

    private fun insertTextIntoNode(
        node: AccessibilityNodeInfo,
        inserted: String,
        scancode: Int = 0,
        modifiers: Int = 0,
    ) {
        val rawText = editableText(node)
        val rawSelStart = node.textSelectionStart
        val rawSelEnd = node.textSelectionEnd
        val nowMs = SystemClock.elapsedRealtime()
        val (cur, selStart, selEnd) = AccessibilityTextEditor.resolveEffectiveTextAndSelection(
            windowId = node.windowId,
            rawText = rawText,
            rawSelStart = rawSelStart,
            rawSelEnd = rawSelEnd,
            shadow = pendingEditShadow,
            nowMs = nowMs,
        )
        val result = AccessibilityTextEditor.applyInsert(cur, selStart, selEnd, inserted)
        val (ok, mode) = applyEditedText(node, cur, result, inserted, nowMs)
        Log.d(
            "RC_DIAG",
            "a11yInsert mode=$mode sc=0x${scancode.toString(16)} mods=0x${modifiers.toString(16)} " +
                "guiDown=${guiTapTracker.isGuiDown} cls=${node.className} win=${node.windowId} " +
                "rawLen=${node.text?.length ?: 0} rawSel=$rawSelStart..$rawSelEnd " +
                "len=${cur.length}->${result.newText.length} sel=$selStart..$selEnd->${result.newCursor} ok=$ok",
        )
    }

    private fun deleteTextInNode(
        node: AccessibilityNodeInfo,
        forward: Boolean,
        word: Boolean = false,
        toLineStart: Boolean = false,
        scancode: Int = 0,
        modifiers: Int = 0,
    ) {
        val rawText = editableText(node)
        val rawSelStart = node.textSelectionStart
        val rawSelEnd = node.textSelectionEnd
        val nowMs = SystemClock.elapsedRealtime()
        val (cur, selStart, selEnd) = AccessibilityTextEditor.resolveEffectiveTextAndSelection(
            windowId = node.windowId,
            rawText = rawText,
            rawSelStart = rawSelStart,
            rawSelEnd = rawSelEnd,
            shadow = pendingEditShadow,
            nowMs = nowMs,
        )
        if (cur.isEmpty()) {
            clearEditShadow()
            Log.d(
                "RC_DIAG",
                "a11yDelete sc=0x${scancode.toString(16)} mods=0x${modifiers.toString(16)} " +
                    "guiDown=${guiTapTracker.isGuiDown} cls=${node.className} win=${node.windowId} " +
                    "rawLen=${node.text?.length ?: 0} empty=true",
            )
            return
        }
        val result = if (forward) {
            AccessibilityTextEditor.applyDeleteForward(cur, selStart, selEnd)
        } else {
            AccessibilityTextEditor.applyDeleteBackward(cur, selStart, selEnd, word = word, toLineStart = toLineStart)
        }
        if (!result.changed) {
            Log.d(
                "RC_DIAG",
                "a11yDelete sc=0x${scancode.toString(16)} mods=0x${modifiers.toString(16)} " +
                    "guiDown=${guiTapTracker.isGuiDown} cls=${node.className} win=${node.windowId} " +
                    "rawLen=${node.text?.length ?: 0} rawSel=$rawSelStart..$rawSelEnd " +
                    "len=${cur.length} sel=$selStart..$selEnd noop=true",
            )
            return
        }
        val (ok, mode) = applyEditedText(node, cur, result, inserted = "", nowMs = nowMs)
        Log.d(
            "RC_DIAG",
            "a11yDelete mode=$mode fwd=$forward sc=0x${scancode.toString(16)} mods=0x${modifiers.toString(16)} " +
                "guiDown=${guiTapTracker.isGuiDown} cls=${node.className} win=${node.windowId} " +
                "rawSel=$rawSelStart..$rawSelEnd len=${cur.length}->${result.newText.length} " +
                "del=${result.deleteStart}..${result.deleteEnd} ok=$ok",
        )
    }

    private fun applyEditedText(
        node: AccessibilityNodeInfo,
        preText: String,
        result: AccessibilityTextEditor.TextEditResult,
        inserted: String,
        nowMs: Long,
    ): Pair<Boolean, String> {
        val expectedWinId = node.windowId
        val bundle = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, result.newText)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle)) {
            val refreshed = runCatching { node.refresh() }.getOrDefault(false)
            val refreshedText = if (refreshed) editableText(node) else null
            val committedNow = refreshedText != null &&
                AccessibilityTextEditor.matchesCommittedText(refreshedText, result.newText)
            if (committedNow) {
                // Only adjust selection synchronously if the widget already committed newText;
                // async hosts (e.g., Compose) revert newText if ACTION_SET_SELECTION fires on stale preText.
                val immediateCursor = result.newCursor.coerceIn(0, refreshedText!!.length)
                if (node.textSelectionStart != immediateCursor || node.textSelectionEnd != immediateCursor) {
                    setSelection(node, immediateCursor, immediateCursor)
                }
            }
            editGeneration++
            val gen = editGeneration
            pendingEditShadow = PendingEditShadow(
                windowId = expectedWinId,
                preText = preText,
                postText = result.newText,
                postCursor = result.newCursor,
                timestampMs = nowMs,
                lastInserted = inserted,
            )
            if (result.newCursor > 0 || result.newCursor < result.newText.length) {
                scheduleSelectionRestore(expectedWinId, result.newText, result.newCursor, gen, 12L)
                scheduleSelectionRestore(expectedWinId, result.newText, result.newCursor, gen, 40L)
                scheduleSelectionRestore(expectedWinId, result.newText, result.newCursor, gen, 90L)
            }
            return true to "setText"
        }

        // Fallback for WebView / Flutter / custom widgets where ACTION_SET_TEXT is unsupported.
        return if (inserted.isNotEmpty()) {
            if (result.deleteEnd > result.deleteStart) {
                setSelection(node, result.deleteStart, result.deleteEnd)
            }
            val pasted = pasteTextPreservingClipboard(node, inserted)
            if (pasted) {
                editGeneration++
                pendingEditShadow = PendingEditShadow(
                    windowId = expectedWinId,
                    preText = preText,
                    postText = result.newText,
                    postCursor = result.newCursor,
                    timestampMs = nowMs,
                    lastInserted = inserted,
                )
            }
            pasted to "paste"
        } else if (result.deleteEnd > result.deleteStart) {
            val cut = cutRangePreservingClipboard(node, result.deleteStart, result.deleteEnd)
            if (cut) {
                editGeneration++
                pendingEditShadow = PendingEditShadow(
                    windowId = expectedWinId,
                    preText = preText,
                    postText = result.newText,
                    postCursor = result.newCursor,
                    timestampMs = nowMs,
                    lastInserted = "",
                )
            }
            cut to "cut"
        } else {
            false to "none"
        }
    }

    private fun scheduleSelectionRestore(
        expectedWinId: Int,
        expectedText: String,
        targetCursor: Int,
        expectedGen: Long,
        delayMs: Long,
    ) {
        inputHandler.postDelayed({
            if (editGeneration != expectedGen) return@postDelayed
            val currentNode = findFocusedEditableNode() ?: return@postDelayed
            try {
                if (currentNode.windowId == expectedWinId) {
                    val currentText = editableText(currentNode)
                    val targetPos = AccessibilityTextEditor.computeSelectionRestoreTarget(
                        currentText = currentText,
                        expectedText = expectedText,
                        curSelStart = currentNode.textSelectionStart,
                        curSelEnd = currentNode.textSelectionEnd,
                        targetCursor = targetCursor,
                    )
                    if (targetPos != null) {
                        setSelection(currentNode, targetPos, targetPos)
                    }
                }
            } finally {
                currentNode.recycle()
            }
        }, delayMs)
    }

    private fun pasteTextPreservingClipboard(node: AccessibilityNodeInfo, text: String): Boolean {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        val previous = runCatching { cm.primaryClip }.getOrNull()
        val ok = runCatching {
            cm.setPrimaryClip(ClipData.newPlainText(TEMP_CLIP_LABEL, text))
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }.getOrDefault(false)
        if (previous != null) {
            inputHandler.postDelayed({
                runCatching {
                    val label = cm.primaryClipDescription?.label?.toString()
                    if (label == TEMP_CLIP_LABEL) {
                        cm.setPrimaryClip(previous)
                    }
                }
            }, CLIPBOARD_RESTORE_DELAY_MS)
        }
        return ok
    }

    private fun cutRangePreservingClipboard(node: AccessibilityNodeInfo, start: Int, end: Int): Boolean {
        if (!setSelection(node, start, end)) return false
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val previous = runCatching { cm?.primaryClip }.getOrNull()
        val ok = runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CUT) }.getOrDefault(false)
        if (cm != null && previous != null) {
            val postCutTimestamp = runCatching { cm.primaryClipDescription?.timestamp }.getOrNull()
            inputHandler.postDelayed({
                runCatching {
                    if (cm.primaryClipDescription?.timestamp == postCutTimestamp) {
                        cm.setPrimaryClip(previous)
                    }
                }
            }, CLIPBOARD_RESTORE_DELAY_MS)
        }
        return ok
    }

    private fun moveCursor(scancode: Int) {
        val node = findFocusedEditableNode() ?: return
        try {
            clearEditShadow()
            val rawText = editableText(node)
            val (cur, selStart, selEnd) = AccessibilityTextEditor.resolveEffectiveTextAndSelection(
                windowId = node.windowId,
                rawText = rawText,
                rawSelStart = node.textSelectionStart,
                rawSelEnd = node.textSelectionEnd,
                shadow = null,
                nowMs = SystemClock.elapsedRealtime(),
            )
            val pos = AccessibilityTextEditor.computeCursorMove(cur, selStart, selEnd, scancode)
            setSelection(node, pos, pos)
        } finally {
            node.recycle()
        }
    }

    private fun isNodeTextEditable(node: AccessibilityNodeInfo): Boolean {
        if (!node.isEnabled) return false
        if (node.isEditable) return true
        if (node.actionList.any {
                it.id == AccessibilityNodeInfo.ACTION_SET_TEXT ||
                    it.id == AccessibilityNodeInfo.ACTION_PASTE
            }
        ) {
            return true
        }
        return node.isFocusable && node.inputType != InputType.TYPE_NULL
    }

    private fun tryResolveEditableFromFocus(focus: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        runCatching { focus.refresh() }
        if (isNodeTextEditable(focus)) return focus
        val resolved = findEditableInSubtree(focus, requireFocused = true)
            ?: findUniqueEditableInSubtree(focus)
        focus.recycle()
        return resolved
    }

    private fun findEditableInSubtree(
        root: AccessibilityNodeInfo,
        requireFocused: Boolean,
        maxNodes: Int = MAX_BFS_NODES,
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var a11yFallback: AccessibilityNodeInfo? = null
        try {
            while (queue.isNotEmpty() && visited < maxNodes) {
                val cur = queue.removeFirst()
                visited++
                if (isNodeTextEditable(cur)) {
                    if (!requireFocused || cur.isFocused) {
                        a11yFallback?.recycle()
                        a11yFallback = null
                        @Suppress("DEPRECATION")
                        return if (cur === root) AccessibilityNodeInfo.obtain(root) else cur
                    }
                    if (cur.isAccessibilityFocused && a11yFallback == null) {
                        @Suppress("DEPRECATION")
                        a11yFallback = AccessibilityNodeInfo.obtain(cur)
                    }
                }
                val count = cur.childCount
                for (i in 0 until count) {
                    if (visited + queue.size >= maxNodes) break
                    val child = cur.getChild(i) ?: continue
                    queue.addLast(child)
                }
                if (cur !== root) cur.recycle()
            }
            val result = a11yFallback
            a11yFallback = null
            return result
        } finally {
            a11yFallback?.recycle()
            while (queue.isNotEmpty()) {
                val rem = queue.removeFirst()
                if (rem !== root) rem.recycle()
            }
        }
    }

    private fun findUniqueEditableInSubtree(
        root: AccessibilityNodeInfo,
        maxNodes: Int = MAX_BFS_NODES,
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var candidate: AccessibilityNodeInfo? = null
        try {
            while (queue.isNotEmpty() && visited < maxNodes) {
                val cur = queue.removeFirst()
                visited++
                if (cur !== root && isNodeTextEditable(cur)) {
                    if (candidate != null) {
                        candidate.recycle()
                        candidate = null
                        return null
                    }
                    @Suppress("DEPRECATION")
                    candidate = AccessibilityNodeInfo.obtain(cur)
                }
                val count = cur.childCount
                for (i in 0 until count) {
                    if (visited + queue.size >= maxNodes) break
                    val child = cur.getChild(i) ?: continue
                    queue.addLast(child)
                }
                if (cur !== root) cur.recycle()
            }
            val result = candidate
            candidate = null
            return result
        } finally {
            candidate?.recycle()
            while (queue.isNotEmpty()) {
                val rem = queue.removeFirst()
                if (rem !== root) rem.recycle()
            }
        }
    }

    private fun windowSearchPriority(win: AccessibilityWindowInfo): Int = when {
        win.type == AccessibilityWindowInfo.TYPE_APPLICATION && (win.isFocused || win.isActive) -> 0
        win.type == AccessibilityWindowInfo.TYPE_APPLICATION -> 1
        win.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD -> 2
        else -> 3
    }

    private fun findFocusedEditableNode(): AccessibilityNodeInfo? {
        // 1. Global input focus
        val globalFocus = runCatching { super.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (globalFocus != null) {
            tryResolveEditableFromFocus(globalFocus)?.let { return it }
        }

        // 2. Active window root input focus & multi-window fallbacks
        val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
        val activeWinId = activeRoot?.windowId
        try {
            if (activeRoot != null) {
                val focus = runCatching { activeRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
                if (focus != null) {
                    tryResolveEditableFromFocus(focus)?.let { return it }
                }
            }

            val orderedWindows = if (Build.VERSION.SDK_INT >= 21) {
                runCatching { windows.orEmpty() }
                    .getOrDefault(emptyList())
                    .sortedBy(::windowSearchPriority)
            } else {
                emptyList()
            }

            // 3. Multi-window FOCUS_INPUT scan (focused/active TYPE_APPLICATION first, IME last)
            for (win in orderedWindows) {
                val winRoot = runCatching { win.root }.getOrNull() ?: continue
                try {
                    val focus = runCatching { winRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
                    if (focus != null) {
                        tryResolveEditableFromFocus(focus)?.let { return it }
                    }
                } finally {
                    winRoot.recycle()
                }
            }

            // 4. Multi-window BFS fallback (deduplicated by windowId)
            val searchedWinIds = HashSet<Int>()
            for (win in orderedWindows) {
                if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val winRoot = runCatching { win.root }.getOrNull() ?: continue
                try {
                    if (!searchedWinIds.add(winRoot.windowId)) continue
                    findEditableInSubtree(winRoot, requireFocused = true)?.let { return it }
                } finally {
                    winRoot.recycle()
                }
            }

            if (activeRoot != null && searchedWinIds.add(activeRoot.windowId)) {
                findEditableInSubtree(activeRoot, requireFocused = true)?.let { return it }
            }

            for (win in orderedWindows) {
                if (win.type == AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val winRoot = runCatching { win.root }.getOrNull() ?: continue
                try {
                    if (!searchedWinIds.add(winRoot.windowId)) continue
                    findEditableInSubtree(winRoot, requireFocused = true)?.let { return it }
                } finally {
                    winRoot.recycle()
                }
            }

            // 5. Recent AccessibilityEvent source fallback if still focused in an active window
            val cached = lastFocusedEditableNode
            if (cached != null) {
                @Suppress("DEPRECATION")
                val copy = AccessibilityNodeInfo.obtain(cached)
                runCatching { copy.refresh() }
                val activeWinIds = HashSet<Int>(orderedWindows.size + 1)
                orderedWindows.forEach { activeWinIds.add(it.id) }
                if (activeWinId != null) activeWinIds.add(activeWinId)
                if (copy.isFocused && isNodeTextEditable(copy) && (activeWinIds.isEmpty() || copy.windowId in activeWinIds)) {
                    return copy
                }
                copy.recycle()
            }

            return null
        } finally {
            activeRoot?.recycle()
        }
    }

    private fun logNoFocusedNode(kind: String, scancode: Int, modifiers: Int) {
        val gFocus = runCatching { super.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        val gFocusCls = try {
            gFocus?.className?.toString()
        } finally {
            gFocus?.recycle()
        }
        val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
        val activeWinId = try {
            activeRoot?.windowId ?: -1
        } finally {
            activeRoot?.recycle()
        }
        val appWinCount = if (Build.VERSION.SDK_INT >= 21) {
            runCatching { windows.orEmpty().count { it.type == AccessibilityWindowInfo.TYPE_APPLICATION } }.getOrDefault(0)
        } else {
            0
        }
        Log.d(
            "RC_DIAG",
            "a11yKey $kind sc=0x${scancode.toString(16)} mods=0x${modifiers.toString(16)} " +
                "guiDown=${guiTapTracker.isGuiDown} gFocusCls=$gFocusCls activeWinId=$activeWinId " +
                "appWinCount=$appWinCount no_focused_node",
        )
    }

    private fun startDragStroke() {
        val path = Path().apply {
            moveTo(downX, downY)
            lineTo(cursorX, cursorY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, DRAG_SEGMENT_MS, true)
        strokeEndX = cursorX
        strokeEndY = cursorY
        sendStroke(stroke, final = false)
    }

    private fun dispatchDragSegment(final: Boolean) {
        val prev = activeStroke ?: return
        var tx = cursorX
        var ty = cursorY
        if (tx == strokeEndX && ty == strokeEndY) {
            if (!final) return
            tx += 0.5f // continueStroke needs a non-empty path to end the gesture
        }
        val path = Path().apply {
            moveTo(strokeEndX, strokeEndY)
            lineTo(tx, ty)
        }
        val stroke = runCatching { prev.continueStroke(path, 0L, DRAG_SEGMENT_MS, !final) }.getOrNull()
        if (stroke == null) {
            resetDragStroke()
            return
        }
        strokeEndX = tx
        strokeEndY = ty
        sendStroke(stroke, final)
    }

    private fun sendStroke(stroke: GestureDescription.StrokeDescription, final: Boolean) {
        activeStroke = stroke
        strokeInFlight = true
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val ok = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                strokeInFlight = false
                when {
                    final -> resetDragStroke()
                    releasePending -> dispatchDragSegment(final = true)
                    cursorX != strokeEndX || cursorY != strokeEndY -> dispatchDragSegment(final = false)
                }
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                resetDragStroke()
                // Restart from the current point if the button is still held.
                downX = cursorX
                downY = cursorY
            }
        }, inputHandler)
        if (!ok) resetDragStroke()
    }

    private fun resetDragStroke() {
        activeStroke = null
        strokeInFlight = false
        releasePending = false
    }

    private fun dispatchTap(x: Float, y: Float) {
        val p = Path().apply { moveTo(x, y) }
        dispatchPath(p, 45L)
    }

    private fun dispatchPath(path: Path, durationMs: Long) {
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceAtLeast(20L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, inputHandler)
    }

    private fun denormalize(normX: Int, normY: Int): Pair<Float, Float> {
        val (w, h) = screenSizePx()
        val x = ((normX.coerceIn(0, 65535) / 65535f) * (w - 1).coerceAtLeast(1)).coerceIn(0f, (w - 1).toFloat())
        val y = ((normY.coerceIn(0, 65535) / 65535f) * (h - 1).coerceAtLeast(1)).coerceIn(0f, (h - 1).toFloat())
        return x to y
    }

    private fun screenSizePx(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.currentWindowMetrics.bounds
            if (b.width() > 0 && b.height() > 0) return b.width() to b.height()
        }
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm?.defaultDisplay?.getRealMetrics(dm)
        return (if (dm.widthPixels > 0) dm.widthPixels else 1080) to
            (if (dm.heightPixels > 0) dm.heightPixels else 2400)
    }

    companion object {
        @Volatile
        var instance: RabbitAccessibilityService? = null
            private set

        private const val TAP_SLOP_PX = 18f
        private const val DRAG_SEGMENT_MS = 16L
        private const val MAX_BFS_NODES = 1024
        private const val TEMP_CLIP_LABEL = "rabbitcontrol-input"
        private const val CLIPBOARD_RESTORE_DELAY_MS = 150L

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            val expected = ComponentName(context, RabbitAccessibilityService::class.java).flattenToString()
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
        }
    }
}
