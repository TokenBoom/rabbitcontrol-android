package com.rabbitcontrol.android.core.nativebridge

import androidx.compose.runtime.Immutable
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.i18n.AppStrings
import org.json.JSONArray
import org.json.JSONObject
import java.text.Collator
import java.util.Locale

@Immutable
data class ServerConfigModel(
    val address: String,
    val fingerprint: String,
    val caPem: String,
    val name: String = "",
    val allowRegistration: Boolean = true,
    val authPubkeyHex: String = "",
    val apiPort: Int = DEFAULT_API_PORT,
    val signalPort: Int = DEFAULT_SIGNAL_PORT,
    val relayPort: Int = DEFAULT_RELAY_PORT,
) {
    val id: String
        get() = "${address.trim().lowercase()}|${fingerprint.trim().lowercase()}"
    val displayName: String
        get() = name.ifBlank { address }
    val hasCustomPorts: Boolean
        get() = apiPort != DEFAULT_API_PORT || signalPort != DEFAULT_SIGNAL_PORT || relayPort != DEFAULT_RELAY_PORT

    fun customPortsSummary(): String? {
        if (!hasCustomPorts) return null
        val parts = buildList {
            if (apiPort != DEFAULT_API_PORT) add("API $apiPort")
            if (signalPort != DEFAULT_SIGNAL_PORT) {
                add(AppStrings.get(R.string.port_summary_signal, "信令 $signalPort", signalPort))
            }
            if (relayPort != DEFAULT_RELAY_PORT) {
                add(AppStrings.get(R.string.port_summary_relay, "中继 $relayPort", relayPort))
            }
        }
        return parts.joinToString(" · ")
    }

    companion object {
        const val DEFAULT_API_PORT = 21118
        const val DEFAULT_SIGNAL_PORT = 21116
        const val DEFAULT_RELAY_PORT = 21117
    }
}

@Immutable
data class UserProfile(
    val id: String,
    val email: String,
    val name: String,
    val needsPassword: Boolean,
)

@Immutable
data class RemoteDevice(
    val id: String,
    val name: String,
    val os: String,
    val online: Boolean,
    val busy: Boolean,
    val disabled: Boolean,
    val allowRemoteAssist: Boolean = false,
    val allowRemoteControl: Boolean = true,
    val wolCapable: Boolean = false,
    val activeControllerIds: List<String> = emptyList(),
) {
    // A session can still be marked busy after the host goes offline.
    val canRemoteControl: Boolean
        get() = online && !disabled && allowRemoteControl

    val canWakeOnLan: Boolean
        get() = !online && !disabled && wolCapable
}

private val deviceNameCollator: Collator = Collator.getInstance(Locale.CHINA).apply { strength = Collator.SECONDARY }

/**
 * Stable display order for the device list (the server returns devices in arbitrary order):
 * by name with locale-aware collation (pinyin for Chinese, case-insensitive), then by device ID.
 */
fun List<RemoteDevice>.sortedForDisplay(): List<RemoteDevice> =
    sortedWith(compareBy<RemoteDevice, String>(deviceNameCollator) { it.name.trim() }.thenBy { it.id })

@Immutable
data class ToolPermissionsModel(
    val allowFileTransfer: Boolean = true,
    val allowTerminal: Boolean = true,
    val allowPortMap: Boolean = true,
)

@Immutable
data class SignalStatusSnapshot(
    val enabled: Boolean = false,
    val state: String = "disabled",
    val deviceId: String? = null,
    val deviceIdFormatted: String? = null,
    val lastError: String? = null,
)

@Immutable
data class DisplayPresetModel(
    val width: Int,
    val height: Int,
    val label: String,
    val isNative: Boolean,
    val isHidpi: Boolean,
)

