package com.rabbitcontrol.android.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceCredKeyTest {
    @Test fun formattedCodesShareOneKeyAndOtherTargetsKeepTheirs() {
        assertEquals("604928235", DeviceCredKey.canonical(" 604-928-235 "))
        assertEquals("604928235", DeviceCredKey.canonical("604 928 235"))
        assertEquals("192.168.1.9:9901", DeviceCredKey.canonical(" 192.168.1.9:9901 "))
        // The server never issues a code that starts with zero, so this is just an opaque key.
        assertNull(DeviceCredKey.parseDeviceId("012345678"))
        assertEquals("012345678", DeviceCredKey.canonical("012345678"))
        assertNull(DeviceCredKey.parseDeviceId("60492823a"))
        assertNull(DeviceCredKey.parseDeviceId("6049282351"))
    }

    @Test fun rejectsKeysThatCannotNameADevice() {
        assertNull(DeviceCredKey.canonical(""))
        assertNull(DeviceCredKey.canonical("   "))
        assertNull(DeviceCredKey.canonical("bad\nkey"))
        assertNull(DeviceCredKey.canonical("bad\u0000key"))
        assertEquals("x".repeat(128), DeviceCredKey.canonical("x".repeat(128)))
        assertNull(DeviceCredKey.canonical("x".repeat(129)))
        // The limit is in UTF-8 bytes, as in core.
        assertNull(DeviceCredKey.canonical("设".repeat(43)))
    }

    @Test fun legacyKeyOnlyWhenItDiffersFromTheCanonicalOne() {
        assertEquals("604 928 235", DeviceCredKey.legacyFallback(" 604 928 235 ", "604928235"))
        assertNull(DeviceCredKey.legacyFallback("604928235", "604928235"))
        assertNull(DeviceCredKey.legacyFallback("  ", "604928235"))
        assertNull(DeviceCredKey.legacyFallback("bad\nkey", "604928235"))
    }
}
