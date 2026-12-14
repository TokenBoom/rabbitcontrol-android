package com.rabbitcontrol.android.ui.session.window

import com.rabbitcontrol.android.core.session.window.RemoteApp
import org.junit.Assert.assertEquals
import org.junit.Test

class AppShelfTest {
    @Test fun pinAndRecentAreOrderedUniqueAndLimitedToInstalledApps() {
        val shelf = AppShelf().opened("old").opened("a").opened("b").opened("a")
            .toggle("c").toggle("b")
        val apps = listOf("a", "b", "c").map { RemoteApp(it, it, true, 1, "", null) }
        assertEquals(listOf("c", "b", "a"), shelf.shortcuts(apps).map { it.appId })
        assertEquals(listOf("c", "a", "b"), shelf.toggle("b").shortcuts(apps).map { it.appId })
    }
}
