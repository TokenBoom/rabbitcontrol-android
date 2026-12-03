package com.rabbitcontrol.android.ui.screens.tools

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.data.InteractionPrefs
import com.rabbitcontrol.android.core.data.TerminalFontChoice
import com.rabbitcontrol.android.ui.components.RabbitDialog
import com.rabbitcontrol.android.ui.components.RabbitTextField
import com.rabbitcontrol.android.ui.theme.LocalRabbitPalette

@Composable
internal fun TerminalFontDialog(
    prefs: InteractionPrefs,
    fontFamily: FontFamily,
    state: TerminalFontSettingsState,
    remoteAvailable: Boolean,
    onLoadLocal: () -> Unit,
    onLoadRemote: () -> Unit,
    onSelectLocal: (TerminalFontChoice?) -> Unit,
    onSelectRemote: (TerminalFontChoice) -> Unit,
    onAdjustSize: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var remote by rememberSaveable { mutableStateOf(false) }
    var monospaceOnly by rememberSaveable { mutableStateOf(true) }
    var query by rememberSaveable { mutableStateOf("") }
    val palette = LocalRabbitPalette.current

    LaunchedEffect(remote, remoteAvailable) {
        if (!remote) onLoadLocal() else if (remoteAvailable) onLoadRemote()
    }

    RabbitDialog(
        title = stringResource(R.string.term_font_title),
        onDismissRequest = onDismiss,
        confirmLabel = stringResource(R.string.common_done),
        onConfirm = onDismiss,
    ) {
        Text(
            prefs.terminalFontName.ifBlank { stringResource(R.string.term_font_default) },
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "0O 1l  ┌─┐  $ ls -la",
            modifier = Modifier.padding(vertical = 6.dp),
            fontFamily = fontFamily,
            fontSize = prefs.terminalFontSizeSp.sp,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.term_font_size, prefs.terminalFontSizeSp))
            Row {
                TextButton(onClick = { onAdjustSize(-1) }, enabled = prefs.terminalFontSizeSp > 10) {
                    Text("A−")
                }
                TextButton(onClick = { onAdjustSize(1) }, enabled = prefs.terminalFontSizeSp < 20) {
                    Text("A+")
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !remote, onClick = { remote = false }, label = {
                Text(stringResource(R.string.term_font_local))
            })
            FilterChip(selected = remote, onClick = { remote = true }, label = {
                Text(stringResource(R.string.term_font_remote))
            })
        }
        RabbitTextField(query, { query = it }, stringResource(R.string.term_font_search), Modifier.fillMaxWidth())
        FilterChip(selected = monospaceOnly, onClick = { monospaceOnly = !monospaceOnly }, label = {
            Text(stringResource(R.string.term_font_monospace))
        })

        if (remote && !remoteAvailable) {
            Text(stringResource(R.string.term_font_remote_connect), color = palette.muted)
            return@RabbitDialog
        }

        if (remote && state.remoteError) {
            Text(stringResource(R.string.term_font_remote_error), color = palette.danger)
            TextButton(onClick = onLoadRemote) { Text(stringResource(R.string.common_refresh)) }
        }
        val fonts = if (remote) state.remoteFonts else state.localFonts
        when {
            state.fetchingFontId != null && remote ->
                Text(stringResource(R.string.term_font_downloading), color = palette.muted)
            (remote && state.remoteLoading) || (fonts == null && (!remote || !state.remoteError)) ->
                Text(stringResource(R.string.term_font_loading), color = palette.muted)
        }

        val matches = fonts.orEmpty().filter {
            (!monospaceOnly || it.monospace) && it.family.contains(query.trim(), ignoreCase = true)
        }
        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp)) {
            if (!remote) {
                item {
                    FontChoiceRow(
                        stringResource(R.string.term_font_default),
                        selected = prefs.terminalFontId.isEmpty(),
                        onClick = { onSelectLocal(null) },
                    )
                }
            }
            items(matches, key = { it.id }) { font ->
                FontChoiceRow(
                    name = font.family,
                    selected = if (remote) {
                        prefs.terminalFontId.startsWith("remote:") && prefs.terminalFontName == font.family
                    } else {
                        prefs.terminalFontId == font.id
                    },
                    enabled = !remote || state.fetchingFontId == null,
                    onClick = { if (remote) onSelectRemote(font) else onSelectLocal(font) },
                )
            }
            if (fonts != null && matches.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.term_font_empty),
                        color = palette.muted,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FontChoiceRow(
    name: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val palette = LocalRabbitPalette.current
    Box(
        modifier = Modifier.fillMaxWidth().selectable(selected = selected, enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
    ) {
        Text(
            text = name,
            color = if (selected) palette.primaryText else palette.text,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
