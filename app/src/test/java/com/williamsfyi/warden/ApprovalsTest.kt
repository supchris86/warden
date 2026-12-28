package com.williamsfyi.warden

import com.williamsfyi.warden.api.MsgPack
import com.williamsfyi.warden.api.SignalR
import com.williamsfyi.warden.crypto.WardenCrypto
import com.williamsfyi.warden.vault.AuthRequest
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.time.Instant

class ApprovalsTest {
    private val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    @Test fun userKeyIsWrappedForTheRequestingDevice() {
        val user = WardenCrypto.SymmetricKey(ByteArray(32) { it.toByte() }, ByteArray(32) { (it + 64).toByte() })
        val enc = WardenCrypto.encryptRsa(user.toBytes(), pair.public.encoded)
        assertTrue(enc.startsWith("4."))
        val back = WardenCrypto.decryptRsa(WardenCrypto.EncString.parse(enc), pair.private.encoded)
        assertArrayEquals(user.toBytes(), back)
    }

    private fun json(approved: Any? = JSONObject.NULL, created: Instant = Instant.now()) = JSONObject()
        .put("id", "req-1").put("publicKey", WardenCrypto.b64(pair.public.encoded))
        .put("requestDeviceType", "ChromeBrowser").put("requestDeviceTypeValue", 9)
        .put("requestDeviceIdentifier", "dev-9").put("requestIpAddress", "100.64.0.7")
        .put("creationDate", created.toString()).put("requestApproved", approved).put("origin", "vault.example")

    @Test fun parsesRequestsAndKnowsWhichArePending() {
        val list = AuthRequest.listFromJson(JSONObject().put("data", org.json.JSONArray().put(json()).put(json(true))))
        assertEquals(2, list.size)
        val r = list[0]
        assertEquals("req-1", r.id); assertEquals("100.64.0.7", r.ip); assertNull(r.approved)
        assertTrue(r.pending); assertFalse(list[1].pending)
        assertTrue(r.device.isNotBlank())
        val old = AuthRequest.fromJson(json(created = Instant.now().minusSeconds(16 * 60)))!!
        assertTrue(old.expired); assertFalse(old.pending)
    }

    @Test fun approveSendsTheWrappedKeyAndDenySendsNone() {
        val r = AuthRequest.fromJson(json())!!
        val user = WardenCrypto.SymmetricKey(ByteArray(32) { 1 }, ByteArray(32) { 2 })
        val yes = AuthRequest.response(r, user, "phone-1", true)
        assertTrue(yes.getBoolean("requestApproved")); assertEquals("phone-1", yes.getString("deviceIdentifier"))
        assertArrayEquals(user.toBytes(), WardenCrypto.decryptRsa(WardenCrypto.EncString.parse(yes.getString("key")), pair.private.encoded))
        val no = AuthRequest.response(r, null, "phone-1", false)
        assertFalse(no.getBoolean("requestApproved")); assertEquals("", no.getString("key"))
    }

    @Test fun readsSignalRMessagePackInvocations() {
        // [1, {}, null, "ReceiveMessage", [{"ContextId": "x", "Type": 15, "Payload": {"Id": "req-1"}}]]
        val msg = byteArrayOf(0x95.toByte(), 0x01, 0x80.toByte(), 0xC0.toByte(), 0xAE.toByte()) + "ReceiveMessage".toByteArray() +
            byteArrayOf(0x91.toByte(), 0x83.toByte(), 0xA9.toByte()) + "ContextId".toByteArray() + byteArrayOf(0xA1.toByte()) + "x".toByteArray() +
            byteArrayOf(0xA4.toByte()) + "Type".toByteArray() + byteArrayOf(0x0F) +
            byteArrayOf(0xA7.toByte()) + "Payload".toByteArray() + byteArrayOf(0x81.toByte(), 0xA2.toByte()) + "Id".toByteArray() +
            byteArrayOf(0xA5.toByte()) + "req-1".toByteArray()
        val framed = SignalR.frame(msg) + SignalR.frame(byteArrayOf(0x91.toByte(), 0x06))
        val parts = SignalR.split(framed)
        assertEquals(2, parts.size)
        val v = MsgPack.read(parts[0]) as List<*>
        assertEquals(1L, (v[0] as Number).toLong())
        assertEquals("ReceiveMessage", v[3])
        val update = (v[4] as List<*>)[0] as Map<*, *>
        assertEquals(15L, (update["Type"] as Number).toLong())
        assertEquals("req-1", (update["Payload"] as Map<*, *>)["Id"])
        assertEquals(6L, ((MsgPack.read(parts[1]) as List<*>)[0] as Number).toLong())
    }
}