@Immutable
data class HudSnapshotModel(
    val elapsed: String = "00:00:00",
    val transport: String = "",
    val fps: Double = 0.0,
    val bitrateKbps: Double = 0.0,
    val rttMs: Double? = null,
    val frameMs: Double? = null,
    val lossPct: Double = 0.0,
    val resolution: String = "",
    val displayWidth: Int = 0,
    val displayHeight: Int = 0,
    val displayHidpi: Boolean = false,
    val resolutionLabel: String = "",
) {
    val effectiveResolutionLabel: String
        get() = resolutionLabel.ifBlank { resolution }
}

@Immutable
data class MediaDiagnosticsModel(
    val streamCodec: String = "",
    val codecName: String = "",
    val hardware: Boolean = false,
    val lowLatency: Boolean = false,
    val decodedFrames: Long = 0L,
    val renderedFrames: Long = 0L,
    val droppedFrames: Long = 0L,
    val surfaceAttached: Boolean = false,
    val inputDequeueRetries: Long = 0L,
    val inputDequeueTimeouts: Long = 0L,
    val inputDequeueErrors: Long = 0L,
    val inputBufferTooSmall: Long = 0L,
    val needKeyframeReturns: Long = 0L,
    val inputDequeueMaxUs: Long = 0L,
    val decodeMaxUs: Long = 0L,
) {
    companion object {
        fun fromJson(json: JSONObject): MediaDiagnosticsModel =
            MediaDiagnosticsModel(
                streamCodec = json.optString("streamCodec"),
                codecName = json.optString("codecName"),
                hardware = json.optBoolean("hardware"),
                lowLatency = json.optBoolean("lowLatency"),
                decodedFrames = json.optLong("decodedFrames"),
                renderedFrames = json.optLong("renderedFrames"),
                droppedFrames = json.optLong("droppedFrames"),
                surfaceAttached = json.optBoolean("surfaceAttached"),
                inputDequeueRetries = json.optLong("inputDequeueRetries", 0L),
                inputDequeueTimeouts = json.optLong("inputDequeueTimeouts", 0L),
                inputDequeueErrors = json.optLong("inputDequeueErrors", 0L),
                inputBufferTooSmall = json.optLong("inputBufferTooSmall", 0L),
                needKeyframeReturns = json.optLong("needKeyframeReturns", 0L),
                inputDequeueMaxUs = json.optLong("inputDequeueMaxUs", 0L),
                decodeMaxUs = json.optLong("decodeMaxUs", 0L),
            )
    }
}

fun normalizeVideoCodecId(raw: String?): String? {
    val norm = raw?.trim()?.lowercase().orEmpty()
    if (norm.isEmpty()) return null
    return when {
        norm == "h264" || norm == "avc" || norm == "h.264" || norm.contains(".avc.") || norm.contains(".h264.") -> "h264"
        norm == "hevc" || norm == "h265" || norm == "h.265" || norm.contains("hevc") || norm.contains("h265") -> "hevc"
        norm == "av1" || norm == "av01" || norm.contains("av1") || norm.contains("av01") -> "av1"
        else -> null
    }
}

fun formatVideoCodecLabel(raw: String?, fallbackCodecName: String? = null): String? {
    val id = normalizeVideoCodecId(raw) ?: normalizeVideoCodecId(fallbackCodecName) ?: return null
    return when (id) {
        "h264" -> "H.264"
        "hevc" -> "HEVC"
        "av1" -> "AV1"
        else -> null
    }
}

@Immutable
data class NegotiatedStreamInfo(
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrateBps: Int,
    val backend: String,
    val watchOnly: Boolean,
    val transport: String,
    val mtlsActive: Boolean,
    val peerCertFingerprint: String? = null,
    val localIp: String? = null,
    val remoteIp: String? = null,
)

