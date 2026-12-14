package com.rabbitcontrol.android.ui.session

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.nativebridge.DisplayConfigModel
import com.rabbitcontrol.android.core.nativebridge.HudSnapshotModel
import com.rabbitcontrol.android.core.nativebridge.NegotiatedStreamInfo
import com.rabbitcontrol.android.core.session.NetworkDiagnosticsFormatter
import com.rabbitcontrol.android.core.session.NetworkDiagnosticsModel
import com.rabbitcontrol.android.ui.theme.SessionPalette
import kotlin.math.roundToInt

/** Network quality bucket shared by the HUD badge colour and the popup header. */
internal enum class LinkQuality { Unknown, Good, Fair, Poor }

internal fun linkQuality(rttMs: Double?, lossPct: Double): LinkQuality = when {
    rttMs == null -> LinkQuality.Unknown
    rttMs >= 150 || lossPct >= 5 -> LinkQuality.Poor
    rttMs >= 60 || lossPct >= 1 -> LinkQuality.Fair
    else -> LinkQuality.Good
}

internal fun LinkQuality.color(): Color = when (this) {
    LinkQuality.Unknown -> SessionPalette.muted
    LinkQuality.Good -> SessionPalette.success
    LinkQuality.Fair -> SessionPalette.warning
    LinkQuality.Poor -> SessionPalette.dangerText
}

/** `640 kbps` / `8.4 Mbps`; `--` before the first HUD sample. */
internal fun formatBandwidth(kbps: Double): String = when {
    !kbps.isFinite() || kbps <= 0 -> "--"
    kbps >= 1000 -> String.format("%.1f Mbps", kbps / 1000)
    else -> "${kbps.roundToInt()} kbps"
}

/**
 * Connection details anchored under the HUD badge: latency header with quality, a 2×2 live metrics
 * grid, then connection (IPs, NAT, direct path) and video (resolution, decode, encode) sections.
 */
