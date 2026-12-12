package com.rabbitcontrol.android.core.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionUpdateKindsTest {

    @Test
    fun classifiesCoreWindowModeFamily() {
        listOf(
            "window_mode_capabilities",
            "window_apps_list",
            "window_app_icons",
            "window_live_icon",
            "window_open_result",
            "window_topology",
            "window_notification",
            "window_badge",
            "window_drop_event",
        ).forEach { assertTrue(it, SessionUpdateKinds.isWindowModeEvent(it)) }
        listOf("connecting", "negotiated", "hud", "network_diagnostics", "display_config", "ended")
            .forEach { assertFalse(it, SessionUpdateKinds.isWindowModeEvent(it)) }
    }
}
