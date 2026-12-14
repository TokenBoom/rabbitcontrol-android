package com.rabbitcontrol.android.core.session.window

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

/** Host-advertised single-app window mode capabilities (`SessionUpdate::WindowModeCapabilities`). */
@Immutable
data class WindowModeCaps(
    val supportsWindowMode: Boolean = false,
    val maxWindowStreams: Int = 0,
    val supportsUnicodeText: Boolean = false,
    val supportsAppAudio: Boolean = false,
    val supportsNotifications: Boolean = false,
    val supportsFileDrop: Boolean = false,
    val supportsVirtualDisplay: Boolean? = null,
)

@Immutable
data class RemoteApp(
    val appId: String,
    val name: String,
    val isRunning: Boolean,
    val windowCount: Int,
    val iconHash: String,
    val badgeLabel: String?,
)

enum class RemoteWindowKind { Main, Secondary, Popover, Menu, Sheet }

enum class RemoteWindowState { Normal, Minimized, Suppressed, OffSpace }

enum class WindowDisplayScheme(val wire: String) {
    PhysicalScreen("physical_screen"),
    VirtualDisplay("virtual_display"),
}

enum class WindowAudioMode(val wire: String) {
    SharedAppsOnly("shared_apps_only"),
    SystemMix("system_mix"),
    Muted("muted"),
}

/** Effective content rectangle (logical points) after trimming transparent menu shadows. */
@Immutable
data class WindowContentInset(val x: Int, val y: Int, val width: Int, val height: Int)

@Immutable
data class RemoteWindow(
    val windowId: Int,
    val streamId: Int,
    val appId: String,
    val parentWindowId: Int?,
    val kind: RemoteWindowKind,
    val state: RemoteWindowState,
    val relX: Int,
    val relY: Int,
    val relW: Int,
    val relH: Int,
    val scaleFactor: Int,
    val title: String,
    val zOrder: Int,
    val resizable: Boolean,
    val isOverlayPreview: Boolean,
    val liveIconHash: String?,
    val contentInset: WindowContentInset?,
) {
    /** Popovers, menus and sheets float over their parent instead of getting their own tab. */
    val isFloating: Boolean
        get() = kind == RemoteWindowKind.Popover || kind == RemoteWindowKind.Menu ||
            kind == RemoteWindowKind.Sheet || isOverlayPreview

    val isVisible: Boolean
        get() = state == RemoteWindowState.Normal && streamId in 1..255

    /** Logical-point size of the streamed content (the video frame of this window). */
    val contentWidth: Int
        get() = contentInset?.takeIf { it.width > 0 && it.height > 0 }?.width ?: relW

    val contentHeight: Int
        get() = contentInset?.takeIf { it.width > 0 && it.height > 0 }?.height ?: relH
}

/** Position of a floating child inside its parent's content, as fractions of the parent size. */
@Immutable
data class FloatingPlacement(val left: Float, val top: Float, val width: Float, val height: Float)

@Immutable
data class WindowNotice(
    val appId: String,
    val windowId: Int?,
    val title: String,
    val subtitle: String?,
    val body: String,
    val fingerprint: String,
)

@Immutable
data class WindowDropProgress(
    /** Unsigned 64-bit transfer ID as decimal text (controller-initiated IDs set the high bit). */
    val blobId: String,
    val fileName: String,
    val transferredBytes: Long,
    val totalBytes: Long,
    val finished: Boolean = false,
    val error: String? = null,
)

/** Pure parsing of the `window_*` session update payloads (core v0.2.59+ wire format). */
internal object WindowModeParser {
    private val BLOB_ID_NUMBER = Regex("\"(blob_id|blobId)\"\\s*:\\s*(\\d+)")
    private val UNSIGNED_DECIMAL = Regex("\\d+")

    /**
     * Quotes `blob_id` / `blobId` integers before org.json parsing: window file-drop IDs are full
     * u64 values with the high bit set, which Android's org.json silently degrades to `Double`.
     */
    fun quoteBlobIds(raw: String): String =
        if (!raw.contains("blob_id") && !raw.contains("blobId")) raw
        else BLOB_ID_NUMBER.replace(raw) { "\"${it.groupValues[1]}\":\"${it.groupValues[2]}\"" }

    /** Reads a transfer ID kept exact by [quoteBlobIds]; null when absent or not an unsigned integer. */
    fun blobId(o: JSONObject, key: String): String? =
        o.opt(key)?.toString()?.takeIf { UNSIGNED_DECIMAL.matches(it) }