@Composable
internal fun ConnectionDetailsPopup(
    anchorHeight: Dp,
    hud: HudSnapshotModel,
    transport: String,
    negotiated: NegotiatedStreamInfo?,
    displayConfig: DisplayConfigModel?,
    networkDiagnostics: NetworkDiagnosticsModel?,
    codecAndDecode: String,
    onOpenQualitySettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.78f).dp
    val rtt = hud.rttMs?.takeIf { it.isFinite() && it >= 0 }
    val quality = linkQuality(rtt, hud.lossPct)
    val shape = RoundedCornerShape(16.dp)
    Popup(
        alignment = Alignment.TopEnd,
        offset = IntOffset(0, with(density) { (anchorHeight + 6.dp).roundToPx() }),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Surface(
            shape = shape,
            color = SessionPalette.chromeElevated,
            shadowElevation = 12.dp,
            modifier = Modifier
                .width(300.dp)
                .heightIn(max = maxHeight)
                .border(1.dp, SessionPalette.borderSubtle, shape),
        ) {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Header(rtt = rtt, quality = quality, transport = transport, encrypted = negotiated?.mtlsActive == true, onDismiss = onDismiss)
                MetricsGrid(hud)
                Section(stringResource(R.string.net_detail_section_connection)) {
                    negotiated?.remoteIp?.let { DetailRow(stringResource(R.string.net_detail_peer_ip), it, mono = true) }
                    negotiated?.localIp?.let { DetailRow(stringResource(R.string.net_detail_local_ip), it, mono = true) }
                    networkDiagnostics?.let { diag ->
                        DetailRow(
                            stringResource(R.string.net_detail_self_nat),
                            NetworkDiagnosticsFormatter.natSummary(diag.selfNatType, diag.selfNatPortDelta, diag.selfNatFiltering),
                        )
                        DetailRow(
                            stringResource(R.string.net_detail_peer_nat),
                            NetworkDiagnosticsFormatter.natSummary(diag.peerNatType, diag.peerNatPortDelta, diag.peerNatFiltering),
                        )
                        val direct = NetworkDiagnosticsFormatter.directSummary(diag)
                        DetailRow(stringResource(R.string.net_detail_direct), direct.text)
                        if (direct.detail.isNotBlank() && direct.detail != direct.text) {
                            Text(
                                direct.detail,
                                color = SessionPalette.muted,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp, bottom = 4.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(SessionPalette.surface)
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
                Section(stringResource(R.string.net_detail_section_media)) {
                    hud.effectiveResolutionLabel.takeIf { it.isNotBlank() }?.let {
                        DetailRow(stringResource(R.string.net_detail_resolution), it, mono = true)
                    }
                    if (codecAndDecode.isNotBlank()) DetailRow(stringResource(R.string.net_detail_codec), codecAndDecode)
                    val encoder = listOfNotNull(
                        displayConfig?.encoderHardware?.let { stringResource(if (it) R.string.session_hw_encode else R.string.session_sw_encode) },
                        displayConfig?.captureBackend?.takeIf { it.isNotBlank() },
                    ).joinToString(" · ")
                    if (encoder.isNotBlank()) DetailRow(stringResource(R.string.net_detail_encoder), encoder)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(SessionPalette.surface)
                        .clickable {
                            onDismiss()
                            onOpenQualitySettings()
                        }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.net_detail_quality_settings),
                        color = SessionPalette.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = SessionPalette.muted, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun Header(rtt: Double?, quality: LinkQuality, transport: String, encrypted: Boolean, onDismiss: () -> Unit) {
    val qualityLabel = stringResource(
        when (quality) {
            LinkQuality.Unknown -> R.string.net_quality_unknown
            LinkQuality.Good -> R.string.net_quality_good
            LinkQuality.Fair -> R.string.net_quality_fair
            LinkQuality.Poor -> R.string.net_quality_poor
        },
    )
    Column(modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SignalBars(quality)
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.net_detail_latency), color = SessionPalette.muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(
                qualityLabel,
                color = quality.color(),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(quality.color().copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Close, stringResource(R.string.common_close), tint = SessionPalette.muted, modifier = Modifier.size(18.dp))
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                rtt?.roundToInt()?.toString() ?: "--",
                color = SessionPalette.text,
                fontSize = 30.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text("ms", color = SessionPalette.muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 5.dp))
        }
        if (transport.isNotBlank() || encrypted) {
            Spacer(modifier = Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (transport.isNotBlank()) {
                    Text(transport, color = SessionPalette.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (encrypted) {
                    if (transport.isNotBlank()) Spacer(modifier = Modifier.width(8.dp))
                    Icon(Icons.Rounded.Lock, null, tint = SessionPalette.success, modifier = Modifier.size(12.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(stringResource(R.string.net_detail_encrypted), color = SessionPalette.success, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun SignalBars(quality: LinkQuality) {
    val lit = when (quality) {
        LinkQuality.Unknown -> 0
        LinkQuality.Poor -> 1
        LinkQuality.Fair -> 2
        LinkQuality.Good -> 3
    }
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        listOf(6.dp, 9.dp, 12.dp).forEachIndexed { i, h ->
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(h)
                    .clip(RoundedCornerShape(1.dp))
                    .background(if (i < lit) quality.color() else SessionPalette.border),
            )
        }
    }
}

@Composable
private fun MetricsGrid(hud: HudSnapshotModel) {
    val frame = hud.frameMs?.takeIf { it.isFinite() && it >= 0 }
    val cells = listOf(
        stringResource(R.string.net_detail_frame_delay) to (frame?.let { "${it.roundToInt()} ms" } ?: "--"),
        stringResource(R.string.net_detail_fps) to "${hud.fps.roundToInt()}",
        stringResource(R.string.net_detail_bandwidth) to formatBandwidth(hud.bitrateKbps),
        stringResource(R.string.net_detail_loss) to String.format("%.1f%%", hud.lossPct.coerceAtLeast(0.0)),
    )
    Column(
        modifier = Modifier.padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        cells.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (label, value) ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(SessionPalette.surface)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Text(label, color = SessionPalette.muted, fontSize = 11.sp, maxLines = 1)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            value,
                            color = SessionPalette.text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)) {
        Text(title, color = SessionPalette.muted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Spacer(modifier = Modifier.height(4.dp))
        HorizontalDivider(color = SessionPalette.border, thickness = 1.dp)
        Spacer(modifier = Modifier.height(2.dp))
        content()
    }
}

@Composable
private fun DetailRow(label: String, value: String, mono: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, color = SessionPalette.muted, fontSize = 12.sp, modifier = Modifier.width(84.dp))
        Text(
            value,
            color = SessionPalette.text,
            fontSize = 12.sp,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}
