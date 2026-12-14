package com.rabbitcontrol.android.core.session.window

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class WindowFocusTest {
    private val main = """{"window_id":1,"app_id":"com.tencent.xinWeChat","kind":"main","stream_id":1,"z_order":1}"""
    private val article = """{"window_id":2,"app_id":"com.tencent.xinWeChat","kind":"secondary","stream_id":2,"z_order":2}"""

    private fun WindowModeManager.topology(revision: Int, vararg windows: String) {
        handleUpdate("window_topology", JSONObject("""{"revision":$revision,"windows":[${windows.joinToString()}]}"""))
    }

    @Test fun openingAnArticleShowsItsWindowWhileWeChatMainIsStillOpen() = runTest {
        val manager = WindowModeManager(this)
        manager.topology(1, main)
        assertEquals(1, manager.state.value.focusedWindowId)
        manager.topology(2, main, article)
        assertEquals(2, manager.state.value.tabs.size)
        assertEquals(2, manager.state.value.focusedWindowId)
    }

    @Test fun waitsForVideoAndDoesNotSwitchBackAfterAUserSelection() = runTest {
        val manager = WindowModeManager(this)
        manager.topology(1, main)
        manager.topology(2, main, JSONObject(article).put("stream_id", 0).toString())
        assertEquals(1, manager.state.value.focusedWindowId)
        manager.topology(3, main, article)
        assertEquals(2, manager.state.value.focusedWindowId)
        manager.focusWindow(1)
        manager.topology(4, article, main)
        assertEquals(1, manager.state.value.focusedWindowId)
    }

    @Test fun backgroundAppsMenusAndPreviewsDoNotTakeFocus() = runTest {
        val manager = WindowModeManager(this)
        manager.topology(1, main)
        val background = """{"window_id":3,"stream_id":3,"app_id":"terminal","z_order":10}"""
        val menu = """{"window_id":4,"stream_id":4,"app_id":"com.tencent.xinWeChat","kind":"menu","parent_window_id":1}"""
        val preview = """{"window_id":5,"stream_id":5,"app_id":"com.tencent.xinWeChat","is_overlay_preview":true}"""
        val hidden = JSONObject(article).put("state", "minimized").toString()
        manager.topology(2, main, background, menu, preview, hidden)
        assertEquals(1, manager.state.value.focusedWindowId)
        assertEquals(4, manager.state.value.floatingChildren(1).first().windowId)
    }

    @Test fun newestFrontmostTabWinsThenClosingItReturnsToWeChat() = runTest {
        val manager = WindowModeManager(this)
        val background = """{"window_id":3,"stream_id":3,"app_id":"terminal","z_order":10}"""
        val front = JSONObject(article).put("window_id", 4).put("stream_id", 4).put("z_order", 5).toString()
        manager.topology(1, main)
        manager.topology(3, main, front, article, background)
        assertEquals(4, manager.state.value.focusedWindowId)
        manager.topology(2, main, article)
        assertEquals(4, manager.state.value.focusedWindowId)
        manager.topology(4, main, background)
        assertEquals(1, manager.state.value.focusedWindowId)
    }
}
