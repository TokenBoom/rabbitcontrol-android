package com.rabbitcontrol.android.core.session

import com.rabbitcontrol.android.core.session.NetworkInterfaceSnapshotBuilder.RawAddressRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkAddressFormatTest {

    @Test
    fun authorityBracketsBareIpv6Only() {
        assertEquals("[2001:db8::1]:9901", NetworkAddressFormat.authority("2001:db8::1", 9901))
        assertEquals("[fd00::1]:7890", NetworkAddressFormat.authority(" [fd00::1] ".trim(), 7890))
        assertEquals("192.168.1.2:80", NetworkAddressFormat.authority("192.168.1.2", 80))
        assertEquals("example.com:443", NetworkAddressFormat.authority(" example.com ", 443))
    }

    @Test
    fun ipv6Prefix64NormalizesLiterals() {
        assertEquals("2001:db8:0:1::/64", NetworkAddressFormat.ipv6Prefix64("2001:0db8:0000:0001:aaaa:bbbb:cccc:dddd"))
        assertEquals("2001:db8:0:1::/64", NetworkAddressFormat.ipv6Prefix64("2001:db8:0:1::42%wlan0"))
        assertEquals("0:0:0:0::/64", NetworkAddressFormat.ipv6Prefix64("::ffff:192.0.2.1"))
        assertNull(NetworkAddressFormat.ipv6Prefix64("192.168.1.2"))
        assertNull(NetworkAddressFormat.ipv6Prefix64("2001:db8::1::2"))
        assertNull(NetworkAddressFormat.ipv6Prefix64("2001:db8:zz::1"))
        assertNull(NetworkAddressFormat.ipv6Prefix64("1:2:3:4:5:6:7"))
    }

    @Test
    fun classifiesUlaAndLinkLocal() {
        assertTrue(NetworkAddressFormat.isIpv6Ula("fd12:3456::1"))
        assertTrue(NetworkAddressFormat.isIpv6Ula("fc00::1"))
        assertFalse(NetworkAddressFormat.isIpv6Ula("2001:db8::1"))
        assertTrue(NetworkAddressFormat.isIpv6LinkLocal("fe80::1%wlan0"))
        assertTrue(NetworkAddressFormat.isIpv6LinkLocal("febf::1"))
        assertFalse(NetworkAddressFormat.isIpv6LinkLocal("fec0::1"))
    }

    @Test
    fun routeFingerprintIgnoresPrivacyAddressRotationWithinSame64() {
        fun fp(vararg v6: String) = NetworkInterfaceSnapshotBuilder.routeFingerprint(
            "wlan0",
            listOf(RawAddressRecord("192.168.1.20", 24, isIpv6 = false)) +
                v6.map { RawAddressRecord(it, 64, isIpv6 = true) },
        )
        val before = fp("240e:1:2:3::aaaa", "240e:1:2:3:1111:2222:3333:4444", "fe80::1")
        val rotated = fp("240e:1:2:3::aaaa", "240e:1:2:3:5555:6666:7777:8888")
        assertEquals(before, rotated)
        assertNotEquals(before, fp("240e:1:2:9::aaaa"))
        assertNotEquals(
            before,
            NetworkInterfaceSnapshotBuilder.routeFingerprint("wlan0", listOf(RawAddressRecord("192.168.2.20", 24, isIpv6 = false))),
        )
    }

    @Test
    fun routeFingerprintSkipsDeprecatedAndTentative() {
        val base = NetworkInterfaceSnapshotBuilder.routeFingerprint("wlan0", listOf(RawAddressRecord("10.0.0.2", 24, isIpv6 = false)))
        val withStale = NetworkInterfaceSnapshotBuilder.routeFingerprint(
            "wlan0",
            listOf(
                RawAddressRecord("10.0.0.2", 24, isIpv6 = false),
                RawAddressRecord("2001:db8:1:2::1", 64, isIpv6 = true, isDeprecated = true),
                RawAddressRecord("2001:db8:3:4::1", 64, isIpv6 = true, isTentative = true),
            ),
        )
        assertEquals(base, withStale)
    }

    @Test
    fun linkAddressFlagsTreatOptimisticAsUsable() {
        assertFalse(NetworkInterfaceSnapshotBuilder.isDeprecatedFlags(0x164))
        assertFalse(NetworkInterfaceSnapshotBuilder.isTentativeFlags(0x65))
        assertFalse(NetworkInterfaceSnapshotBuilder.isDeprecatedFlags(0x80))
        assertTrue(NetworkInterfaceSnapshotBuilder.isDeprecatedFlags(0x20))
        assertTrue(NetworkInterfaceSnapshotBuilder.isTentativeFlags(0x40))
        assertTrue(NetworkInterfaceSnapshotBuilder.isTentativeFlags(0x0c))
    }
}