private fun JSONObject.optionalText(key: String): String? =
    (opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

fun parseNegotiatedStreamInfo(data: JSONObject): NegotiatedStreamInfo = NegotiatedStreamInfo(
    width = data.optInt("width"),
    height = data.optInt("height"),
    fps = data.optInt("fps"),
    bitrateBps = data.optInt("bitrate_bps"),
    backend = data.optString("backend"),
    watchOnly = data.optBoolean("watch_only"),
    transport = data.optString("transport"),
    mtlsActive = data.optBoolean("mtls_active"),
    peerCertFingerprint = data.optionalText("peer_cert_fingerprint"),
    localIp = data.optionalText("local_ip"),
    remoteIp = data.optionalText("remote_ip"),
)

@Immutable
data class HighRefreshAdvisoryModel(
    val level: String = "optimal",
    val reason: String = "optimal",
    val canEnableHevc: Boolean = false,
    val recommendedWidth: Int? = null,
    val recommendedHeight: Int? = null,
)

fun parseHighRefreshAdvisory(obj: JSONObject?): HighRefreshAdvisoryModel? {
    if (obj == null) return null
    val level = obj.optString("level").trim().lowercase().ifBlank { "optimal" }
    val reason = obj.optString("reason").trim().lowercase().ifBlank { "optimal" }
    val canEnableHevc = obj.optBoolean("can_enable_hevc", obj.optBoolean("canEnableHevc", false))
    val recWidth = when {
        obj.has("recommended_width") && !obj.isNull("recommended_width") -> obj.optInt("recommended_width").takeIf { it > 0 }
        obj.has("recommendedWidth") && !obj.isNull("recommendedWidth") -> obj.optInt("recommendedWidth").takeIf { it > 0 }
        else -> null
    }
    val recHeight = when {
        obj.has("recommended_height") && !obj.isNull("recommended_height") -> obj.optInt("recommended_height").takeIf { it > 0 }
        obj.has("recommendedHeight") && !obj.isNull("recommendedHeight") -> obj.optInt("recommendedHeight").takeIf { it > 0 }
        else -> null
    }
    return HighRefreshAdvisoryModel(
        level = level,
        reason = reason,
        canEnableHevc = canEnableHevc,
        recommendedWidth = recWidth,
        recommendedHeight = recHeight,
    )
}

@Immutable
data class RemoteDisplayModel(
    val id: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val isMain: Boolean = false,
    val isVirtual: Boolean = false,
)

@Immutable
data class PrivacyStateModel(
    val mode: String = "off",
    val preset: String = "",
    val supported: Boolean = true,
)

@Immutable
data class HostMuteStateModel(
    val muted: Boolean = false,
    val supported: Boolean = true,
)

@Immutable
data class TerminalLockStateModel(
    val required: Boolean = false,
    val unlocked: Boolean = true,
    val username: String? = null,
    val retryAfterSecs: Int = 0,
)

@Immutable
data class TerminalUnlockResultModel(
    val ok: Boolean = false,
    val error: String? = null,
    val retryAfterSecs: Int = 0,
    val timestampMs: Long = System.currentTimeMillis(),
)

@Immutable
data class RemoteHostVersionModel(
    val version: String,
    val arch: String,
    val os: String,
    val updateCapable: Boolean = false,
    val isOwnerSession: Boolean = false,
    val serviceInstalled: Boolean = false,
)

@Immutable
data class RemoteUpdateProgressModel(
    val stage: String = "idle",
    val progressPct: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val targetVersion: String = "",
    val message: String = "",
    val needControllerRelay: Boolean = false,
    val error: String? = null,
)

@Immutable
data class RemoteUpdateCheckInfo(
    val checking: Boolean = false,
    val latestVersion: String? = null,
    val hasUpdate: Boolean = false,
    val downloadUrl: String? = null,
    val expectedSha256: String? = null,
    val assetName: String? = null,
    val error: String? = null,
)

@Immutable
data class DeviceCertStatusModel(
    val valid: Boolean = false,
    val serialHex: String? = null,
    val userId: String? = null,
    val deviceId: String? = null,
    val fingerprintSha256: String? = null,
    val issuedAtUnixSec: Long = 0L,
    val expiresAtUnixSec: Long = 0L,
    val needsRenewal: Boolean = true,
)

fun parseTerminalLockState(obj: JSONObject?): TerminalLockStateModel {
    if (obj == null) return TerminalLockStateModel()
    val rawUser = obj.optString("username").takeIf { it.isNotBlank() && it != "null" }
    val retry = obj.optInt("retry_after_secs", obj.optInt("retryAfterSecs", 0))
    return TerminalLockStateModel(
        required = obj.optBoolean("required", false),
        unlocked = obj.optBoolean("unlocked", true),
        username = rawUser,
        retryAfterSecs = retry.coerceAtLeast(0),
    )
}

fun parseTerminalUnlockResult(obj: JSONObject?): TerminalUnlockResultModel {
    if (obj == null) return TerminalUnlockResultModel(ok = false)
    val err = obj.optString("error").takeIf { it.isNotBlank() && it != "null" }
    val retry = obj.optInt("retry_after_secs", obj.optInt("retryAfterSecs", 0))
    return TerminalUnlockResultModel(
        ok = obj.optBoolean("ok", false),
        error = err,
        retryAfterSecs = retry.coerceAtLeast(0),
        timestampMs = System.currentTimeMillis(),
    )
}

fun parseRemoteHostVersion(obj: JSONObject?): RemoteHostVersionModel? {
    if (obj == null) return null
    val ver = obj.optString("version").trim()
    if (ver.isEmpty() || ver == "null") return null
    return RemoteHostVersionModel(
        version = ver,
        arch = obj.optString("arch").trim(),
        os = obj.optString("os").trim(),
        updateCapable = obj.optBoolean("updateCapable", obj.optBoolean("update_capable", false)),
        isOwnerSession = obj.optBoolean("isOwnerSession", obj.optBoolean("is_owner_session", false)),
        serviceInstalled = obj.optBoolean("serviceInstalled", obj.optBoolean("service_installed", false)),
    )
}

fun parseRemoteUpdateProgress(obj: JSONObject?): RemoteUpdateProgressModel? {
    if (obj == null) return null
    val stage = obj.optString("stage").trim().lowercase().ifBlank { "idle" }
    val err = obj.optString("error").takeIf { it.isNotBlank() && it != "null" }
    return RemoteUpdateProgressModel(
        stage = stage,
        progressPct = obj.optInt("progressPct", obj.optInt("progress_pct", 0)).coerceIn(0, 100),
        downloadedBytes = obj.optLong("downloadedBytes", obj.optLong("downloaded_bytes", 0L)),
        totalBytes = obj.optLong("totalBytes", obj.optLong("total_bytes", 0L)),
        targetVersion = obj.optString("targetVersion", obj.optString("target_version", "")),
        message = obj.optString("message", ""),
        needControllerRelay = obj.optBoolean("needControllerRelay", obj.optBoolean("need_controller_relay", false)),
        error = err,
    )
}

fun parseDeviceCertStatus(obj: JSONObject?): DeviceCertStatusModel {
    if (obj == null) return DeviceCertStatusModel()
    fun JSONObject.optStrOrNull(k1: String, k2: String = k1): String? =
        optString(k1).ifBlank { optString(k2) }.takeIf { it.isNotBlank() && it != "null" }
    return DeviceCertStatusModel(
        valid = obj.optBoolean("valid", false),
        serialHex = obj.optStrOrNull("serialHex", "serial_hex"),
        userId = obj.optStrOrNull("userId", "user_id"),
        deviceId = obj.optStrOrNull("deviceId", "device_id"),
        fingerprintSha256 = obj.optStrOrNull("fingerprintSha256", "fingerprint_sha256"),
        issuedAtUnixSec = obj.optLong("issuedAtUnixSec", obj.optLong("issued_at_unix_sec", 0L)),
        expiresAtUnixSec = obj.optLong("expiresAtUnixSec", obj.optLong("expires_at_unix_sec", 0L)),
        needsRenewal = obj.optBoolean("needsRenewal", obj.optBoolean("needs_renewal", true)),
    )
}

@Immutable
data class DisplayConfigModel(
    val width: Int,
    val height: Int,
    val fps: Int,
    val nativeWidth: Int,
    val nativeHeight: Int,
    val maxFps: Int,
    val presets: List<DisplayPresetModel>,
    val codec: String? = null,
    val supportedCodecs: List<String> = emptyList(),
    val clientSupportsHevc: Boolean = false,
    val advisory: HighRefreshAdvisoryModel? = null,
    val displayWidth: Int = 0,
    val displayHeight: Int = 0,
    val displayHidpi: Boolean = false,
    val adaptiveReason: String? = null,
    val requestedWidth: Int = 0,
    val requestedHeight: Int = 0,
    val requestedFps: Int = 0,
    val captureBackend: String? = null,
    val encoderHardware: Boolean? = null,
) {
    fun hasAdaptiveDownscaledStream(): Boolean =
        adaptiveReason == "encode_overload_res" && width > 0 && height > 0

    fun adaptiveNoticeKey(): String? =
        adaptiveReason?.takeIf { it.isNotBlank() }?.let { "$it|$fps|$width|$height" }

    fun effectiveRequestedFps(): Int = requestedFps.takeIf { it > 0 } ?: fps

    fun activeLogicalWidth(): Int = when {
        displayWidth > 0 && displayHeight > 0 -> displayWidth
        hasAdaptiveDownscaledStream() && requestedWidth > 0 && requestedHeight > 0 -> requestedWidth
        else -> width
    }

    fun activeLogicalHeight(): Int = when {
        displayWidth > 0 && displayHeight > 0 -> displayHeight
        hasAdaptiveDownscaledStream() && requestedWidth > 0 && requestedHeight > 0 -> requestedHeight
        else -> height
    }

    fun isPresetActive(preset: DisplayPresetModel): Boolean {
        if (preset.width <= 0 || preset.height <= 0) return false
        if (displayWidth > 0 && displayHeight > 0 && presets.isNotEmpty()) {
            if (kotlin.math.abs(displayWidth - preset.width) > 2 ||
                kotlin.math.abs(displayHeight - preset.height) > 2
            ) {
                return false
            }
            val hasOppositeHidpi = presets.any { other ->
                kotlin.math.abs(other.width - preset.width) <= 2 &&
                    kotlin.math.abs(other.height - preset.height) <= 2 &&
                    other.isHidpi != preset.isHidpi
            }
            return if (hasOppositeHidpi) preset.isHidpi == displayHidpi else true
        }
        if (hasAdaptiveDownscaledStream() &&
            requestedWidth > 0 &&
            requestedHeight > 0 &&
            presets.isNotEmpty()
        ) {
            val hasRequestedPreset = presets.any { other ->
                kotlin.math.abs(other.width - requestedWidth) <= 2 &&
                    kotlin.math.abs(other.height - requestedHeight) <= 2
            }
            if (hasRequestedPreset) {
                return kotlin.math.abs(requestedWidth - preset.width) <= 2 &&
                    kotlin.math.abs(requestedHeight - preset.height) <= 2
            }
        }
        return width > 0 &&
            height > 0 &&
            kotlin.math.abs(width - preset.width) <= 2 &&
            kotlin.math.abs(height - preset.height) <= 2
    }

    fun formattedResolutionLabel(): String {
        if (width <= 0 || height <= 0) return ""
        if (hasAdaptiveDownscaledStream()) {
            if (displayWidth > 0 && displayHeight > 0) {
                return if (displayHidpi) "${displayWidth}×${displayHeight} HiDPI" else "${displayWidth}×${displayHeight}"
            }
            if (requestedWidth > 0 && requestedHeight > 0) {
                return "${requestedWidth}×${requestedHeight}"
            }
            return "${width}×${height}"
        }
        return if (displayHidpi &&
            displayWidth > 0 &&
            displayHeight > 0 &&
            (displayWidth != width || displayHeight != height)
        ) {
            "${displayWidth}×${displayHeight} HiDPI (${width}×${height})"
        } else {
            "${width}×${height}"
        }
    }
}

@Immutable
data class FpsMenuOption(
    val fps: Int,
    val enabled: Boolean,
    val selected: Boolean,
)

val STANDARD_FPS_TIERS: List<Int> = listOf(30, 60, 90, 120, 144)

fun buildFpsMenuOptions(
    currentFps: Int,
    maxFps: Int,
    standardTiers: List<Int> = STANDARD_FPS_TIERS,
): List<FpsMenuOption> {
    val hasCap = maxFps > 0
    val tiers = buildSet {
        addAll(standardTiers.filter { it > 0 })
        if (hasCap && maxFps !in this) {
            add(maxFps)
        }
    }.sorted()
    val enabledTiers = tiers.filter { !hasCap || it <= maxFps }
    val candidates = if (enabledTiers.isNotEmpty()) enabledTiers else tiers
    val selectedTier = if (currentFps > 0 && candidates.isNotEmpty()) {
        if (currentFps in candidates) {
            currentFps
        } else {
            candidates.minWithOrNull(
                compareBy<Int> { kotlin.math.abs(currentFps - it) }.thenBy { it },
            )
        }
    } else {
        null
    }
    return tiers.map { tier ->
        FpsMenuOption(
            fps = tier,
            enabled = !hasCap || tier <= maxFps,
            selected = selectedTier == tier,
        )
    }
}

fun parseDisplayConfig(data: JSONObject): DisplayConfigModel {
    val presetsArr = data.optJSONArray("presets")
    val presets = if (presetsArr != null) {
        List(presetsArr.length()) { idx ->
            val p = presetsArr.getJSONObject(idx)
            DisplayPresetModel(
                width = p.optInt("width"),
                height = p.optInt("height"),
                label = p.optString("label"),
                isNative = p.optBoolean("is_native"),
                isHidpi = p.optBoolean("is_hidpi"),
            )
        }
    } else {
        emptyList()
    }
    val supportedCodecsArr = data.optJSONArray("supported_codecs")
    val supportedCodecs = if (supportedCodecsArr != null) {
        buildList {
            for (idx in 0 until supportedCodecsArr.length()) {
                val item = supportedCodecsArr.optString(idx).trim().lowercase()
                if (item.isNotEmpty() && item != "null") add(item)
            }
        }
    } else {
        emptyList()
    }
    val codec = data.optString("codec").trim().lowercase().takeIf { it.isNotEmpty() && it != "null" }
    val advisory = parseHighRefreshAdvisory(data.optJSONObject("advisory"))
    val adaptiveReasonRaw = when {
        data.has("adaptive_reason") && !data.isNull("adaptive_reason") -> data.optString("adaptive_reason")
        data.has("adaptiveReason") && !data.isNull("adaptiveReason") -> data.optString("adaptiveReason")
        else -> ""
    }.trim()
    val adaptiveReason = adaptiveReasonRaw.takeIf { it.isNotEmpty() && it != "null" }
    fun optPositiveInt(snake: String, camel: String): Int {
        val raw = when {
            data.has(snake) && !data.isNull(snake) -> data.optInt(snake, 0)
            data.has(camel) && !data.isNull(camel) -> data.optInt(camel, 0)
            else -> 0
        }
        return if (raw > 0) raw else 0
    }
    return DisplayConfigModel(
        width = data.optInt("width"),
        height = data.optInt("height"),
        fps = data.optInt("fps"),
        nativeWidth = data.optInt("native_width"),
        nativeHeight = data.optInt("native_height"),
        maxFps = data.optInt("max_fps"),
        presets = presets,
        codec = codec,
        supportedCodecs = supportedCodecs,
        clientSupportsHevc = data.optBoolean("client_supports_hevc", false),
        advisory = advisory,
        displayWidth = data.optInt("display_width", 0),
        displayHeight = data.optInt("display_height", 0),
        displayHidpi = data.optBoolean("display_hidpi", false),
        adaptiveReason = adaptiveReason,
        requestedWidth = optPositiveInt("requested_width", "requestedWidth"),
        requestedHeight = optPositiveInt("requested_height", "requestedHeight"),
        requestedFps = optPositiveInt("requested_fps", "requestedFps"),
        captureBackend = data.optionalText("capture_backend"),
        encoderHardware = data.opt("encoder_hardware") as? Boolean,
    )
}

/** Default starting bitrate (bps) for dynamic `"auto"` mode aligned with `rabbitcontrol-core v0.2.14+`. */
const val DEFAULT_AUTO_START_BITRATE_BPS: Int = 14_000_000

/** Bitrate threshold (bps, 30 Mbps) at or above which still-frame refinement defaults OFF (`core v0.2.83`). */
const val STILL_REFINE_DEFAULT_OFF_BITRATE_BPS: Int = 30_000_000

/**
 * Computes the default still-frame refinement state for a target bitrate (`core v0.2.83`):
 * `< 30 Mbps` (strictly below 30 Mbps) defaults ON (`true`), `>= 30 Mbps` defaults OFF (`false`).
 */
fun defaultStillRefinementForBitrate(bitrateBps: Int): Boolean =
    bitrateBps < STILL_REFINE_DEFAULT_OFF_BITRATE_BPS

/**
 * Computes the dynamic `auto` target bitrate (bps) aligned with `rabbitcontrol-core v0.2.14+`
 * (`v0.2.15`) tiers: `10M / 14M / 16M / 24M / 36M`.
 */
fun recommendedAutoBitrateBps(width: Int, height: Int, fps: Int): Int {
    val w = width.coerceAtLeast(640).toLong()
    val h = height.coerceAtLeast(360).toLong()
    val f = fps.coerceAtLeast(15).toLong()
    val pixelRate = w * h * f
    return when {
        pixelRate >= 700_000_000L -> 36_000_000
        pixelRate >= 450_000_000L -> 24_000_000
        pixelRate >= 300_000_000L -> 16_000_000
        pixelRate >= 150_000_000L -> 14_000_000
        else -> 10_000_000
    }
}

@Immutable
data class RemoteFileEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val modifiedUnixSec: Long,
)

