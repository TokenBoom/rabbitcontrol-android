package com.rabbitcontrol.android.core.session

import com.rabbitcontrol.android.core.nativebridge.DEFAULT_AUTO_START_BITRATE_BPS
import com.rabbitcontrol.android.core.nativebridge.defaultStillRefinementForBitrate
import com.rabbitcontrol.android.core.nativebridge.recommendedAutoBitrateBps
import org.json.JSONObject

/**
 * Resolves the effective desktop target bitrate (bps) for an active or upgrading session:
 * manual target bitrate -> applied auto bitrate -> recommended auto bitrate from known geometry
 * -> default auto start bitrate (14 Mbps).
 */
internal fun resolveEffectiveDesktopBitrateBps(
    state: ActiveSessionState,
    autoBitrateEnabled: Boolean,
): Int {
    state.targetBitrateBps?.takeIf { it > 0 }?.let { return it }
    state.appliedAutoBitrateBps?.takeIf { it > 0 }?.let { return it }
    if (autoBitrateEnabled && !state.watchOnly) {
        val w = state.displayConfig?.width?.takeIf { it > 0 }
            ?: state.negotiated?.width?.takeIf { it > 0 }
            ?: 0
        val h = state.displayConfig?.height?.takeIf { it > 0 }
            ?: state.negotiated?.height?.takeIf { it > 0 }
            ?: 0
        if (w > 0 && h > 0) {
            val f = state.displayConfig?.fps?.takeIf { it > 0 }
                ?: state.negotiated?.fps?.takeIf { it > 0 }
                ?: 60
            return recommendedAutoBitrateBps(w, h, f)
        }
    }
    return DEFAULT_AUTO_START_BITRATE_BPS
}

/** Resolves effective still-frame refinement state honoring explicit user override over bitrate default. */
internal fun resolveStillRefinementEnabled(
    userOverride: Boolean,
    prefEnabled: Boolean,
    bitrateBps: Int,
): Boolean = if (userOverride) prefEnabled else defaultStillRefinementForBitrate(bitrateBps)

internal fun buildStillRefinementCommandJson(enabled: Boolean): String =
    JSONObject()
        .put("type", "set_still_refinement_enabled")
        .put("enabled", enabled)
        .toString()
