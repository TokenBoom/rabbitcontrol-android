package com.rabbitcontrol.android.ui.session.window

import android.content.SharedPreferences
import com.rabbitcontrol.android.core.session.window.RemoteApp
import org.json.JSONArray

internal data class AppShelf(
    val pinned: List<String> = emptyList(),
    val recent: List<String> = emptyList(),
) {
    fun opened(id: String) = copy(recent = (listOf(id) + (recent - id)).take(12))

    fun toggle(id: String) = copy(pinned = if (id in pinned) pinned - id else pinned + id)

    fun shortcuts(apps: List<RemoteApp>): List<RemoteApp> {
        val installed = apps.associateBy { it.appId }
        return (pinned + recent).distinct().mapNotNull(installed::get)
    }

    fun save(prefs: SharedPreferences, deviceId: String) {
        if (deviceId.isBlank()) return
        prefs.edit().putString("pins:$deviceId", JSONArray(pinned).toString())
            .putString("recent:$deviceId", JSONArray(recent).toString()).apply()
    }

    companion object {
        fun load(prefs: SharedPreferences, deviceId: String): AppShelf {
            fun ids(key: String) = runCatching {
                val rows = JSONArray(prefs.getString("$key:$deviceId", "[]") ?: "[]")
                List(rows.length()) { rows.getString(it) }
            }.getOrDefault(emptyList())
            return AppShelf(ids("pins"), ids("recent"))
        }
    }
}
