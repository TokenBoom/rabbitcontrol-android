package com.rabbitcontrol.android.core.session

import com.rabbitcontrol.android.core.session.NetworkInterfaceSnapshotBuilder.RawAddressRecord
import com.rabbitcontrol.android.core.session.NetworkInterfaceSnapshotBuilder.RawNetworkRecord
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkInterfaceSnapshotBuilderTest {

    @Test
    fun buildsPhysicalAndOverlayVpnWithExpectedSchema() {
        val records = listOf(
            RawNetworkRecord(
                interfaceName = "wlan0",
                interfaceIndex = 15,
                addresses = listOf(
                    RawAddressRecord(hostAddress = "/192.168.50.77", prefixLength = 24, isIpv6 = false),
                    RawAddressRecord(hostAddress = "240e:1234::77%wlan0", prefixLength = 64, isIpv6 = true),
                ),
                hasVpnTransport = false,
                hasPhysicalTransport = true,
            ),
            RawNetworkRecord(
                interfaceName = "tun0",
                interfaceIndex = 22,
                addresses = listOf(
                    RawAddressRecord(hostAddress = "198.18.0.1", prefixLength = 32, isIpv6 = false),
                ),
                hasVpnTransport = true,
                hasPhysicalTransport = true,
            ),
        )

        val entries = NetworkInterfaceSnapshotBuilder.buildEntries(records)
        assertEquals(2, entries.size)
        assertEquals("physical", entries[0].kindHint)
        assertEquals(listOf("192.168.50.77/24"), entries[0].ipv4s)
        assertEquals(listOf("240e:1234::77"), entries[0].globalIpv6s)
        assertEquals("overlay_vpn", entries[1].kindHint)

        val parsed = JSONArray(NetworkInterfaceSnapshotBuilder.toJson(entries))
        assertEquals(2, parsed.length())

        val wlan = parsed.getJSONObject(0)
        assertEquals("wlan0", wlan.getString("name"))
        assertEquals(15, wlan.getInt("index"))
        assertEquals("192.168.50.77/24", wlan.getJSONArray("ipv4s").getString(0))
        assertEquals("240e:1234::77", wlan.getJSONArray("globalIpv6s").getString(0))
        assertEquals("physical", wlan.getString("kindHint"))

        val tun = parsed.getJSONObject(1)
        assertEquals("tun0", tun.getString("name"))
        assertEquals(22, tun.getInt("index"))
        assertEquals("198.18.0.1/32", tun.getJSONArray("ipv4s").getString(0))
        assertFalse(tun.has("globalIpv6s"))
        assertEquals("overlay_vpn", tun.getString("kindHint"))
    }

    @Test
    fun filtersLoopbackLinkLocalMulticastMappedAndAddresslessInterfaces() {
        val records = listOf(
            RawNetworkRecord(
                interfaceName = "lo",
                interfaceIndex = 1,
                addresses = listOf(RawAddressRecord("127.0.0.1", 8, isIpv6 = false, isLoopback = true)),
                hasVpnTransport = false,
                hasPhysicalTransport = false,
            ),
            RawNetworkRecord(
                interfaceName = "rmnet_data0",
                interfaceIndex = -1,
                addresses = listOf(
                    RawAddressRecord("127.0.0.1", 8, isIpv6 = false, isLoopback = true),
                    RawAddressRecord("169.254.1.2", 16, isIpv6 = false, isLinkLocal = true),
                    RawAddressRecord("fe80::1234%rmnet_data0", 64, isIpv6 = true, isLinkLocal = true),
                    RawAddressRecord("ff02::1", 128, isIpv6 = true, isMulticast = true),
                    RawAddressRecord("::ffff:192.0.2.1", 96, isIpv6 = true, isIpv4MappedIpv6 = true),
                    RawAddressRecord("10.20.30.40", 0, isIpv6 = false),
                ),
                hasVpnTransport = false,
                hasPhysicalTransport = true,
            ),
            RawNetworkRecord(
                interfaceName = "dummy0",
                interfaceIndex = 9,
                addresses = listOf(
                    RawAddressRecord("fe80::abcd", 64, isIpv6 = true),
                    RawAddressRecord("0.0.0.0", 0, isIpv6 = false, isAnyLocal = true),
                ),
                hasVpnTransport = false,
                hasPhysicalTransport = false,
            ),
        )

        val entries = NetworkInterfaceSnapshotBuilder.buildEntries(records)
        assertEquals(1, entries.size)
        val entry = entries.single()
        assertEquals("rmnet_data0", entry.name)
        assertNull(entry.index)
        assertEquals(listOf("10.20.30.40"), entry.ipv4s)
        assertTrue(entry.globalIpv6s.isEmpty())

        val jsonObj = JSONArray(NetworkInterfaceSnapshotBuilder.toJson(entries)).getJSONObject(0)
        assertFalse(jsonObj.has("index"))
        assertFalse(jsonObj.has("globalIpv6s"))
        assertEquals("physical", jsonObj.getString("kindHint"))
    }

    @Test
    fun mergesDuplicateInterfacesByNameAndPrefersVpnKindHint() {
        val records = listOf(
            RawNetworkRecord(
                interfaceName = "eth0",
                interfaceIndex = null,
                addresses = listOf(RawAddressRecord("192.168.1.10", 24, isIpv6 = false)),
                hasVpnTransport = false,
                hasPhysicalTransport = true,
            ),
            RawNetworkRecord(
                interfaceName = "eth0",
                interfaceIndex = 7,
                addresses = listOf(
                    RawAddressRecord("192.168.1.10", 24, isIpv6 = false),
                    RawAddressRecord("2001:db8::10", 64, isIpv6 = true),
                ),
                hasVpnTransport = true,
                hasPhysicalTransport = false,
            ),
        )

        val entries = NetworkInterfaceSnapshotBuilder.buildEntries(records)
        assertEquals(1, entries.size)
        val merged = entries.single()
        assertEquals("eth0", merged.name)
        assertEquals(7, merged.index)
        assertEquals(listOf("192.168.1.10/24"), merged.ipv4s)
        assertEquals(listOf("2001:db8::10"), merged.globalIpv6s)
        assertEquals("overlay_vpn", merged.kindHint)
    }

    @Test
    fun keepsGuaAndUlaWithGuaFirstAndDropsDeprecatedTentative() {
        val entries = NetworkInterfaceSnapshotBuilder.buildEntries(
            listOf(
                RawNetworkRecord(
                    interfaceName = "wlan0",
                    interfaceIndex = 3,
                    addresses = listOf(
                        RawAddressRecord("fd00:1:2:3::10", 64, isIpv6 = true),
                        RawAddressRecord("240e:1:2:3::10", 64, isIpv6 = true),
                        RawAddressRecord("240e:1:2:3::dead", 64, isIpv6 = true, isDeprecated = true),
                        RawAddressRecord("240e:1:2:3::beef", 64, isIpv6 = true, isTentative = true),
                        RawAddressRecord("fe80::1", 64, isIpv6 = true),
                    ),
                    hasVpnTransport = false,
                    hasPhysicalTransport = true,
                ),
            ),
        )
        assertEquals(listOf("240e:1:2:3::10", "fd00:1:2:3::10"), entries.single().globalIpv6s)
    }
}
