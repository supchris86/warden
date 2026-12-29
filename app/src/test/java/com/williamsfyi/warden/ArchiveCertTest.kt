package com.williamsfyi.warden

import com.williamsfyi.warden.api.ClientCerts
import com.williamsfyi.warden.crypto.WardenCrypto
import com.williamsfyi.warden.vault.ItemDraft
import com.williamsfyi.warden.vault.ItemType
import com.williamsfyi.warden.vault.Keyring
import com.williamsfyi.warden.vault.VaultReader
import com.williamsfyi.warden.vault.VaultWriter
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The archive and client certificates (0.10). */
class ArchiveCertTest {
    private val user = WardenCrypto.SymmetricKey.random()
    private val keys = Keyring(user, emptyMap())
    private fun asServer(request: JSONObject): JSONObject =
        VaultReader.normalise(JSONObject(request.toString()).put("id", "11111111-2222-3333-4444-555555555555").put("revisionDate", "2026-12-27T00:00:00Z")) as JSONObject

    @Test fun archivedItemsAreKeptButNotActive() {
        val raw = asServer(VaultWriter.request(ItemDraft(type = ItemType.LOGIN, name = "Old bank"), null, user, null)).put("archivedDate", "2026-12-28T10:00:00Z")
        val item = VaultReader.item(raw, keys)!!
        assertTrue(item.archived); assertFalse(item.deleted); assertFalse(item.active)
        val plain = VaultReader.item(JSONObject(raw.toString()).put("archivedDate", JSONObject.NULL), keys)!!
        assertFalse(plain.archived); assertTrue(plain.active)
    }

    @Test fun editsKeepTheArchiveDateButClonesDont() {
        val raw = asServer(VaultWriter.request(ItemDraft(type = ItemType.LOGIN, name = "Old bank"), null, user, null)).put("archivedDate", "2026-12-28T10:00:00Z")
        val item = VaultReader.item(raw, keys)!!
        val edit = VaultWriter.request(ItemDraft.of(item).copy(name = "Old bank (closed)"), raw, user, item)
        assertEquals("2026-12-28T10:00:00Z", edit.getString("archivedDate"))
        val clone = VaultWriter.request(ItemDraft.of(item).copy(id = null, name = "Copy"), raw, user, null)
        assertFalse(clone.has("archivedDate"))
    }

    private fun resource(name: String) = javaClass.classLoader!!.getResourceAsStream(name)!!.readBytes()

    @Test fun readsACertificateFile() {
        val (key, chain) = ClientCerts.readP12(resource("test-client.p12"), "test-pass".toCharArray())
        assertEquals("EC", key.algorithm)
        assertEquals("Warden test device", ClientCerts.subjectOf(chain.first()))
    }

    @Test fun explainsBadCertificateFiles() {
        try { ClientCerts.readP12(resource("test-client.p12"), "wrong".toCharArray()); fail() }
        catch (e: ClientCerts.CertException) { assertTrue(e.message!!, e.message!!.contains("password")) }
        try { ClientCerts.readP12(resource("test-nokey.p12"), "x".toCharArray()); fail() }
        catch (e: ClientCerts.CertException) { assertTrue(e.message!!, e.message!!.contains("no private key")) }
        try { ClientCerts.readP12("not a certificate".toByteArray(), "x".toCharArray()); fail() }
        catch (e: ClientCerts.CertException) { assertTrue(e.message!!, e.message!!.contains(".p12")) }
    }

    @Test fun keyTypesAndServerHints() {
        assertTrue(ClientCerts.typeMatches("EC", "EC")); assertTrue(ClientCerts.typeMatches("RSA", "RSA"))
        assertTrue(ClientCerts.typeMatches("EC_EC", "EC")); assertFalse(ClientCerts.typeMatches("RSA", "EC"))
        assertTrue(ClientCerts.looksRequired("<center>No required SSL certificate was sent</center>"))
        assertTrue(ClientCerts.looksRequired("Read error: ssl=0x7: Failure in SSL library, usually a protocol error\nerror:10000074:SSL routines:OPENSSL_internal:TLSV13_ALERT_CERTIFICATE_REQUIRED"))
        assertFalse(ClientCerts.looksRequired("Trust anchor for certification path not found."))
    }
}
