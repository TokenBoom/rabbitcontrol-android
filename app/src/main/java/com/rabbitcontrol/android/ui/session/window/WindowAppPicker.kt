package com.rabbitcontrol.android.ui.session.window

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.session.window.RemoteApp
import com.rabbitcontrol.android.core.session.window.WindowDisplayScheme
import com.rabbitcontrol.android.core.session.window.WindowModeState
import com.rabbitcontrol.android.ui.components.RabbitEmptyState
import com.rabbitcontrol.android.ui.components.RabbitPrimaryButton
import com.rabbitcontrol.android.ui.components.RabbitSecondaryButton
import com.rabbitcontrol.android.ui.components.RabbitTextField
import com.rabbitcontrol.android.ui.theme.LocalRabbitPalette
import com.rabbitcontrol.android.ui.theme.RabbitRadius
import com.rabbitcontrol.android.ui.theme.RabbitSpacing

/** Decodes PNG bytes once per array instance. */
@Composable
internal fun rememberIconBitmap(bytes: ByteArray?): ImageBitmap? = remember(bytes) {
    bytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() }
}

/**
 * App catalog for single-app window mode: search, physical/virtual display scheme, audio, refresh,
 * "enter full desktop", and an adaptive grid of the host's apps (open apps highlighted with a close badge).
 */
