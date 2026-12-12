package com.rabbitcontrol.android.core.session

import androidx.compose.runtime.Immutable
import com.rabbitcontrol.android.R
import com.rabbitcontrol.android.core.i18n.AppStrings
import org.json.JSONObject
import kotlin.math.roundToLong

@Immutable
data class NetworkStageTimingModel(
    val stage: String,
    val outcome: String,
    val elapsedMs: Long?,
)

/** Low-frequency NAT / direct-path snapshot pushed by core as `SessionUpdate::NetworkDiagnostics`. */
@Immutable
data class NetworkDiagnosticsModel(
    val selfNatType: String = "",
    val selfNatPortDelta: Int? = null,
    val selfNatFiltering: String? = null,
    val peerNatType: String = "",
    val peerNatPortDelta: Int? = null,
    val peerNatFiltering: String? = null,
    val activeTransport: String? = null,
    val stages: List<NetworkStageTimingModel> = emptyList(),
    val directFailReasons: List<String> = emptyList(),
)

/** Text shown in the connection details panel; [detail] carries the full reason list or stage chain. */
data class DirectDiagnosticsSummary(val text: String, val detail: String)

/** Parsing and formatting aligned with rabbitcontrol-macos `session-net-popover.js`. */
internal object NetworkDiagnosticsFormatter {
    fun parse(data: JSONObject): NetworkDiagnosticsModel {
        val stages = data.optJSONArray("stages")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val st = arr.optJSONObject(i) ?: return@mapNotNull null
                val stage = st.optStringOrNull("stage") ?: return@mapNotNull null
                NetworkStageTimingModel(
                    stage = stage,
                    outcome = st.optStringOrNull("outcome").orEmpty().lowercase(),
                    elapsedMs = st.optFiniteNumber("elapsed_ms")?.roundToLong()?.coerceAtLeast(0),
                )
            }
        }.orEmpty()
        val reasons = data.optJSONArray("direct_fail_reasons")?.let { arr ->
            (0 until arr.length()).mapNotNull { i -> (arr.opt(i) as? String)?.trim()?.takeIf { it.isNotEmpty() } }
        }.orEmpty()
        return NetworkDiagnosticsModel(
            selfNatType = data.optStringOrNull("self_nat_type").orEmpty(),
            selfNatPortDelta = data.optFiniteNumber("self_nat_port_delta")?.toInt(),
            selfNatFiltering = data.optStringOrNull("self_nat_filtering"),
            peerNatType = data.optStringOrNull("peer_nat_type").orEmpty(),
            peerNatPortDelta = data.optFiniteNumber("peer_nat_port_delta")?.toInt(),
            peerNatFiltering = data.optStringOrNull("peer_nat_filtering"),
            activeTransport = data.optStringOrNull("active_transport"),
            stages = stages,
            directFailReasons = reasons,
        )
    }

    fun natSummary(natType: String, portDelta: Int?, filtering: String?): String {
        val typeKey = natType.trim().lowercase()
        val filterKey = filtering?.trim()?.lowercase().orEmpty()
        val filterLabel = if (filterKey.isNotEmpty() && filterKey != "unknown") filteringLabel(filterKey) else null
        val unknown = AppStrings.get(R.string.nat_type_unknown, "未知")
        if (typeKey.isEmpty()) return filterLabel?.let { "$unknown · $it" } ?: "--"
        var base = natTypeLabel(typeKey) ?: unknown
        if (typeKey in SEQ_SYMMETRIC && portDelta != null) {
            base += " Δ" + if (portDelta >= 0) "+$portDelta" else "$portDelta"
        }
        return filterLabel?.let { "$base · $it" } ?: base
    }

    fun directSummary(model: NetworkDiagnosticsModel): DirectDiagnosticsSummary {
        val reasons = model.directFailReasons
        val stages = model.stages
        val transport = model.activeTransport?.trim()?.lowercase().orEmpty()
        val isDirectTransport = transport.contains("lan") || transport.contains("p2p")
        val lastCompleted = stages.lastOrNull { it.outcome.isNotEmpty() && it.outcome != "in_progress" }
        val lastFailed = lastCompleted?.outcome == "failed"

        if (reasons.isNotEmpty() && (!isDirectTransport || lastFailed)) return reasonsSummary(reasons)

        val chosenOk = stages.lastOrNull { it.outcome == "ok" && it.stage.lowercase() != "signal" }
            ?: stages.lastOrNull { it.outcome == "ok" }
        if (chosenOk != null) {
            val chain = stages.joinToString(" → ") { st ->
                val entry = stageEntry(st)
                when (st.outcome) {
                    "failed" -> entry + AppStrings.get(R.string.net_diag_stage_failed_suffix, "(失败)")
                    "skipped" -> entry + AppStrings.get(R.string.net_diag_stage_skipped_suffix, "(跳过)")
                    else -> entry
                }
            }
            return DirectDiagnosticsSummary(stageEntry(chosenOk), chain)
        }
        if (reasons.isNotEmpty()) return reasonsSummary(reasons)
        return DirectDiagnosticsSummary("--", "")
    }

    private fun reasonsSummary(reasons: List<String>): DirectDiagnosticsSummary {
        val text = if (reasons.size == 1) {
            truncate(reasons[0], 32)
        } else {
            truncate(reasons[0], 22) +
                AppStrings.get(R.string.net_diag_more_reasons, " 等${reasons.size}项", reasons.size)
        }
        return DirectDiagnosticsSummary(text, reasons.joinToString("；"))
    }

    private fun stageEntry(st: NetworkStageTimingModel): String {
        val label = stageLabel(st.stage.trim().lowercase()) ?: st.stage.trim()
        return st.elapsedMs?.let { "$label ${it}ms" } ?: label
    }

    private fun truncate(text: String, maxChars: Int): String {
        val s = text.trim()
        return if (s.length <= maxChars) s else s.take(maxOf(1, maxChars - 1)) + "…"
    }

    private val SEQ_SYMMETRIC = setOf("adm_seq", "apdm_seq", "symmetric_seq")

    private fun natTypeLabel(key: String): String? = when (key) {
        "public" -> AppStrings.get(R.string.nat_type_public, "公网直连")
        "cone_verified" -> AppStrings.get(R.string.nat_type_cone_verified, "已验证锥形")
        "cone_unverified", "cone" -> AppStrings.get(R.string.nat_type_cone_unverified, "未验证锥形")
        "adm_seq" -> AppStrings.get(R.string.nat_type_adm_seq, "地址相关顺序对称")
        "adm_random" -> AppStrings.get(R.string.nat_type_adm_random, "地址相关随机对称")
        "apdm_seq", "symmetric_seq" -> AppStrings.get(R.string.nat_type_symmetric_seq, "顺序对称")
        "apdm_random", "symmetric_random" -> AppStrings.get(R.string.nat_type_symmetric_random, "随机对称")
        "udp_blocked" -> AppStrings.get(R.string.nat_type_udp_blocked, "UDP 受阻")
        "unknown" -> AppStrings.get(R.string.nat_type_unknown, "未知")
        else -> null
    }

    private fun filteringLabel(key: String): String? = when (key) {
        "endpoint_independent" -> AppStrings.get(R.string.nat_filtering_endpoint_independent, "过滤: 端点独立")
        "port_independent" -> AppStrings.get(R.string.nat_filtering_port_independent, "过滤: 非端口受限")
        "address_port_dependent" -> AppStrings.get(R.string.nat_filtering_address_port_dependent, "过滤: 端口受限")
        else -> null
    }

    private fun stageLabel(key: String): String? = when (key) {
        "lan" -> "LAN"
        "udp_p2p" -> "UDP P2P"
        "tcp_p2p" -> "TCP P2P"
        "relay" -> AppStrings.get(R.string.net_diag_stage_relay, "中继")
        "reprobe" -> AppStrings.get(R.string.net_diag_stage_reprobe, "复探")
        "signal" -> AppStrings.get(R.string.net_diag_stage_signal, "信令")
        else -> null
    }

    private fun JSONObject.optStringOrNull(key: String): String? =
        (opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() }

    private fun JSONObject.optFiniteNumber(key: String): Double? = when (val v = opt(key)) {
        is Number -> v.toDouble()
        is String -> v.trim().toDoubleOrNull()
        else -> null
    }?.takeIf { it.isFinite() }
}
