/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden

import com.williamsfyi.warden.api.TailscaleDns
import com.williamsfyi.warden.crypto.WardenCrypto
import com.williamsfyi.warden.passkey.WebAuthn
import com.williamsfyi.warden.vault.Generator
import com.williamsfyi.warden.vault.ItemDraft
import com.williamsfyi.warden.vault.ItemField
import com.williamsfyi.warden.vault.ItemType
import com.williamsfyi.warden.vault.Keyring
import com.williamsfyi.warden.vault.VaultReader
import com.williamsfyi.warden.vault.VaultWriter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

class FeaturesTest {
    private val user = WardenCrypto.SymmetricKey.random()
    private val keys = Keyring(user, emptyMap())

    private fun asServer(request: JSONObject, id: String = "11111111-2222-3333-4444-555555555555"): JSONObject =
        VaultReader.normalise(JSONObject(request.toString()).put("id", id).put("revisionDate", "2026-12-27T00:00:00Z")) as JSONObject

    @Test fun newLoginRoundTrips() {
        val draft = ItemDraft(type = ItemType.LOGIN, name = "Example", username = "me@example.com", password = "pw1",
            totp = "JBSWY3DPEHPK3PXP", uris = listOf("example.com", ""), notes = "hello",
            fields = listOf(ItemField("PIN", "1234", 1), ItemField("Remember", "true", 2)), favorite = true)
        val req = VaultWriter.request(draft, null, user, null)
        assertTrue(req.getString("name").startsWith("2."))
        assertEquals(1, req.getJSONObject("login").getJSONArray("uris").length())
        val item = VaultReader.item(asServer(req), keys)!!
        assertEquals("Example", item.name)
        assertEquals("me@example.com", item.login!!.username)
        assertEquals("pw1", item.login!!.password)
        assertEquals("example.com", item.login!!.uris.single().uri)
        assertEquals(listOf("PIN", "Remember"), item.fields.map { it.name })
        assertTrue(item.favorite)
        assertEquals(0, item.problems)
    }

    @Test fun editKeepsHistoryAndPasskeys() {
        val first = asServer(VaultWriter.request(ItemDraft(name = "Site", password = "old", uris = listOf("a.com")), null, user, null))
        first.getJSONObject("login").put("fido2Credentials", JSONArray().put(JSONObject().put("rpId", "kept")))
        val before = VaultReader.item(first, keys)!!
        val req = VaultWriter.request(ItemDraft.of(before).copy(password = "new"), first, user, before)
        assertEquals("2026-12-27T00:00:00Z", req.getString("lastKnownRevisionDate"))
        assertTrue(!req.has("id") && !req.has("revisionDate"))
        assertEquals("kept", req.getJSONObject("login").getJSONArray("fido2Credentials").getJSONObject(0).getString("rpId"))
        val after = VaultReader.item(asServer(req), keys)!!
        assertEquals("new", after.login!!.password)
        assertEquals("old", after.passwordHistory.single().password)
    }

    @Test fun itemKeyIsUsedForEdits() {
        val itemKey = WardenCrypto.SymmetricKey.random()
        val raw = asServer(VaultWriter.request(ItemDraft(name = "Keyed"), null, itemKey, null))
            .put("key", WardenCrypto.encrypt(itemKey.toBytes(), user).toString())
        val k = VaultWriter.keyFor(raw, keys)!!
        assertArrayEquals(itemKey.toBytes(), k.toBytes())
        assertEquals("Keyed", VaultReader.item(raw, keys)!!.name)
    }

    @Test fun generator() {
        val p = Generator.password(Generator.PasswordOptions(length = 30))
        assertEquals(30, p.length)
        assertTrue(p.any { it.isDigit() } && p.any { it.isUpperCase() } && p.any { it.isLowerCase() } && p.any { !it.isLetterOrDigit() })
        assertTrue(p.none { it in "Il1O0o" })
        val words = listOf("alpha", "bravo", "charlie", "delta")
        val phrase = Generator.passphrase(Generator.PassphraseOptions(words = 4), words)
        assertEquals(4, phrase.split("-").size)
        assertNotEquals(p, Generator.password(Generator.PasswordOptions(length = 30)))
    }

    @Test fun passkeyCreateThenSignIn() {
        val create = JSONObject()
            .put("challenge", "Y2hhbGxlbmdl")
            .put("rp", JSONObject().put("id", "example.com").put("name", "Example"))
            .put("user", JSONObject().put("id", "dXNlcg").put("name", "me").put("displayName", "Me"))
            .put("pubKeyCredParams", JSONArray().put(JSONObject().put("type", "public-key").put("alg", -7)))
        val created = WebAuthn.create(create.toString(), "https://example.com", null, user)
        val res = JSONObject(created.responseJson)
        val passkey = WebAuthn.decrypt(created.stored, user)!!
        assertEquals("example.com", passkey.rpId)
        assertEquals(res.getString("id"), WebAuthn.b64u(passkey.credentialId))
        assertEquals(passkey.credentialId.size, WebAuthn.idToBytes(WebAuthn.idToString(passkey.credentialId)).size)

        val get = JSONObject().put("challenge", "c2lnbmlu").put("rpId", "example.com")
        val a = JSONObject(WebAuthn.assert(get.toString(), passkey, "https://example.com", null)).getJSONObject("response")
        val authData = WebAuthn.unb64u(a.getString("authenticatorData"))
        val clientData = WebAuthn.unb64u(a.getString("clientDataJSON"))
        assertEquals("webauthn.get", JSONObject(String(clientData)).getString("type"))
        val pub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(WebAuthn.unb64u(res.getJSONObject("response").getString("publicKey"))))
        val ok = Signature.getInstance("SHA256withECDSA").apply { initVerify(pub); update(authData + WardenCrypto.sha256(clientData)) }
            .verify(WebAuthn.unb64u(a.getString("signature")))
        assertTrue(ok)
        assertArrayEquals(WardenCrypto.sha256("example.com".toByteArray()), authData.copyOfRange(0, 32))
    }

    @Test fun dnsAnswer() {
        val q = TailscaleDns.question(0x1234, "vault.tail9.ts.net", 1)
        // The question, then one answer: a pointer to the name, type A, class IN, TTL, 4 bytes 100.64.0.7.
        val answer = byteArrayOf(0xc0.toByte(), 0x0c, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 100, 64, 0, 7)
        val msg = q.copyOf().also { it[2] = 0x81.toByte(); it[3] = 0x80.toByte(); it[7] = 1 } + answer
        val out = TailscaleDns.answers(msg, 0x1234, "vault.tail9.ts.net")
        assertEquals("100.64.0.7", out.single().hostAddress)
    }
}
