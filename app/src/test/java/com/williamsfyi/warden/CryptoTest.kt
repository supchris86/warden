package com.williamsfyi.warden

import com.williamsfyi.warden.api.VaultwardenApi
import com.williamsfyi.warden.crypto.Totp
import com.williamsfyi.warden.crypto.WardenCrypto
import com.williamsfyi.warden.crypto.WardenCrypto.EncString
import com.williamsfyi.warden.crypto.WardenCrypto.SymmetricKey
import com.williamsfyi.warden.vault.ItemType
import com.williamsfyi.warden.vault.VaultReader
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Checked against vectors.json, made by an independent Python implementation (see tools/make-vectors.py). */
class CryptoTest {
    private val v = JSONObject(javaClass.classLoader!!.getResource("vectors.json")!!.readText())
    private fun b(s: String) = WardenCrypto.unb64(s)

    @Test fun pbkdf2MasterKeyHashAndStretch() {
        val p = v.getJSONObject("pbkdf2")
        val mk = WardenCrypto.masterKey(v.getString("password"), v.getString("email"), WardenCrypto.KdfParams(0, p.getInt("iterations")))
        assertArrayEquals(b(p.getString("masterKey")), mk)
        assertEquals(p.getString("hash"), WardenCrypto.masterPasswordHash(mk, v.getString("password")))
        val st = WardenCrypto.stretch(mk)
        assertArrayEquals(b(p.getString("encKey")), st.enc)
        assertArrayEquals(b(p.getString("macKey")), st.mac)
        // The protected user key opens with the stretched key.
        val user = WardenCrypto.decrypt(EncString.parse(v.getString("protectedUserKey")), st)
        assertArrayEquals(b(v.getString("userKey")), user)
    }

    @Test fun argon2idMasterKey() {
        val a = v.getJSONObject("argon2")
        val mk = WardenCrypto.masterKey(v.getString("password"), v.getString("email"),
            WardenCrypto.KdfParams(1, a.getInt("iterations"), a.getInt("memory"), a.getInt("parallelism")))
        assertArrayEquals(b(a.getString("masterKey")), mk)
    }

    @Test fun encStringRoundTripAndTamper() {
        val k = SymmetricKey.random()
        val e = WardenCrypto.encryptString("hello ✓", k)
        assertEquals("hello ✓", WardenCrypto.decryptString(e, k))
        val parts = e.split('|').toMutableList()
        val mac = b(parts[2]); mac[0] = (mac[0].toInt() xor 1).toByte(); parts[2] = WardenCrypto.b64(mac)
        try { WardenCrypto.decryptString(parts.joinToString("|"), k); fail("tampered value accepted") } catch (e: WardenCrypto.CryptoException) {}
        try { WardenCrypto.decryptString(e, SymmetricKey.random()); fail("wrong key accepted") } catch (e: WardenCrypto.CryptoException) {}
    }

    @Test fun readsTheWholeVault() {
        val sync = VaultReader.normalise(v.getJSONObject("sync")) as JSONObject
        val user = SymmetricKey.of(b(v.getString("userKey")))
        val keys = VaultReader.keyring(sync, user)
        assertEquals(setOf("org1"), keys.orgs.keys)
        val vault = VaultReader.vault(sync, keys)
        assertEquals(listOf("Banking"), vault.folders.map { it.name })
        assertEquals("Family", vault.organizations.single().name)

        val bank = vault.item("c1")!!
        assertEquals(ItemType.LOGIN, bank.type)
        assertEquals("Bank", bank.name)
        assertEquals("chris", bank.login!!.username)
        assertEquals("p@ss", bank.login!!.password)
        assertEquals("bank.example", bank.host)
        assertEquals("f1", bank.folderId)
        assertTrue(bank.favorite)
        assertEquals("1234", bank.fields.single().value)
        assertTrue(bank.fields.single().hidden)
        assertEquals("old", bank.passwordHistory.single().password)
        assertEquals("Line one\nline two", bank.notes)
        assertEquals(0, bank.problems)

        // An organization item with its own item key.
        val card = vault.item("c2")!!
        assertEquals("Family card", card.name)
        assertEquals("4111111111111111", card.card!!.number)
        assertEquals("Visa, *1111", card.subtitle)

        // A damaged value is counted, not fatal.
        val broken = vault.item("c3")!!
        assertEquals("Broken note", broken.name)
        assertNull(broken.notes)
        assertEquals(1, broken.problems)
    }

    @Test fun totpMatchesRfc6238() {
        // RFC 6238 appendix B, SHA-1 secret "12345678901234567890", 8 digits.
        val secret = Totp.base32("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ")
        assertEquals("12345678901234567890", String(secret))
        val spec = Totp.Spec(secret, digits = 8)
        assertEquals("94287082", Totp.code(spec, 59_000).code)
        assertEquals("07081804", Totp.code(spec, 1111111109_000).code)
        assertEquals("77737706", Totp.code(Totp.Spec("12345678901234567890123456789012".toByteArray(), "HmacSHA256", 8), 20000000000_000).code)
        val link = Totp.parse("otpauth://totp/Ex:me?secret=JBSWY3DPEHPK3PXP&issuer=Ex&period=60&digits=8")!!
        assertEquals(60, link.period); assertEquals(8, link.digits)
        assertEquals(5, Totp.code(Totp.parse("steam://JBSWY3DPEHPK3PXP")!!, 0).code.length)
        assertEquals(5, Totp.code(Totp.parse("JBSWY3DPEHPK3PXP")!!, 25_000).secondsLeft)
        assertNull(Totp.parse("not base32!"))
    }

    @Test fun serverAddresses() {
        assertEquals("https://homeassistant.tail9da346.ts.net:8443", VaultwardenApi.normaliseServer("https://homeassistant.tail9da346.ts.net:8443/#/login"))
        assertEquals("https://vault.example.com", VaultwardenApi.normaliseServer("vault.example.com/"))
        assertEquals("https://example.com/vw", VaultwardenApi.normaliseServer("https://example.com/vw/"))
        try { VaultwardenApi.normaliseServer("http://vault.example.com"); fail("http accepted") } catch (e: IllegalArgumentException) {}
    }
}
