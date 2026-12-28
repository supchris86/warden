/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden

import com.williamsfyi.warden.crypto.WardenCrypto
import com.williamsfyi.warden.vault.ImportSource
import com.williamsfyi.warden.vault.ItemType
import com.williamsfyi.warden.vault.Keyring
import com.williamsfyi.warden.vault.OnePasswordImport
import com.williamsfyi.warden.vault.VaultReader
import com.williamsfyi.warden.vault.VaultWriter
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ImportTest {
    private val export1pux = """
        {"accounts":[{"attrs":{"name":"Me"},"vaults":[
          {"attrs":{"name":"Personal"},"items":[
            {"uuid":"a","favIndex":1,"state":"active","categoryUuid":"001",
             "overview":{"title":"Example","url":"https://example.com","urls":[{"label":"","url":"https://example.com"},{"label":"","url":"https://login.example.com"}],"tags":["work"]},
             "details":{"loginFields":[{"value":"me@example.com","designation":"username","fieldType":"E"},{"value":"hunter2","designation":"password","fieldType":"P"}],
               "notesPlain":"hi","passwordHistory":[{"value":"old1","time":1}],
               "sections":[{"title":"","fields":[{"title":"one-time password","id":"TOTP_1","value":{"totp":"otpauth://totp/x?secret=JBSWY3DPEHPK3PXP"}},
                 {"title":"PIN","id":"pin","value":{"concealed":"1234"}}]}]}},
            {"uuid":"b","favIndex":0,"state":"active","categoryUuid":"002","overview":{"title":"Visa"},
             "details":{"sections":[{"fields":[{"id":"cardholder","title":"cardholder name","value":{"string":"Chris W"}},
               {"id":"type","value":{"creditCardType":"visa"}},{"id":"ccnum","value":{"creditCardNumber":"4111111111111111"}},
               {"id":"cvv","value":{"concealed":"123"}},{"id":"expiry","value":{"monthYear":202711}}]}]}},
            {"uuid":"c","categoryUuid":"006","overview":{"title":"Passport scan"},"details":{}}
          ]},
          {"attrs":{"name":"Family"},"items":[
            {"uuid":"d","categoryUuid":"109","overview":{"title":"Home Wi-Fi"},
             "details":{"sections":[{"fields":[{"id":"network_name","title":"network name","value":{"string":"Home"}},{"id":"wireless_password","title":"password","value":{"concealed":"wifi-pass"}}]}]}},
            {"uuid":"e","trashed":true,"categoryUuid":"001","overview":{"title":"Gone"},"details":{}}
          ]}
        ]}]}
    """.trimIndent()

    @Test fun onePassword1pux() {
        val zip = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { z -> z.putNextEntry(ZipEntry("export.data")); z.write(export1pux.toByteArray()); z.closeEntry() } }.toByteArray()
        val plan = ImportSource.ONE_PASSWORD.read(zip)
        assertEquals(3, plan.items.size); assertEquals(1, plan.skippedDocuments); assertEquals(1, plan.skippedTrashed)
        val login = plan.items[0]
        assertEquals("Personal", login.folder)
        assertEquals(ItemType.LOGIN, login.draft.type)
        assertEquals("me@example.com", login.draft.username); assertEquals("hunter2", login.draft.password)
        assertTrue(login.draft.totp.startsWith("otpauth://")); assertTrue(login.draft.favorite)
        assertEquals(listOf("https://example.com", "https://login.example.com"), login.draft.uris)
        assertEquals("1234", login.draft.fields.single { it.name == "PIN" }.value); assertTrue(login.draft.fields.single().hidden)
        assertTrue(login.draft.notes.contains("Tags: work")); assertEquals(listOf("old1"), login.passwordHistory)
        val card = plan.items[1].draft
        assertEquals(ItemType.CARD, card.type); assertEquals("Visa", card.brand); assertEquals("4111111111111111", card.number)
        assertEquals("11", card.expMonth); assertEquals("2027", card.expYear); assertEquals("Chris W", card.cardholderName); assertEquals("123", card.code)
        val wifi = plan.items[2]
        assertEquals("Family", wifi.folder); assertEquals(ItemType.NOTE, wifi.draft.type)
        assertTrue(wifi.draft.fields.any { it.name == "password" && it.value == "wifi-pass" && it.hidden })
    }

    @Test fun onePasswordCsv() {
        val csv = "Title,Url,Username,Password,OTPAuth,Favorite,Archived,Tags,Notes\n\"Bank, Inc\",https://bank.test,me,\"p\"\"w\",,true,false,,\"two\nlines\"\n"
        val item = ImportSource.ONE_PASSWORD.read(csv.toByteArray()).items.single().draft
        assertEquals("Bank, Inc", item.name); assertEquals("p\"w", item.password); assertEquals("two\nlines", item.notes); assertTrue(item.favorite)
    }

    @Test fun lastPassCsv() {
        val csv = """
            url,username,password,totp,extra,name,grouping,fav
            https://site.test,me,pw,JBSWY3DPEHPK3PXP,a note,Site,Work\Sites,1
            http://sn,,,,"NoteType:Credit Card
            Language:en-US
            Name on Card:Chris
            Type:Visa
            Number:4111111111111111
            Security Code:321
            Start Date:,
            Expiration Date:March,2028
            Notes:keep safe",My card,,0
            http://sn,,,,just text,Plain note,,0
        """.trimIndent()
        val plan = ImportSource.LASTPASS.read(csv.toByteArray())
        assertEquals(3, plan.items.size)
        val site = plan.items[0]
        assertEquals("Work/Sites", site.folder); assertEquals("pw", site.draft.password); assertEquals("JBSWY3DPEHPK3PXP", site.draft.totp); assertTrue(site.draft.favorite)
        val card = plan.items[1].draft
        assertEquals(ItemType.CARD, card.type); assertEquals("3", card.expMonth); assertEquals("2028", card.expYear); assertEquals("321", card.code); assertEquals("keep safe", card.notes)
        assertEquals(ItemType.NOTE, plan.items[2].draft.type); assertEquals("just text", plan.items[2].draft.notes)
    }

    @Test fun keeperJsonAndCsv() {
        val json = """{"records":[
            {"title":"Mail","${'$'}type":"login","login":"me","password":"pw","login_url":"https://mail.test","notes":"n",
             "custom_fields":{"${'$'}oneTimeCode":"otpauth://totp/m?secret=ABC","text:Recovery":"xyz"},"folders":[{"folder":"Personal"}]},
            {"title":"Card","${'$'}type":"bankCard","custom_fields":{"${'$'}paymentCard":{"cardNumber":"4111","cardExpirationDate":"04/2029","cardSecurityCode":"999"}}}
        ]}"""
        val plan = ImportSource.KEEPER.read(json.toByteArray())
        val mail = plan.items[0]
        assertEquals("Personal", mail.folder); assertEquals("otpauth://totp/m?secret=ABC", mail.draft.totp); assertEquals("xyz", mail.draft.fields.single().value)
        assertEquals("Recovery", mail.draft.fields.single().name)
        val card = plan.items[1].draft
        assertEquals(ItemType.CARD, card.type); assertEquals("4", card.expMonth); assertEquals("2029", card.expYear)

        val csv = "Work,Server,root,pw,https://srv.test,notes,,TFC:Keeper,otpauth://totp/s?secret=X,Port,22\n"
        val item = ImportSource.KEEPER.read(csv.toByteArray()).items.single()
        assertEquals("Work", item.folder); assertEquals("otpauth://totp/s?secret=X", item.draft.totp); assertEquals("22", item.draft.fields.single().value)
    }

    @Test fun importedItemEncryptsAndReadsBack() {
        val user = WardenCrypto.SymmetricKey.random()
        val draft = ImportSource.LASTPASS.read("url,username,password,totp,extra,name,grouping,fav\nhttps://a.test,u,p,,,A,,0\n".toByteArray()).items.single().draft
        val req = VaultWriter.request(draft, null, user, null).put("id", "x").put("revisionDate", "2026-01-01T00:00:00Z")
        val item = VaultReader.item(VaultReader.normalise(JSONObject(req.toString())) as JSONObject, Keyring(user, emptyMap()))!!
        assertEquals("p", item.login?.password); assertEquals("https://a.test", item.login?.uris?.single()?.uri)
        assertTrue(OnePasswordImport.csv("a,\"b\nc\"\n").single().size == 2)
    }
}
