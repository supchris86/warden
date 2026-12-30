package com.williamsfyi.warden

import androidx.compose.ui.graphics.Color
import com.williamsfyi.warden.ui.Markdown
import com.williamsfyi.warden.ui.wifiQrText
import com.williamsfyi.warden.vault.Generator
import com.williamsfyi.warden.vault.ItemField
import com.williamsfyi.warden.vault.ItemType
import com.williamsfyi.warden.vault.ItemUri
import com.williamsfyi.warden.vault.Login
import com.williamsfyi.warden.vault.VaultItem
import com.williamsfyi.warden.vault.Watchtower
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Watchtower extras, Wi-Fi QR, Markdown notes and PINs (0.13). */
class MoreOnePasswordTest {
    private fun login(id: String, uri: String, changed: String?, created: String = "2020-01-01T00:00:00Z", passkeys: Int = 0) =
        VaultItem(id, null, null, ItemType.LOGIN, id, null, false, false, created, created, false,
            login = Login("me", "pw", null, listOf(ItemUri(uri, null)), passkeys, changed))

    @Test fun compromisedAndPasskeySites() {
        val breaches = Watchtower.parseBreaches("""[
            {"Name":"Shop","Title":"Shop","Domain":"shop.example","AddedDate":"2025-06-01T00:00:00Z","IsVerified":true},
            {"Name":"Fake","Title":"Fake","Domain":"fake.example","AddedDate":"2025-06-01T00:00:00Z","IsVerified":true,"IsFabricated":true}]""")
        assertEquals(listOf("shop.example"), breaches.map { it.domain })
        assertEquals("Shop", Watchtower.compromisedBy(login("old", "https://www.shop.example/login", "2024-01-01T00:00:00Z"), breaches)?.name)
        assertNull(Watchtower.compromisedBy(login("new", "https://shop.example", "2025-09-01T00:00:00Z"), breaches))
        // No password date: the item's own date counts.
        assertEquals("Shop", Watchtower.compromisedBy(login("undated", "https://shop.example", null), breaches)?.name)
        val r = Watchtower.report(listOf(login("a", "https://github.com", null), login("b", "https://github.com/x", null, passkeys = 1)),
            passkeySites = setOf("github.com"), breaches = listOf(Watchtower.Breach("GH", "github.com", Instant.parse("2025-01-01T00:00:00Z"))))
        assertEquals(listOf("a"), r.passkeysAvailable.map { it.id })
        assertEquals(listOf("a", "b"), r.compromised.map { it.first.id })
    }

    private fun wifi(vararg f: Pair<String, String>) = VaultItem("w", null, null, ItemType.NOTE, "Home", null, false, false, null, null, false,
        fields = f.map { ItemField(it.first, it.second, 0) })

    @Test fun wifiQrCodes() {
        assertEquals("WIFI:T:WPA;S:Home;P:p\\;w\\\\d;;", wifiQrText(wifi("Network name" to "Home", "Password" to "p;w\\d", "Security" to "WPA3")))
        assertEquals("WIFI:T:nopass;S:Café;;", wifiQrText(wifi("Network name" to "Café", "Password" to "")))
        assertEquals("WIFI:T:WEP;S:Old;P:x;;", wifiQrText(wifi("Network name" to "Old", "Password" to "x", "Security" to "WEP")))
        assertNull(wifiQrText(wifi("Password" to "x")))
    }

    @Test fun markdownNotes() {
        val s = Markdown.Style(Color.Black, Color.Gray, Color.Blue, Color.LightGray)
        val out = Markdown.render("# Router\n- **admin** login\n- [x] done\n1. first\nSee https://router.local, then `reboot`.\nplain *text*", s)
        assertEquals("Router\n•  admin login\n☑  done\n1.  first\nSee https://router.local, then reboot.\nplain text", out.text)
        assertEquals(1, out.getLinkAnnotations(0, out.length).size)
        assertTrue(out.spanStyles.isNotEmpty())
        assertEquals("Nothing special here", Markdown.render("Nothing special here", s).text)
    }

    @Test fun pins() {
        repeat(200) { val p = Generator.pin(6); assertEquals(6, p.length); assertTrue(p.all { it.isDigit() }); assertFalse(Generator.isObviousPin(p)) }
        assertTrue(Generator.isObviousPin("1234")); assertTrue(Generator.isObviousPin("9876")); assertTrue(Generator.isObviousPin("0000"))
        assertTrue(Generator.isObviousPin("8901")); assertFalse(Generator.isObviousPin("1357"))
        assertEquals(4, Generator.pin(2).length)
    }
}
