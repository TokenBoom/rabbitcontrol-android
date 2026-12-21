package com.rabbitcontrol.android.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceCredentialStoreTest {
    private val vault = MemoryStore()
    private val box = FakeBox("new")
    private val legacyVault = MemoryStore()
    private val legacyBox = FakeBox("old")
    private fun store() = DeviceCredentialStore(vault, box, legacyVault, legacyBox)

    private fun legacyEntry(rawId: String, payload: String) {
        legacyVault.put("pw_$rawId", legacyBox.seal(payload, rawId.toByteArray()))
    }

    @Test fun oneCredentialPerDeviceHoweverItsCodeIsWritten() {
        val store = store()
        assertTrue(store.save("604-928-235", "hunter2", " alice "))
        assertEquals(SavedDeviceCredential("hunter2", "alice"), store.load("604 928 235"))
        assertTrue(store.hasPassword(" 604928235 "))
        assertEquals(setOf("604928235"), store.saved.value)
        assertEquals(setOf("pw_604928235"), vault.map.keys)
        // Sealed by the box, bound to the canonical key.
        assertTrue(vault.map.getValue("pw_604928235").startsWith("new0|604928235|"))

        assertTrue(store.save("604928235", "changed"))
        assertEquals(SavedDeviceCredential("changed", null), store.load("604928235"))
        assertNull(store.load("123456789"))
        assertFalse(store.hasPassword("123456789"))
    }

    @Test fun rejectsWhatCoreWouldReject() {
        val store = store()
        assertFalse(store.save("604928235", ""))
        assertFalse(store.save("604928235", "x".repeat(513)))
        assertTrue(store.save("604928235", "x".repeat(512)))
        assertFalse(store.save("  ", "pw"))
        assertFalse(store.save("bad\nid", "pw"))
        box.broken = true
        assertFalse(store.save("123456789", "pw"))
        assertEquals(setOf("604928235"), store.saved.value)
    }

    @Test fun anEntryMovedToAnotherDeviceDoesNotOpen() {
        val store = store()
        store.save("604928235", "hunter2")
        vault.put("pw_123456789", vault.map.getValue("pw_604928235"))
        assertNull(store().load("123456789"))
    }

    @Test fun terminalPasswordsFromOlderBuildsAreFoundAndMoved() {
        legacyEntry("604928235", """{"password":"old-pw","username":"bob"}""")
        legacyEntry("192.168.1.9:9901", """{"password":"lan-pw"}""")
        val store = store()
        assertEquals(setOf("604928235", "192.168.1.9:9901"), store.saved.value)
        assertTrue(store.hasPassword("604-928-235"))

        assertEquals(SavedDeviceCredential("old-pw", "bob"), store.load("604-928-235"))
        assertEquals(setOf("pw_192.168.1.9:9901"), legacyVault.map.keys)
        assertEquals(setOf("pw_604928235"), vault.map.keys)
        assertEquals(SavedDeviceCredential("old-pw", "bob"), store().load("604928235"))
        assertEquals(setOf("604928235", "192.168.1.9:9901"), store.saved.value)
    }

    @Test fun olderBuildsMayHaveKeptTheCodeAsTyped() {
        legacyEntry("604 928 235", """{"password":"typed"}""")
        val store = store()
        assertEquals(setOf("604928235"), store.saved.value)
        assertEquals("typed", store.load("604928235")?.password)
        assertTrue(legacyVault.map.isEmpty())
    }

    @Test fun savingReplacesAnOlderEntryInsteadOfShadowingIt() {
        legacyEntry("604928235", """{"password":"old-pw"}""")
        val store = store()
        assertTrue(store.save("604928235", "new-pw"))
        assertTrue(legacyVault.map.isEmpty())
        assertEquals("new-pw", store.load("604928235")?.password)
    }

    @Test fun unlockOnConnectNeedsASavedPassword() {
        val store = store()
        assertFalse(store.setAutoUnlock("604928235", true))
        assertFalse(store.isAutoUnlockEnabled("604928235"))
        store.save("604928235", "hunter2")
        assertTrue(store.setAutoUnlock("604-928-235", true))
        assertTrue(store.isAutoUnlockEnabled("604 928 235"))
        assertEquals(setOf("604928235"), store.autoUnlock.value)
        assertEquals(setOf("604928235"), store().autoUnlock.value)
        assertTrue(store.setAutoUnlock("604928235", false))
        assertFalse(store.isAutoUnlockEnabled("604928235"))
        assertTrue(store.hasPassword("604928235"))
    }

    @Test fun atMostSixtyFourDevicesKeepTheSwitchOn() {
        val store = store()
        val ids = (0 until 65).map { (100_000_000 + it).toString() }
        ids.forEach { id ->
            store.save(id, "pw")
            assertTrue(store.setAutoUnlock(id, true))
        }
        // Core drops the smallest key first.
        assertEquals(ids.drop(1).toSet(), store.autoUnlock.value)
        assertTrue(store.setAutoUnlock(ids[5], true))
        assertEquals(ids.drop(1).toSet(), store.autoUnlock.value)
        assertTrue(store.hasPassword(ids[0]))
    }

    @Test fun clearingADeviceRemovesItsPasswordSwitchAndOlderEntry() {
        legacyEntry("123456789", """{"password":"old-pw"}""")
        val store = store()
        store.save("604928235", "hunter2")
        store.setAutoUnlock("604928235", true)
        store.clear("604-928-235")
        store.clear("123456789")
        assertTrue(vault.map.isEmpty())
        assertTrue(legacyVault.map.isEmpty())
        assertTrue(store.saved.value.isEmpty())
        assertTrue(store.autoUnlock.value.isEmpty())
        assertNull(store.load("604928235"))
    }

    @Test fun clearingEverythingAlsoDestroysTheKeys() {
        legacyEntry("123456789", """{"password":"old-pw"}""")
        val store = store()
        store.save("604928235", "hunter2")
        store.setAutoUnlock("604928235", true)
        val sealed = vault.map.getValue("pw_604928235")
        store.clearAll()
        assertTrue(vault.map.isEmpty())
        assertTrue(legacyVault.map.isEmpty())
        assertTrue(store.saved.value.isEmpty())
        assertTrue(store.autoUnlock.value.isEmpty())
        // Even a copy of the old ciphertext is useless once the key is gone.
        vault.put("pw_604928235", sealed)
        assertNull(store().load("604928235"))
        assertTrue(store.save("604928235", "again"))
        assertEquals("again", store.load("604928235")?.password)
    }
}
