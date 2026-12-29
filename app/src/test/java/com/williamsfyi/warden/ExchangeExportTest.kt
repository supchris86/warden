package com.williamsfyi.warden

import com.williamsfyi.warden.crypto.WardenCrypto
import com.williamsfyi.warden.passkey.WebAuthn
import com.williamsfyi.warden.vault.Card
import com.williamsfyi.warden.vault.Cxf
import com.williamsfyi.warden.vault.Export
import com.williamsfyi.warden.vault.Folder
import com.williamsfyi.warden.vault.Identity
import com.williamsfyi.warden.vault.ItemField
import com.williamsfyi.warden.vault.ItemType
import com.williamsfyi.warden.vault.ItemUri
import com.williamsfyi.warden.vault.Login
import com.williamsfyi.warden.vault.Vault
import com.williamsfyi.warden.vault.VaultItem
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Credential Exchange and the new exports (0.9). */
class ExchangeExportTest {
    private val login = VaultItem("0f8fad5b-d9cb-469f-a165-70867728950e", null, "f1", ItemType.LOGIN, "Example Bank", "Branch: Main St", true, false,
        "2026-12-20T10:00:00Z", "2026-01-01T00:00:00Z", false,
        login = Login("alex@example.com", "pa,ss\"word", "JBSWY3DPEHPK3PXP", listOf(ItemUri("https://bank.example", null), ItemUri("androidapp://com.bank.app", null)), 1, null),
        fields = listOf(ItemField("PIN", "4821", 1)))
    private val card = VaultItem("7c9e6679-7425-40de-944b-e07fc1f90ae7", null, null, ItemType.CARD, "Travel card", null, false, false, null, null, false,
        card = Card("Alex Doe", "Visa", "4111111111111111", "8", "2029", "123"))
    private val id = VaultItem("16fd2706-8baf-433b-82eb-8c7fada847da", null, null, ItemType.IDENTITY, "Home", null, false, false, null, null, false,
        identity = Identity(emptyList(), mapOf("firstName" to "Alex", "lastName" to "Doe", "address1" to "1 Main St", "city" to "Springfield",
            "postalCode" to "12345", "country" to "US", "email" to "alex@example.com", "phone" to "555-0100")))
    private val vault = Vault(listOf(login, card, id), listOf(Folder("f1", "Finance")), emptyList(), "alex@example.com", "Alex Doe")
    private val passkey = WebAuthn.Passkey(ByteArray(16) { it.toByte() }, "bank.example", "Bank", byteArrayOf(9, 9), "alex", "Alex", "UEtDUzg", 3)

    @Test fun exchangeRoundTrips() {
        val json = Cxf.export(vault, "0f8fad5b-d9cb-469f-a165-70867728950e", "alex@example.com", { if (it.id == login.id) listOf(passkey) else emptyList() })
        val root = JSONObject(json)
        assertEquals(1, root.getJSONObject("version").getInt("major"))
        val items = root.getJSONArray("accounts").getJSONObject(0).getJSONArray("items")
        assertEquals(3, items.length())
        val types = (0 until items.getJSONObject(0).getJSONArray("credentials").length()).map { items.getJSONObject(0).getJSONArray("credentials").getJSONObject(it).getString("type") }
        assertEquals(listOf("basic-auth", "totp", "passkey", "note", "custom-fields"), types)

        val plan = Cxf.read(json)
        assertEquals(listOf(ItemType.LOGIN, ItemType.CARD, ItemType.IDENTITY), plan.items.map { it.draft.type })
        val l = plan.items[0]
        assertEquals("alex@example.com", l.draft.username); assertEquals("pa,ss\"word", l.draft.password)
        assertEquals("JBSWY3DPEHPK3PXP", l.draft.totp); assertEquals("Finance", l.folder); assertTrue(l.draft.favorite)
        assertTrue("androidapp://com.bank.app" in l.draft.uris); assertEquals("Branch: Main St", l.draft.notes)
        assertEquals("4821", l.draft.fields.single().value)
        assertEquals("bank.example", l.passkeys.single().rpId); assertEquals("UEtDUzg", l.passkeys.single().key)
        val c = plan.items[1].draft
        assertEquals("4111111111111111", c.number); assertEquals("8", c.expMonth); assertEquals("2029", c.expYear)
        val i = plan.items[2].draft
        assertEquals("Alex", i.identity["firstName"]); assertEquals("Springfield", i.identity["city"]); assertEquals("alex@example.com", i.identity["email"])
        assertEquals("555-0100", i.identity["phone"])
    }

    @Test fun onlyAskedTypesGoOut() {
        val json = Cxf.export(vault, null, "a@b.c", null, setOf("basic-auth"))
        val items = JSONObject(json).getJSONArray("accounts").getJSONObject(0).getJSONArray("items")
        assertEquals(1, items.length())
    }

    @Test fun base32MatchesRfc() { assertEquals("MZXW6YTBOI", Cxf.base32("foobar".toByteArray())) }

    @Test fun csvQuotesAndLeavesOutCards() {
        val csv = Export.csv(vault).lines()
        assertEquals("folder,favorite,type,name,notes,fields,reprompt,login_uri,login_username,login_password,login_totp", csv[0])
        assertTrue(csv[1].startsWith("Finance,1,login,Example Bank,Branch: Main St,PIN: 4821,0,\"https://bank.example,androidapp://com.bank.app\",alex@example.com,\"pa,ss\"\"word\",JBSWY3DPEHPK3PXP"))
        assertEquals(3, csv.size) // header, the login, and the trailing newline
    }

    @Test fun passwordProtectedExportOpensWithThePassword() {
        val out = JSONObject(Export.passwordProtected("{\"items\":[]}", "correct horse", salt = "c2FsdHNhbHQ="))
        assertTrue(out.getBoolean("passwordProtected")); assertEquals(600000, out.getInt("kdfIterations"))
        val key = Export.protectedKey("correct horse", out.getString("salt"), out.getInt("kdfIterations"))
        assertEquals("{\"items\":[]}", WardenCrypto.decryptString(out.getString("data"), key))
    }

    @Test fun accountExportKeepsItemsEncrypted() {
        val k = WardenCrypto.SymmetricKey.random()
        val sync = JSONObject("""{"folders":[{"id":"f1","name":"2.a|b|c","object":"folder"}],"ciphers":[
            {"id":"x","organizationId":null,"type":1,"name":"2.n|n|n","object":"cipherDetails","edit":true},
            {"id":"y","organizationId":"org","type":1,"name":"2.o|o|o"},
            {"id":"z","organizationId":null,"type":1,"name":"2.d|d|d","deletedDate":"2026-01-01T00:00:00Z"}]}""")
        val out = JSONObject(Export.accountEncrypted(sync, k))
        assertTrue(out.getBoolean("encrypted"))
        val items = out.getJSONArray("items")
        assertEquals(1, items.length()); assertEquals("2.n|n|n", items.getJSONObject(0).getString("name"))
        assertTrue(!items.getJSONObject(0).has("edit"))
        WardenCrypto.decryptString(out.getString("encKeyValidation_DO_NOT_EDIT"), k)
    }
}
