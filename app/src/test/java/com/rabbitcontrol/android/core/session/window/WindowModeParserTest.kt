package com.rabbitcontrol.android.core.session.window

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowModeParserTest {

    @Test
    fun parsesCapabilitiesWithOptionalVirtualDisplay() {
        val caps = WindowModeParser.caps(
            JSONObject("""{"supports_window_mode":true,"max_window_streams":4,"supports_unicode_text_input":true,"supports_window_file_drop":true}"""),
        )
        assertTrue(caps.supportsWindowMode)
        assertEquals(4, caps.maxWindowStreams)
        assertTrue(caps.supportsUnicodeText)
        assertFalse(caps.supportsAppAudio)
        assertNull(caps.supportsVirtualDisplay)
        assertEquals(true, WindowModeParser.caps(JSONObject("""{"supports_window_virtual_display":true}""")).supportsVirtualDisplay)
    }

    @Test
    fun parsesAppsSkippingEntriesWithoutId() {
        val apps = WindowModeParser.apps(
            JSONArray("""[{"app_id":"com.tencent.xinWeChat","name":"微信","is_running":true,"window_count":2,"icon_hash":"h","badge_label":"3"},{"name":"x"},{"app_id":"com.apple.Notes"}]"""),
        )
        assertEquals(listOf("com.tencent.xinWeChat", "com.apple.Notes"), apps.map { it.appId })
        assertEquals("微信", apps[0].name)
        assertEquals(2, apps[0].windowCount)
        assertEquals("3", apps[0].badgeLabel)
        assertEquals("com.apple.Notes", apps[1].name)
        assertFalse(apps[1].isRunning)
    }

    @Test
    fun parsesTopologyKindsStatesAndInset() {
        val windows = WindowModeParser.windows(
            JSONArray(
                """[
                {"window_id":101,"stream_id":1,"app_id":"a","kind":"main","state":"normal","rel_w":1200,"rel_h":800,"scale_factor":200,"title":"Main","resizable":true},
                {"window_id":102,"stream_id":2,"app_id":"a","parent_window_id":101,"kind":"menu","rel_x":100,"rel_y":50,"rel_w":220,"rel_h":300,"content_inset":{"x":10,"y":10,"width":200,"height":280}},
                {"window_id":103,"stream_id":0,"app_id":"a","kind":"secondary","state":"minimized"},
                {"window_id":0,"app_id":"bad"}
                ]""",
            ),
        )
        assertEquals(3, windows.size)
        val main = windows[0]
        assertEquals(RemoteWindowKind.Main, main.kind)
        assertTrue(main.isVisible)
        assertFalse(main.isFloating)
        val menu = windows[1]
        assertTrue(menu.isFloating)
        assertEquals(101, menu.parentWindowId)
        assertEquals(200, menu.contentWidth)
        assertEquals(RemoteWindowState.Minimized, windows[2].state)
        assertFalse(windows[2].isVisible)
    }

    @Test
    fun placesFloatingChildRelativeToParentContent() {
        val parent = WindowModeParser.window(JSONObject("""{"window_id":1,"stream_id":1,"app_id":"a","rel_w":1000,"rel_h":500}"""))!!
        val menu = WindowModeParser.window(
            JSONObject("""{"window_id":2,"stream_id":2,"app_id":"a","kind":"menu","rel_x":90,"rel_y":40,"rel_w":220,"rel_h":120,"content_inset":{"x":10,"y":10,"width":200,"height":100}}"""),
        )!!
        val p = WindowModeParser.placement(menu, parent)!!
        assertEquals(0.1f, p.left, 1e-4f)
        assertEquals(0.1f, p.top, 1e-4f)
        assertEquals(0.2f, p.width, 1e-4f)
        assertEquals(0.2f, p.height, 1e-4f)

        val overflow = WindowModeParser.window(JSONObject("""{"window_id":3,"stream_id":3,"app_id":"a","kind":"popover","rel_x":950,"rel_y":480,"rel_w":200,"rel_h":100}"""))!!
        val clamped = WindowModeParser.placement(overflow, parent)!!
        assertEquals(0.8f, clamped.left, 1e-4f)
        assertEquals(0.8f, clamped.top, 1e-4f)

        val zero = WindowModeParser.window(JSONObject("""{"window_id":4,"stream_id":4,"app_id":"a","kind":"menu"}"""))!!
        assertNull(WindowModeParser.placement(zero, parent))
    }

    @Test
    fun stateDerivesTabsAndFloatingChildren() {
        val windows = WindowModeParser.windows(
            JSONArray(
                """[
                {"window_id":1,"stream_id":1,"app_id":"b","z_order":1},
                {"window_id":2,"stream_id":2,"app_id":"a","z_order":5},
                {"window_id":3,"stream_id":3,"app_id":"a","kind":"menu","parent_window_id":2,"z_order":9},
                {"window_id":4,"stream_id":4,"app_id":"a","kind":"popover","parent_window_id":2,"z_order":7,"state":"minimized"}
                ]""",
            ),
        )
        val st = WindowModeState(windows = windows, focusedWindowId = 2)
        assertEquals(listOf(2, 1), st.tabs.map { it.windowId })
        assertEquals(listOf(3), st.floatingChildren(2).map { it.windowId })
        assertEquals(setOf("b", "a"), st.openAppIds)
        assertEquals(2, st.focusedWindow?.windowId)
    }

    @Test
    fun keepsU64BlobIdsExactThroughJsonParsing() {
        val raw = """{"updates":[{"kind":"window_drop_event","data":{"event":"progress","blob_id":9223372036854775809,"transferred_bytes":10}}]}"""
        val data = JSONObject(WindowModeParser.quoteBlobIds(raw))
            .getJSONArray("updates").getJSONObject(0).getJSONObject("data")
        assertEquals("9223372036854775809", WindowModeParser.blobId(data, "blob_id"))
        assertEquals(10L, data.optLong("transferred_bytes"))

        val started = JSONObject(WindowModeParser.quoteBlobIds("""{"blobId": 18446744073709551615}"""))
        assertEquals("18446744073709551615", WindowModeParser.blobId(started, "blobId"))

        val untouched = """{"running":true,"updates":[{"kind":"hud"}]}"""
        assertEquals(untouched, WindowModeParser.quoteBlobIds(untouched))
        assertNull(WindowModeParser.blobId(JSONObject("""{"blobId":"-1"}"""), "blobId"))
        assertNull(WindowModeParser.blobId(JSONObject("{}"), "blobId"))
    }

    @Test
    fun cancelCommandSerializesFullUnsignedBlobId() {
        val cmd = JSONObject().put("type", "window_cancel_file_drop").put("blobId", java.math.BigInteger("9223372036854775809"))
        assertTrue(cmd.toString().contains("\"blobId\":9223372036854775809"))
    }
}
