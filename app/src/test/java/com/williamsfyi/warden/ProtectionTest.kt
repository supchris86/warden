package com.williamsfyi.warden

import com.williamsfyi.warden.crypto.WardenCrypto
import com.williamsfyi.warden.vault.Export
import com.williamsfyi.warden.vault.ItemType
import com.williamsfyi.warden.vault.ItemUri
import com.williamsfyi.warden.vault.Login
import com.williamsfyi.warden.vault.Outbox
import com.williamsfyi.warden.vault.PasswordChange
import com.williamsfyi.warden.vault.Travel
import com.williamsfyi.warden.vault.VaultItem
import com.williamsfyi.warden.watch.WristCodes
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Offline changes, travel mode, codes on the watch, password changes and backups (0.11). */
class ProtectionTest {
    private fun req(name: String, rev: String? = null) = JSONObject().put("type", 1).put("name", name).apply { rev?.let { put("lastKnownRevisionDate", it) } }

    @Test fun offlineChangesFoldTogether() {
        var ops = Outbox.add(emptyList(), Outbox.Op.Save("a", false, req("2.one|x|y", "2026-12-01T00:00:00Z")))
        ops = Outbox.add(ops, Outbox.Op.Save("a", false, req("2.two|x|y", "2026-12-29T10:00:00Z")))
        assertEquals(1, ops.size)
        val s = ops.single() as Outbox.Op.Save
        assertEquals("2.two|x|y", s.request.getString("name"))
        // The server still has the revision the first edit started from.
        assertEquals("2026-12-01T00:00:00Z", s.request.getString("lastKnownRevisionDate"))

        val local = Outbox.newLocalId()
        ops = Outbox.add(ops, Outbox.Op.Save(local, true, req("2.new|x|y", "2026-12-29T10:00:00Z")))
        assertFalse((ops.last() as Outbox.Op.Save).request.has("lastKnownRevisionDate"))
        ops = Outbox.add(ops, Outbox.Op.Archive(local, true))
        ops = Outbox.add(ops, Outbox.Op.Trash(local))
        assertEquals(listOf("a"), ops.map { it.id }) // a new item trashed before it reached the server is just forgotten

        ops = Outbox.add(ops, Outbox.Op.Archive("b", true))
        ops = Outbox.add(ops, Outbox.Op.Archive("b", false))
        assertEquals(false, (ops.last() as Outbox.Op.Archive).archive)
        assertEquals(Outbox.write(ops), Outbox.write(Outbox.read(Outbox.write(ops))))
    }

    @Test fun localCopyLooksLikeTheServersAnswer() {
        val prev = JSONObject().put("id", "a").put("name", "old").put("creationDate", "2025-01-01T00:00:00Z").put("organizationId", JSONObject.NULL)
        val c = Outbox.localCipher("a", req("new", "x"), prev)
        assertEquals("new", c.getString("name")); assertEquals("2025-01-01T00:00:00Z", c.getString("creationDate"))
        assertTrue(c.getBoolean(Outbox.LOCAL_FLAG)); assertFalse(c.has("lastKnownRevisionDate"))
        assertTrue(Outbox.locallyArchived(c, true).has("archivedDate"))
    }

    @Test fun travelModeKeepsOnlyChosenFolders() {
        val sync = JSONObject()
            .put("folders", JSONArray().put(JSONObject().put("id", "f1").put("name", "Travel")).put(JSONObject().put("id", "f2").put("name", "Banking")))
            .put("collections", JSONArray().put(JSONObject().put("id", "c1")))
            .put("ciphers", JSONArray()
                .put(JSONObject().put("id", "1").put("folderId", "f1"))
                .put(JSONObject().put("id", "2").put("folderId", "f2"))
                .put(JSONObject().put("id", "3").put("folderId", JSONObject.NULL))
                .put(JSONObject().put("id", "4").put("organizationId", "o1")))
        val out = Travel.apply(sync, Travel.Settings(true, setOf("f1"), noFolder = true, organizations = false))
        val ids = (0 until out.getJSONArray("ciphers").length()).map { out.getJSONArray("ciphers").getJSONObject(it).getString("id") }
        assertEquals(listOf("1", "3"), ids)
        assertEquals(1, out.getJSONArray("folders").length()); assertEquals(0, out.getJSONArray("collections").length())
    }

    private fun login(uris: List<String>, totp: String? = null) = VaultItem("i", null, null, ItemType.LOGIN, "Bank", null, false, false, null, null, false,
        login = Login("me", "pw", totp, uris.map { ItemUri(it, null) }, 0, null))

    @Test fun watchCodesShowTheNextOneToo() {
        val l = WristCodes.lines(listOf(login(emptyList(), "JBSWY3DPEHPK3PXP")), now = 59_000L).single()
        assertEquals(1, l.secondsLeft); assertEquals(7, l.code.length); assertEquals(' ', l.code[3])
        assertTrue(l.code != l.next)
        assertEquals("123 456", WristCodes.group("123456")); assertEquals("12345678", WristCodes.group("12345678"))
    }

    @Test fun changePasswordGoesToTheSitesWellKnownPage() {
        assertEquals("https://bank.example/.well-known/change-password", PasswordChange.changeUrl(login(listOf("androidapp://com.bank", "https://bank.example/login"))))
        assertEquals("https://shop.example/.well-known/change-password", PasswordChange.changeUrl(login(listOf("shop.example"))))
        assertNull(PasswordChange.changeUrl(login(listOf("androidapp://com.bank"))))
    }

    @Test fun backupsOpenWithTheBackupPassword() {
        val salt = WardenCrypto.b64(WardenCrypto.randomBytes(16))
        val key = Export.protectedKey("backup pass!", salt, Export.PROTECTED_ITERATIONS)
        val out = JSONObject(Export.protectedWith("{\"items\":[]}", key, salt))
        val again = Export.protectedKey("backup pass!", out.getString("salt"), out.getInt("kdfIterations"))
        assertEquals("{\"items\":[]}", WardenCrypto.decryptString(out.getString("data"), again))
    }

    @Test fun webDavFolderAddresses() {
        assertEquals("https://cloud.example.com/remote.php/dav/files/me/Warden%20backups/",
            com.williamsfyi.warden.backup.WebDav.normalise("https://cloud.example.com/remote.php/dav/files/me/Warden backups"))
        assertEquals("https://nas.local/backups/", com.williamsfyi.warden.backup.WebDav.normalise("nas.local/backups/"))
        assertEquals("https://x.example/a%20b/", com.williamsfyi.warden.backup.WebDav.normalise("https://x.example/a%20b"))
    }
}
