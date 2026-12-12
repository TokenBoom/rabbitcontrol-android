package com.rabbitcontrol.android.core.session

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetworkDiagnosticsFormatterTest {

    @Test
    fun parsesCoreSnapshotAndToleratesMissingOptionalFields() {
        val full = NetworkDiagnosticsFormatter.parse(
            JSONObject(
                """
                {"self_nat_type":"apdm_seq","self_nat_port_delta":2,"self_nat_filtering":"address_port_dependent",
                 "peer_nat_type":"cone_verified","active_transport":"UDP P2P",
                 "stages":[{"stage":"signal","outcome":"ok","elapsed_ms":40},{"stage":"udp_p2p","outcome":"ok","elapsed_ms":180.4,"detail":"x"},{"outcome":"ok"}],
                 "direct_fail_reasons":["  ", "lan timeout"]}
                """,
            ),
        )
        assertEquals("apdm_seq", full.selfNatType)
        assertEquals(2, full.selfNatPortDelta)
        assertEquals("address_port_dependent", full.selfNatFiltering)
        assertNull(full.peerNatPortDelta)
        assertNull(full.peerNatFiltering)
        assertEquals(listOf(NetworkStageTimingModel("signal", "ok", 40), NetworkStageTimingModel("udp_p2p", "ok", 180)), full.stages)
        assertEquals(listOf("lan timeout"), full.directFailReasons)

        val empty = NetworkDiagnosticsFormatter.parse(JSONObject("{}"))
        assertEquals(NetworkDiagnosticsModel(), empty)
    }

    @Test
    fun natSummaryMatchesMacosLabels() {
        assertEquals("顺序对称 Δ+2 · 过滤: 端口受限", NetworkDiagnosticsFormatter.natSummary("apdm_seq", 2, "address_port_dependent"))
        assertEquals("地址相关顺序对称 Δ-1", NetworkDiagnosticsFormatter.natSummary("ADM_SEQ", -1, "unknown"))
        assertEquals("随机对称", NetworkDiagnosticsFormatter.natSummary("apdm_random", 5, null))
        assertEquals("已验证锥形 · 过滤: 端点独立", NetworkDiagnosticsFormatter.natSummary("cone_verified", 0, "endpoint_independent"))
        assertEquals("未知", NetworkDiagnosticsFormatter.natSummary("brand_new", null, null))
        assertEquals("未知 · 过滤: 非端口受限", NetworkDiagnosticsFormatter.natSummary("", null, "port_independent"))
        assertEquals("--", NetworkDiagnosticsFormatter.natSummary("", null, null))
    }

    @Test
    fun directSummaryShowsFailReasonsWhenRelayed() {
        val one = NetworkDiagnosticsModel(activeTransport = "TCP Relay", directFailReasons = listOf("双端随机对称 NAT，直探预算耗尽"))
        assertEquals(DirectDiagnosticsSummary("双端随机对称 NAT，直探预算耗尽", "双端随机对称 NAT，直探预算耗尽"), NetworkDiagnosticsFormatter.directSummary(one))

        val long = "a".repeat(40)
        val many = NetworkDiagnosticsModel(activeTransport = "TCP Relay", directFailReasons = listOf(long, "b"))
        val summary = NetworkDiagnosticsFormatter.directSummary(many)
        assertEquals("a".repeat(21) + "… 等2项", summary.text)
        assertEquals("$long；b", summary.detail)
    }

    @Test
    fun directSummaryShowsLatestOkStageWithChainWhenDirect() {
        val diag = NetworkDiagnosticsModel(
            activeTransport = "UDP P2P",
            stages = listOf(
                NetworkStageTimingModel("signal", "ok", 40),
                NetworkStageTimingModel("lan", "skipped", 0),
                NetworkStageTimingModel("tcp_p2p", "failed", 700),
                NetworkStageTimingModel("udp_p2p", "ok", 180),
                NetworkStageTimingModel("reprobe", "in_progress", null),
            ),
            directFailReasons = listOf("tcp timeout"),
        )
        assertEquals(
            DirectDiagnosticsSummary("UDP P2P 180ms", "信令 40ms → LAN 0ms(跳过) → TCP P2P 700ms(失败) → UDP P2P 180ms → 复探"),
            NetworkDiagnosticsFormatter.directSummary(diag),
        )
        assertEquals(DirectDiagnosticsSummary("--", ""), NetworkDiagnosticsFormatter.directSummary(NetworkDiagnosticsModel()))
    }
}