    fun caps(data: JSONObject) = WindowModeCaps(
        supportsWindowMode = data.optBoolean("supports_window_mode", false),
        maxWindowStreams = data.optInt("max_window_streams", 0).coerceIn(0, 255),
        supportsUnicodeText = data.optBoolean("supports_unicode_text_input", false),
        supportsAppAudio = data.optBoolean("supports_app_audio", false),
        supportsNotifications = data.optBoolean("supports_window_notifications", false),
        supportsFileDrop = data.optBoolean("supports_window_file_drop", false),
        supportsVirtualDisplay = if (data.has("supports_window_virtual_display") && !data.isNull("supports_window_virtual_display")) {
            data.optBoolean("supports_window_virtual_display")
        } else {
            null
        },
    )

    fun apps(arr: JSONArray?): List<RemoteApp> = arr.objects().mapNotNull { o ->
        val id = o.optString("app_id").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        RemoteApp(
            appId = id,
            name = o.optString("name").trim().ifEmpty { id },
            isRunning = o.optBoolean("is_running", false),
            windowCount = o.optInt("window_count", 0).coerceAtLeast(0),
            iconHash = o.optString("icon_hash").trim(),
            badgeLabel = o.optNullableString("badge_label"),
        )
    }

    fun windows(arr: JSONArray?): List<RemoteWindow> = arr.objects().mapNotNull(::window)

    fun window(o: JSONObject): RemoteWindow? {
        val id = o.optLong("window_id", 0L).toInt().takeIf { it != 0 } ?: return null
        val inset = o.optJSONObject("content_inset")?.let {
            WindowContentInset(it.optInt("x"), it.optInt("y"), it.optInt("width"), it.optInt("height"))
        }
        return RemoteWindow(
            windowId = id,
            streamId = o.optInt("stream_id", 0).coerceIn(0, 255),
            appId = o.optString("app_id"),
            parentWindowId = if (o.has("parent_window_id") && !o.isNull("parent_window_id")) o.optLong("parent_window_id").toInt() else null,
            kind = when (o.optString("kind")) {
                "secondary" -> RemoteWindowKind.Secondary
                "popover" -> RemoteWindowKind.Popover
                "menu" -> RemoteWindowKind.Menu
                "sheet" -> RemoteWindowKind.Sheet
                else -> RemoteWindowKind.Main
            },
            state = when (o.optString("state")) {
                "minimized" -> RemoteWindowState.Minimized
                "suppressed" -> RemoteWindowState.Suppressed
                "off_space" -> RemoteWindowState.OffSpace
                else -> RemoteWindowState.Normal
            },
            relX = o.optInt("rel_x", 0),
            relY = o.optInt("rel_y", 0),
            relW = o.optInt("rel_w", 0).coerceAtLeast(0),
            relH = o.optInt("rel_h", 0).coerceAtLeast(0),
            scaleFactor = o.optInt("scale_factor", 100).takeIf { it > 0 } ?: 100,
            title = o.optString("title"),
            zOrder = o.optInt("z_order", 0),
            resizable = o.optBoolean("resizable", false),
            isOverlayPreview = o.optBoolean("is_overlay_preview", false),
            liveIconHash = o.optNullableString("live_icon_hash"),
            contentInset = inset,
        )
    }

    fun notice(data: JSONObject) = WindowNotice(
        appId = data.optString("app_id"),
        windowId = if (data.has("window_id") && !data.isNull("window_id")) data.optLong("window_id").toInt() else null,
        title = data.optString("title"),
        subtitle = data.optNullableString("subtitle"),
        body = data.optString("body"),
        fingerprint = data.optString("fingerprint"),
    )

    /**
     * Places a floating child relative to its parent's content area. `rel_x/rel_y` are logical-point
     * offsets from the parent's video top-left; a child `content_inset` shifts and resizes the frame.
     */
    fun placement(child: RemoteWindow, parent: RemoteWindow): FloatingPlacement? {
        val pw = parent.contentWidth.takeIf { it > 0 } ?: return null
        val ph = parent.contentHeight.takeIf { it > 0 } ?: return null
        val inset = child.contentInset?.takeIf { it.width > 0 && it.height > 0 }
        val x = child.relX + (inset?.x ?: 0)
        val y = child.relY + (inset?.y ?: 0)
        val w = (inset?.width ?: child.relW).takeIf { it > 0 } ?: return null
        val h = (inset?.height ?: child.relH).takeIf { it > 0 } ?: return null
        val fw = (w.toFloat() / pw).coerceAtMost(1f)
        val fh = (h.toFloat() / ph).coerceAtMost(1f)
        return FloatingPlacement(
            left = (x.toFloat() / pw).coerceIn(0f, 1f - fw),
            top = (y.toFloat() / ph).coerceIn(0f, 1f - fh),
            width = fw,
            height = fh,
        )
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun JSONObject.optNullableString(key: String): String? =
        (opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() }
}
