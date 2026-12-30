package com.williamsfyi.warden

import com.williamsfyi.warden.ui.shareText
import com.williamsfyi.warden.vault.Card
import com.williamsfyi.warden.vault.ItemField
import com.williamsfyi.warden.vault.ItemType
import com.williamsfyi.warden.vault.ItemUri
import com.williamsfyi.warden.vault.Login
import com.williamsfyi.warden.vault.Templates
import com.williamsfyi.warden.vault.VaultItem
import com.williamsfyi.warden.vault.Watchtower
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Item types, Watchtower and sharing (0.12). */
class OnePasswordFeaturesTest {
    private fun item(id: String, type: ItemType, name: String = id, login: Login? = null, card: Card? = null, fields: List<ItemField> = emptyList(), notes: String? = null) =
        VaultItem(id, null, null, type, name, notes, false, false, null, null, false, login = login, card = card, fields = fields)
    private fun login(id: String, pw: String, uri: String, user: String = "me", totp: String? = null) =
        item(id, ItemType.LOGIN, login = Login(user, pw, totp, listOf(ItemUri(uri, null)), 0, null))

    @Test fun templatesAreRecognisedByTheirFields() {
        val wifi = Templates.all.first { it.id == "wifi" }.draft()
        assertEquals(ItemType.NOTE, wifi.type); assertEquals(listOf("Network name", "Password", "Security"), wifi.fields.map { it.name })
        assertEquals(1, wifi.fields[1].type) // the password is hidden
        val made = item("w", ItemType.NOTE, fields = listOf(ItemField("Network name", "Home", 0), ItemField("Password", "x", 1)))
        assertEquals("wifi", Templates.of(made)?.id)
        assertNull(Templates.of(item("n", ItemType.NOTE, fields = listOf(ItemField("Colour", "red", 0), ItemField("Size", "L", 0)))))
        assertNull(Templates.of(item("i", ItemType.IDENTITY, fields = listOf(ItemField("Network name", "Home", 0), ItemField("Password", "x", 1)))))
    }

    @Test fun watchtowerFindsMore() {
        val items = listOf(
            login("a", "Tr0ub4dor&3-horse-battery-staple", "https://github.com/login"),
            login("b", "Tr0ub4dor&3-horse-battery-staple-2", "http://shop.example.com"),
            login("c", "Ae9!kq2#Lm7\$zP4w", "http://192.168.1.1"),
            login("d", "Xy7#pQ2!vB9\$kL4m", "https://github.com", totp = "otpauth://x"),
            login("e", "Zz8#pQ2!vB9\$kL4m", "https://www.github.com/x"),
            item("card", ItemType.CARD, card = Card("Me", "Visa", "4111", "1", "2027", "1")),
        )
        val r = Watchtower.report(items, twoFactorSites = setOf("github.com"), today = 2026 to 12)
        assertEquals(listOf("a", "e"), r.inactive2fa.map { it.id })     // d already has a code
        assertEquals(listOf("b"), r.unsecured.map { it.id })            // the router on the home network is fine
        assertEquals("Expires 01/2027", r.expiring.single().second)
        assertEquals(listOf(listOf("a", "d", "e")), r.duplicates.map { g -> g.map { it.id } })
        assertTrue(r.score in 0..99)
        assertEquals(100, Watchtower.report(emptyList()).score)
        assertEquals("Expired", Watchtower.expiry(item("x", ItemType.CARD, card = Card(null, null, null, "11", "26", null)), 2026 to 12))
        assertTrue(Watchtower.offers2fa("accounts.google.com", setOf("google.com"))); assertFalse(Watchtower.offers2fa("com", setOf("google.com")))
        assertEquals(setOf("github.com", "githubusercontent.com"),
            Watchtower.parseDirectory("""[["GitHub",{"domain":"github.com","additional-domains":["githubusercontent.com"]}]]"""))
    }

    @Test fun sharedTextLeavesOutTheSecretsYouDidntPick() {
        val i = item("s", ItemType.LOGIN, "Netflix", login = Login("me@x.com", "pw1", "otpauth://k", listOf(ItemUri("https://netflix.com", null), ItemUri("androidapp://com.netflix", null)), 0, null), notes = "family plan")
        val t = shareText(i, includeNotes = false, includeTotp = false)
        assertTrue(t.contains("Password: pw1")); assertTrue(t.contains("Website: https://netflix.com"))
        assertFalse(t.contains("androidapp")); assertFalse(t.contains("otpauth")); assertFalse(t.contains("family plan"))
        assertTrue(shareText(i, includeNotes = true, includeTotp = true).let { it.contains("family plan") && it.contains("2-step key") })
    }
}
