package com.rabbitcontrol.android.core.data

import com.rabbitcontrol.android.core.nativebridge.RemoteDevice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import org.json.JSONObject

internal const val PRESENCE_SETTLE_MS = 600L
internal const val PRESENCE_POLL_MIN_MS = 3_000L
internal const val PRESENCE_POLL_MAX_MS = 20_000L

internal data class LocalControlSession(
    val targetId: String = "",
    val active: Boolean = false,
)

internal data class PresenceWatchState(
    val enabled: Boolean,
    val anyBusy: Boolean,
    val local: LocalControlSession,
)

internal fun parseActiveControllerIds(item: JSONObject): List<String> {
    val arr = item.optJSONArray("active_controllers") ?: return emptyList()
    return List(arr.length()) { index ->
        arr.optJSONObject(index)?.optString("controller_device_id").orEmpty().trim()
    }
}

private fun String?.deviceDigits(): String = orEmpty().filter(Char::isDigit)

internal fun RemoteDevice.reconcileBusy(selfDeviceId: String?, local: LocalControlSession): RemoteDevice {
    val controlledFromHere = local.active && local.targetId.deviceDigits() == id.deviceDigits()
    val self = selfDeviceId.deviceDigits()
    val onlyOwnStaleSession = !controlledFromHere &&
        self.isNotEmpty() &&
        activeControllerIds.isNotEmpty() &&
        activeControllerIds.all { it.deviceDigits() == self }
    val effective = controlledFromHere || (busy && !onlyOwnStaleSession)
    return if (effective == busy) this else copy(busy = effective)
}

internal fun List<RemoteDevice>.reconcileBusy(selfDeviceId: String?, local: LocalControlSession): List<RemoteDevice> {
    var changed = false
    val out = map { device ->
        device.reconcileBusy(selfDeviceId, local).also { if (it !== device) changed = true }
    }
    return if (changed) out else this
}

internal suspend fun watchDevicePresence(
    states: Flow<PresenceWatchState>,
    refresh: suspend () -> Unit,
) {
    suspend fun refreshQuietly() {
        try {
            refresh()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
    }

    var settledLocal: LocalControlSession? = null
    states.distinctUntilChanged().collectLatest { state ->
        if (settledLocal == null) settledLocal = state.local
        if (!state.enabled) return@collectLatest
        if (state.local != settledLocal) {
            delay(PRESENCE_SETTLE_MS)
            settledLocal = state.local
            refreshQuietly()
        }
        if (!state.anyBusy) return@collectLatest
        var interval = PRESENCE_POLL_MIN_MS
        while (true) {
            delay(interval)
            refreshQuietly()
            interval = (interval * 2).coerceAtMost(PRESENCE_POLL_MAX_MS)
        }
    }
}
