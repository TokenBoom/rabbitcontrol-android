package com.rabbitcontrol.android.core.session

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanPeerCodecTest {
    @Test
    fun parsesUnsignedHighBitInstanceIdWithoutSignedOverflow() {
        val parsed = LanPeerCodec.parseTxt(
            mapOf(
                "v" to "1".toByteArray(),
                "iid" to "8000000000000001".toByteArray(),
                "n" to "小米手机".toByteArray(),
                "pw" to "1".toByteArray(),
                "did" to "123456789".toByteArray(),
            ),
        )

        assertEquals(0x8000000000000001uL, parsed!!.instanceId)
        assertEquals("小米手机", parsed.name)
        assertTrue(parsed.requiresPassword)
        assertEquals("123456789", parsed.deviceId)
    }

    @Test
    fun serializesHighBitInstanceIdAsUnsignedDecimalNumber() {
        val instanceId = "ffffffffffffffff".toULong(16)
        val json = LanPeerCodec.toJson(
            LanPeer(
                instanceId = instanceId,
                name = "Android",
                addresses = listOf("192.168.1.20:9901", "[fd00::20]:9901"),
                requiresPassword = true,
                deviceId = "123456789",
            ),
        )

        val raw = JSONObject(json)
        // JSONObject cannot expose the full u64 numerically, so assert the raw token.
        assertTrue(json.contains("\"instance_id\":18446744073709551615"))
        assertFalse(json.contains("\"instance_id\":-1"))
        assertEquals("192.168.1.20:9901", raw.getString("addr"))
        assertEquals(2, raw.getJSONArray("addrs").length())
        assertTrue(raw.getBoolean("requires_password"))
    }

    @Test
    fun rejectsMalformedOrIncompatibleTxtRecords() {
        assertNull(LanPeerCodec.parseTxt(mapOf("v" to "2".toByteArray(), "iid" to "0000000000000001".toByteArray())))
        assertNull(LanPeerCodec.parseTxt(mapOf("v" to "1".toByteArray(), "iid" to "xyz".toByteArray())))
        assertNull(LanPeerCodec.parseTxt(mapOf("iid" to "0000000000000001".toByteArray())))

        val parsed = LanPeerCodec.parseTxt(
            mapOf(
                "v" to "1".toByteArray(),
                "iid" to "0000000000000001".toByteArray(),
                "pw" to "0".toByteArray(),
                "did" to "bad".toByteArray(),
            ),
        )!!
        assertFalse(parsed.requiresPassword)
        assertNull(parsed.deviceId)
    }
}
