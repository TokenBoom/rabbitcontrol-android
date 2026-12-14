package com.rabbitcontrol.android.ui.session.window

import android.graphics.BitmapFactory
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.session.window.*
import com.rabbitcontrol.android.ui.components.RabbitEmptyState
import com.rabbitcontrol.android.ui.theme.LocalRabbitPalette
import com.rabbitcontrol.android.ui.theme.RabbitRadius
import com.rabbitcontrol.android.ui.theme.SessionPalette as P

/** Decodes PNG bytes once per array instance. */
@Composable
internal fun rememberIconBitmap(bytes: ByteArray?): ImageBitmap? = remember(bytes) {
    bytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() }
}

private enum class AppFilter(val title: Int) {
    All(R.string.wm_all), Running(R.string.wm_running), Shared(R.string.wm_sharing)
}

@Composable
internal fun WindowAppPicker(
    state: WindowModeState,
    deviceName: String,
    connecting: Boolean,
    shelf: AppShelf,
    onPin: (String) -> Unit,
    onOpenApp: (RemoteApp) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onSettings: () -> Unit,
    onEnterDesktop: () -> Unit,
    onClose: () -> Unit,
    canOpen: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalRabbitPalette.current
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(AppFilter.All) }
    val focus = LocalFocusManager.current
    val caps = state.caps
    val openIds = state.openAppIds
    val shortcuts = remember(shelf, state.apps) { shelf.shortcuts(state.apps) }
    val filtered = remember(state.apps, openIds, query, filter) {
        val q = query.trim()
        state.apps.filter {
            val matches = it.name.contains(q, true) || it.appId.contains(q, true)
            matches && when (filter) {
                AppFilter.All -> true
                AppFilter.Running -> it.isRunning || it.appId in openIds
                AppFilter.Shared -> it.appId in openIds
            }
        }
    }
    BoxWithConstraints(modifier.fillMaxSize().background(P.chrome)) {
        val wide = maxWidth >= 620.dp
        val compactSearch = wide && maxHeight < 200.dp && filter == AppFilter.All
        val columns = if (wide) (maxWidth.value / 95).toInt().coerceIn(7, 9) else 4
        val cellWidth = (maxWidth - 24.dp) / columns
        val search: @Composable (Modifier) -> Unit = { mod ->
            Row(mod.height(39.dp).clip(RoundedCornerShape(12.dp)).background(P.surface)
                .padding(start = 10.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Search, null, Modifier.size(19.dp), tint = P.muted)
                BasicTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    textStyle = TextStyle(fontSize = 14.sp, color = P.text),
                    cursorBrush = SolidColor(P.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    modifier = Modifier.weight(1f).padding(horizontal = 7.dp, vertical = 7.dp),
                    decorationBox = { inner ->
                        Box {
                            if (query.isEmpty()) Text(stringResource(R.string.wm_search),
                                fontSize = 14.sp, color = P.muted, maxLines = 1)
                            inner()
                        }
                    },
                )
                if (query.isNotEmpty()) IconButton({ query = "" }, Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.common_close), Modifier.size(18.dp), tint = P.muted)
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(end = 12.dp).height(56.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose, Modifier.size(44.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.common_close), tint = P.text)
                }
                Column(if (wide) Modifier.widthIn(max = 140.dp).padding(end = 14.dp) else Modifier.weight(1f)) {
                    Text(stringResource(R.string.wm_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                        color = P.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (deviceName.isNotBlank()) Text(deviceName, fontSize = 11.sp, color = P.muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (wide) search(Modifier.weight(1f))
                IconButton(onRefresh, Modifier.size(44.dp), enabled = !connecting) {
                    if (state.appsLoading) CircularProgressIndicator(Modifier.size(18.dp), color = P.accent, strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Refresh, stringResource(R.string.wm_refresh), tint = P.text)
                }
                if (caps?.supportsVirtualDisplay == true || caps?.supportsAppAudio == true) {
                    Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onSettings)
                        .height(42.dp).padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Tune, stringResource(R.string.wm_settings), Modifier.size(20.dp), tint = P.text)
                        if (caps.supportsVirtualDisplay == true) Text(
                            stringResource(if (state.displayScheme == WindowDisplayScheme.PhysicalScreen)
                                R.string.wm_scheme_physical else R.string.wm_scheme_virtual),
                            Modifier.padding(start = 5.dp), color = P.text, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.width(5.dp))
                Row(Modifier.clip(RoundedCornerShape(11.dp)).background(palette.primarySoft)
                    .clickable(onClick = onEnterDesktop).height(37.dp).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.DesktopMac, stringResource(R.string.wm_enter_desktop), Modifier.size(17.dp), tint = P.accentText)
                    Text(stringResource(R.string.wm_desktop), Modifier.padding(start = 5.dp), color = P.accentText, fontSize = 13.sp)
                }
            }
            if (!wide) search(Modifier.padding(horizontal = 12.dp).fillMaxWidth())
            state.error?.let { error ->
                Row(Modifier.fillMaxWidth().background(P.dangerSoft).padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(error, Modifier.weight(1f), fontSize = 13.sp, color = P.dangerText, maxLines = 2)
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.wm_retry), color = P.text) }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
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
                    else -> {
                        val grid = rememberLazyGridState()
                        LaunchedEffect(query, filter) { grid.scrollToItem(0) }
                        val card: @Composable (RemoteApp, Modifier) -> Unit = { app, mod ->
                            AppTile(app, state, app.appId in shelf.pinned, app.appId in openIds,
                                canOpen = canOpen, onOpen = { focus.clearFocus(); onOpenApp(app) },
                                onPin = { onPin(app.appId) }, modifier = mod)
                        }
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns), state = grid,
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 18.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            if (!compactSearch && query.isBlank() && filter == AppFilter.All && shortcuts.isNotEmpty()) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Column {
                                        Text(stringResource(R.string.wm_pinned), Modifier.padding(start = 4.dp, top = 5.dp),
                                            color = P.muted, fontSize = 12.sp)
                                        LazyRow { items(shortcuts, key = { it.appId }) { card(it, Modifier.width(cellWidth)) } }
                                        HorizontalDivider(color = P.border)
                                    }
                                }
                            }
                            if (!compactSearch) item(span = { GridItemSpan(maxLineSpan) }) {
                                Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
                                    AppFilter.entries.forEach { option ->
                                        val selected = filter == option
                                        Text(stringResource(option.title), fontSize = 13.sp,
                                            color = if (selected) P.accentText else P.muted,
                                            modifier = Modifier.clip(RoundedCornerShape(10.dp))
                                                .background(if (selected) palette.primarySoft else Color.Transparent)
                                                .clickable { filter = option }.padding(horizontal = 11.dp, vertical = 6.dp))
                                    }
                                    Spacer(Modifier.weight(1f))
                                    if (wide && query.isBlank()) Text(stringResource(R.string.wm_recent_hint),
                                        color = P.muted, fontSize = 12.sp)
                                }
                            }
                            if (filtered.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                                RabbitEmptyState(icon = Icons.Rounded.Search, title = stringResource(R.string.wm_no_apps),
                                    description = stringResource(R.string.wm_no_apps_desc))
                            }
                            items(filtered, key = { it.appId }) { card(it, Modifier.fillMaxWidth()) }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppTile(
    app: RemoteApp, state: WindowModeState, pinned: Boolean, shared: Boolean,
    canOpen: Boolean, onOpen: () -> Unit, onPin: () -> Unit, modifier: Modifier,
) {
    val busy = app.appId in state.openingApps
    val badge = state.badges[app.appId]
    val status = when {
        busy -> stringResource(R.string.wm_opening)
        shared -> stringResource(R.string.wm_sharing)
        app.windowCount > 0 -> stringResource(R.string.wm_window_count, app.windowCount)
        app.isRunning -> stringResource(R.string.wm_running)
        else -> stringResource(R.string.wm_not_running)
    }
    Column(modifier.clip(RoundedCornerShape(14.dp)).semantics { stateDescription = status }
        .combinedClickable(enabled = canOpen && !busy, onClick = onOpen, onLongClick = onPin,
            onLongClickLabel = stringResource(R.string.wm_pin_action))
        .padding(horizontal = 3.dp, vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            AppIcon(state.icons[app.appId], Modifier.size(44.dp))
            if (busy) CircularProgressIndicator(Modifier.size(48.dp), color = P.accent, strokeWidth = 2.dp)
            if (pinned) Icon(Icons.Rounded.PushPin, null, Modifier.align(Alignment.TopStart)
                .offset(x = (-6).dp).background(P.chrome, CircleShape).padding(2.dp).size(12.dp), tint = P.accentText)
            if (!badge.isNullOrEmpty()) Text(badge.take(4), Modifier.align(Alignment.TopEnd)
                .offset(x = 6.dp).background(P.danger, CircleShape).padding(horizontal = 4.dp), fontSize = 10.sp, color = P.text)
            if (shared || app.isRunning) Box(Modifier.align(Alignment.BottomEnd).size(13.dp)
                .background(P.chrome, CircleShape).padding(2.dp)
                .background(if (shared) P.accent else P.success, CircleShape))
        }
        Text(if (busy) status else app.name, Modifier.padding(top = 4.dp),
            fontSize = 12.sp, color = if (shared) P.accentText else P.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun SchemeSegment(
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