@Composable
internal fun WindowAppPicker(
    state: WindowModeState,
    deviceName: String,
    connecting: Boolean,
    onOpenApp: (RemoteApp) -> Unit,
    onCloseApp: (RemoteApp) -> Unit,
    onRefresh: () -> Unit,
    onDisplayScheme: (WindowDisplayScheme) -> Unit,
    onAudioSettings: () -> Unit,
    onEnterDesktop: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalRabbitPalette.current
    var query by rememberSaveable { mutableStateOf("") }
    val caps = state.caps
    val filtered = remember(state.apps, query) {
        val q = query.trim()
        if (q.isEmpty()) state.apps else state.apps.filter { it.name.contains(q, ignoreCase = true) || it.appId.contains(q, ignoreCase = true) }
    }
    val openIds = state.openAppIds
    Column(modifier = modifier.fillMaxSize().background(palette.canvas)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = RabbitSpacing.Lg, end = 6.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.wm_title), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = palette.text)
            if (deviceName.isNotBlank()) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    deviceName,
                    fontSize = 12.sp,
                    color = palette.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clip(RoundedCornerShape(RabbitRadius.Pill))
                        .background(palette.primarySoft)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            IconButton(onClick = onClose, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Rounded.Close, stringResource(R.string.common_close), tint = palette.muted)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = RabbitSpacing.Lg),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RabbitSecondaryButton(
                label = stringResource(R.string.wm_refresh),
                onClick = onRefresh,
                height = 38.dp,
                modifier = Modifier.weight(1f),
            )
            RabbitPrimaryButton(
                label = stringResource(R.string.wm_enter_desktop),
                onClick = onEnterDesktop,
                height = 38.dp,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .padding(horizontal = RabbitSpacing.Lg)
                .clip(RoundedCornerShape(RabbitRadius.Lg))
                .background(palette.surfaceSubtle)
                .border(1.dp, palette.line, RoundedCornerShape(RabbitRadius.Lg))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RabbitTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(R.string.wm_search_hint),
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = palette.muted, modifier = Modifier.size(18.dp)) },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (caps?.supportsVirtualDisplay == true) {
                    SchemeSegment(state.displayScheme, onDisplayScheme, Modifier.weight(1f))
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                if (caps?.supportsAppAudio == true) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(RabbitRadius.Md))
                            .background(palette.surface)
                            .border(1.dp, palette.line, RoundedCornerShape(RabbitRadius.Md))
                            .clickable(onClick = onAudioSettings)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.VolumeUp, null, tint = palette.text, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.wm_audio_settings), fontSize = 13.sp, color = palette.text)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        val error = state.error
        if (error != null) {
            Text(
                error,
                fontSize = 13.sp,
                color = palette.danger,
                modifier = Modifier
                    .padding(horizontal = RabbitSpacing.Lg)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(RabbitRadius.Md))
                    .background(palette.dangerSoft)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
            Spacer(modifier = Modifier.height(8.dp))
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                !state.nativeSupported -> RabbitEmptyState(
                    icon = Icons.Rounded.Apps,
                    title = stringResource(R.string.wm_native_missing_title),
                    description = stringResource(R.string.wm_native_missing_desc),
                    modifier = Modifier.align(Alignment.Center),
                )
                connecting || (caps == null && !state.capsTimedOut) || (state.appsLoading && state.apps.isEmpty()) -> Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(color = palette.primary, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        stringResource(if (connecting) R.string.detail_connecting else R.string.wm_loading_apps),
                        fontSize = 13.sp,
                        color = palette.muted,
                    )
                }
                caps == null || !caps.supportsWindowMode -> RabbitEmptyState(
                    icon = Icons.Rounded.Apps,
                    title = stringResource(R.string.wm_unsupported_title),
                    description = stringResource(R.string.wm_unsupported_desc),
                    actionLabel = stringResource(R.string.wm_enter_desktop),
                    onAction = onEnterDesktop,
                    modifier = Modifier.align(Alignment.Center),
                )
                filtered.isEmpty() -> RabbitEmptyState(
                    icon = Icons.Rounded.Search,
                    title = stringResource(R.string.wm_no_apps),
                    description = stringResource(R.string.wm_no_apps_desc),
                    modifier = Modifier.align(Alignment.Center),
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 104.dp),
                    contentPadding = PaddingValues(start = RabbitSpacing.Lg, end = RabbitSpacing.Lg, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(filtered, key = { it.appId }) { app ->
                        AppCard(
                            app = app,
                            icon = state.icons[app.appId],
                            open = app.appId in openIds,
                            opening = app.appId in state.openingApps,
                            badge = state.badges[app.appId],
                            onClick = { onOpenApp(app) },
                            onClose = { onCloseApp(app) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SchemeSegment(
    scheme: WindowDisplayScheme,
    onChange: (WindowDisplayScheme) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalRabbitPalette.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(RabbitRadius.Md))
            .background(palette.field)
            .border(1.dp, palette.line, RoundedCornerShape(RabbitRadius.Md))
            .padding(3.dp),
    ) {
        listOf(
            WindowDisplayScheme.PhysicalScreen to R.string.wm_scheme_physical,
            WindowDisplayScheme.VirtualDisplay to R.string.wm_scheme_virtual,
        ).forEach { (value, label) ->
            val selected = value == scheme
            Text(
                stringResource(label),
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) palette.primaryText else palette.muted,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(RabbitRadius.Sm))
                    .background(if (selected) palette.surface else Color.Transparent)
                    .clickable(enabled = !selected) { onChange(value) }
                    .padding(vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun AppCard(
    app: RemoteApp,
    icon: ByteArray?,
    open: Boolean,
    opening: Boolean,
    badge: String?,
    onClick: () -> Unit,
    onClose: () -> Unit,
) {
    val palette = LocalRabbitPalette.current
    val shape = RoundedCornerShape(RabbitRadius.Lg)
    Box {
        Surface(
            shape = shape,
            color = if (open) palette.primarySoft else palette.surface,
            border = BorderStroke(1.dp, if (open) palette.primary else palette.line),
            modifier = Modifier.fillMaxWidth().clip(shape).clickable(enabled = !opening, onClick = onClick),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AppIcon(icon, Modifier.size(44.dp))
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    app.name,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (opening) {
                        CircularProgressIndicator(color = palette.primary, strokeWidth = 1.5.dp, modifier = Modifier.size(10.dp))
                    } else {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (app.isRunning || open) palette.success else palette.lineStrong),
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        when {
                            opening -> stringResource(R.string.wm_opening)
                            open -> stringResource(R.string.wm_sharing)
                            app.windowCount > 0 -> stringResource(R.string.wm_window_count, app.windowCount)
                            app.isRunning -> stringResource(R.string.wm_running)
                            else -> stringResource(R.string.wm_not_running)
                        },
                        fontSize = 11.sp,
                        color = palette.muted,
                        maxLines = 1,
                    )
                }
            }
        }
        if (badge != null) {
            Text(
                badge,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(RabbitRadius.Pill))
                    .background(palette.danger)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
        if (open) {
            IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).size(32.dp)) {
                Icon(
                    Icons.Rounded.Close,
                    stringResource(R.string.wm_stop_sharing),
                    tint = palette.muted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
internal fun AppIcon(bytes: ByteArray?, modifier: Modifier = Modifier) {
    val palette = LocalRabbitPalette.current
    val bitmap = rememberIconBitmap(bytes)
    if (bitmap != null) {
        Image(bitmap = bitmap, contentDescription = null, modifier = modifier)
    } else {
        Box(
            modifier = modifier.clip(RoundedCornerShape(10.dp)).background(palette.primarySoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Apps, null, tint = palette.primaryText, modifier = Modifier.fillMaxSize().padding(10.dp))
        }
    }
}