@Immutable
data class FileTransferItem(
    val id: Long,
    val direction: String,
    val localPath: String,
    val remotePath: String,
    val fileName: String,
    val totalBytes: Long,
    val transferredBytes: Long,
    val status: String,
    val error: String? = null,
) {
    val progress: Float
        get() = if (totalBytes > 0L) (transferredBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

@Immutable
data class TerminalSessionSummary(
    val termId: Int,
    val name: String,
    val title: String,
    val cwd: String,
    val attached: Boolean,
    val createdAtUnixSec: Long,
)

@Immutable
data class PortMapRule(
    val id: Long,
    val name: String,
    val localPort: Int,
    val targetAddr: String,
    val targetPort: Int,
    val enabled: Boolean,
    val status: String,
    val activeConns: Int,
    val bytesTx: Long,
    val bytesRx: Long,
    val error: String? = null,
)

internal fun JSONObject.toPortMapRule(): PortMapRule = PortMapRule(
    id = optLong("id"),
    name = optString("name"),
    localPort = optInt("local_port", optInt("localPort")),
    targetAddr = optString("target_addr", optString("targetAddr", "127.0.0.1")),
    targetPort = optInt("target_port", optInt("targetPort")),
    enabled = optBoolean("enabled", true),
    status = optString("status", "stopped"),
    activeConns = optInt("active_conns", optInt("activeConns")),
    bytesTx = optLong("bytes_tx", optLong("bytesTx")),
    bytesRx = optLong("bytes_rx", optLong("bytesRx")),
    error = optString("error").takeIf { it.isNotBlank() && it != "null" },
)

internal fun JSONObject.toFileTransferItem(): FileTransferItem {
    val direction = optString("direction")
    val fromPath = optString("fromPath", optString("from_path"))
    val toPath = optString("toPath", optString("to_path"))
    val explicitLocal = optString("local_path", optString("localPath"))
    val explicitRemote = optString("remote_path", optString("remotePath"))
    val localPath = when {
        explicitLocal.isNotEmpty() -> explicitLocal
        direction == "upload" -> fromPath
        direction == "download" -> toPath
        else -> ""
    }
    val remotePath = when {
        explicitRemote.isNotEmpty() -> explicitRemote
        direction == "upload" -> toPath
        direction == "download" -> fromPath
        else -> ""
    }
    val fileName = optString("name").ifEmpty {
        optString("file_name", optString("fileName"))
    }
    val totalBytes = if (has("totalBytes")) optLong("totalBytes") else optLong("total_bytes")
    val transferredBytes = when {
        has("doneBytes") -> optLong("doneBytes")
        has("done_bytes") -> optLong("done_bytes")
        has("transferredBytes") -> optLong("transferredBytes")
        else -> optLong("transferred_bytes")
    }
    return FileTransferItem(
        id = optLong("id"),
        direction = direction,
        localPath = localPath,
        remotePath = remotePath,
        fileName = fileName,
        totalBytes = totalBytes,
        transferredBytes = transferredBytes,
        status = optString("status"),
        error = optString("error").takeIf { it.isNotBlank() && it != "null" },
    )
}

internal fun JSONArray.toFileEntries(): List<RemoteFileEntry> = List(length()) { idx ->
    val obj = getJSONObject(idx)
    RemoteFileEntry(
        name = obj.optString("name"),
        path = obj.optString("path"),
        isDir = if (obj.has("isDir")) obj.optBoolean("isDir") else obj.optBoolean("is_dir"),
        size = obj.optLong("size"),
        modifiedUnixSec = when {
            obj.has("modifiedSec") -> obj.optLong("modifiedSec")
            obj.has("modifiedUnixSec") -> obj.optLong("modifiedUnixSec")
            else -> obj.optLong("modified_unix_sec")
        },
    )
}

enum class UpnpState {
    Disabled,
    Discovering,
    Mapped,
    Unavailable;

    companion object {
        fun fromWire(raw: String?): UpnpState = when (raw?.trim()?.lowercase()) {
            "discovering" -> Discovering
            "mapped" -> Mapped
            "unavailable" -> Unavailable
            else -> Disabled
        }
    }
}

@Immutable
data class UpnpStatusModel(
    val enabled: Boolean = false,
    val state: UpnpState = UpnpState.Disabled,
    val externalAddr: String = "",
    val protocol: String = "",
    val reason: String = "",
)

fun formatUpnpProtocol(raw: String?): String {
    val norm = raw?.trim()?.lowercase().orEmpty()
    return when (norm) {
        "upnp_igd_v2" -> "UPnP IGD v2"
        "upnp_igd_v1", "upnp_igd" -> "UPnP IGD"
        "nat_pmp", "nat-pmp" -> "NAT-PMP"
        "" -> "UPnP IGD"
        else -> raw?.trim().orEmpty()
    }
}

fun parseUpnpStatusPayload(rawJson: String?): UpnpStatusModel {
    val trimmed = rawJson?.trim().orEmpty()
    if (!trimmed.startsWith("{")) return UpnpStatusModel()
    return runCatching {
        val obj = JSONObject(trimmed)
        val enabled = obj.optBoolean("enabled", false)
        val stObj = obj.optJSONObject("status")
        val stateStr = stObj?.optString("state", "disabled")
        val parsedState = if (!enabled) UpnpState.Disabled else UpnpState.fromWire(stateStr)
        UpnpStatusModel(
            enabled = enabled,
            state = parsedState,
            externalAddr = stObj?.optString("external_addr")
                ?.ifBlank { stObj.optString("externalAddr") }
                ?.takeIf { it != "null" }
                .orEmpty(),
            protocol = stObj?.optString("protocol")?.takeIf { it != "null" }.orEmpty(),
            reason = stObj?.optString("reason")?.takeIf { it != "null" }.orEmpty(),
        )
    }.getOrDefault(UpnpStatusModel())
}
