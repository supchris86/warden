/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.vault

import com.williamsfyi.warden.crypto.Totp
import com.williamsfyi.warden.passkey.WebAuthn
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.time.Instant
import java.util.UUID

/**
 * The FIDO Credential Exchange Format (CXF 1.0): how Android's Credential Manager moves passwords, passkeys, cards and
 * addresses between password managers on the same phone. Warden writes it when another app imports from Warden, and
 * reads it when Warden imports from another app.
 *
 * Mapping: a login's username and password → basic-auth, its 2-step key → totp, its passkeys → passkey, its websites →
 * the item's scope; cards → credit-card; identities → person-name and address (with email and phone); notes → note;
 * custom fields → custom-fields. Folders become tags on the way out and folders again on the way in.
 */
object Cxf {
    const val EXPORTER_RP_ID = "com.williamsfyi.warden"

    // ----- writing -----

    /**
     * The export for one account. [passkeysOf] decrypts an item's passkeys (null to leave passkeys out); [types] are the
     * CXF credential types the importer asked for (empty = all).
     */
    fun export(vault: Vault, userId: String?, email: String, passkeysOf: ((VaultItem) -> List<WebAuthn.Passkey>)?, types: Set<String> = emptySet(), now: Instant = Instant.now()): String {
        fun wanted(t: String) = types.isEmpty() || t in types
        val folders = vault.folders.associate { it.id to it.name }
        val items = JSONArray()
        vault.items.filter { !it.deleted && it.organizationId == null && it.problems == 0 }.forEach { i ->
            val creds = JSONArray()
            i.login?.let { l ->
                if (wanted("basic-auth") && (!l.username.isNullOrEmpty() || !l.password.isNullOrEmpty())) creds.put(JSONObject().put("type", "basic-auth")
                    .put("username", field("string", l.username.orEmpty())).put("password", field("concealed-string", l.password.orEmpty())))
                if (wanted("totp")) l.totp?.let { Totp.parse(it) }?.takeIf { !it.steam }?.let { t ->
                    creds.put(JSONObject().put("type", "totp").put("secret", base32(t.secret)).put("period", t.period).put("digits", t.digits)
                        .put("algorithm", t.algorithm.removePrefix("Hmac").lowercase()).put("username", l.username.orEmpty()).put("issuer", i.name))
                }
                if (wanted("passkey")) passkeysOf?.invoke(i)?.forEach { p ->
                    creds.put(JSONObject().put("type", "passkey").put("credentialId", WebAuthn.b64u(p.credentialId)).put("rpId", p.rpId)
                        .put("username", p.userName.orEmpty()).put("userDisplayName", p.userDisplayName.orEmpty())
                        .put("userHandle", p.userHandle?.let(WebAuthn::b64u) ?: "").put("key", p.keyValue))
                }
            }
            i.card?.let { c ->
                if (wanted("credit-card")) creds.put(JSONObject().put("type", "credit-card").apply {
                    c.number?.let { put("number", field("concealed-string", it)) }
                    c.cardholderName?.let { put("fullName", field("string", it)) }
                    c.brand?.let { put("cardType", field("string", it)) }
                    c.code?.let { put("verificationNumber", field("concealed-string", it)) }
                    val y = c.expYear?.trim()?.let { if (it.length == 2) "20$it" else it }
                    val m = c.expMonth?.trim()?.padStart(2, '0')
                    if (y != null && m != null && y.length == 4) put("expiryDate", field("year-month", "$y-$m"))
                })
            }
            i.identity?.byKey?.let { k ->
                if (wanted("person-name") && listOf("title", "firstName", "middleName", "lastName").any { k[it] != null }) creds.put(JSONObject().put("type", "person-name").apply {
                    k["title"]?.let { put("title", field("string", it)) }; k["firstName"]?.let { put("given", field("string", it)) }
                    k["middleName"]?.let { put("given2", field("string", it)) }; k["lastName"]?.let { put("surname", field("string", it)) }
                })
                if (wanted("address") && listOf("address1", "city", "postalCode", "country", "phone").any { k[it] != null }) creds.put(JSONObject().put("type", "address").apply {
                    val street = listOfNotNull(k["address1"], k["address2"], k["address3"]).joinToString("\n")
                    if (street.isNotEmpty()) put("streetAddress", field("string", street))
                    k["postalCode"]?.let { put("postalCode", field("string", it)) }; k["city"]?.let { put("city", field("string", it)) }
                    k["state"]?.let { put("territory", field("subdivision-code", it)) }; k["country"]?.let { put("country", field("country-code", it)) }
                    k["phone"]?.let { put("tel", field("string", it)) }
                })
                val extra = listOf("email" to "Email", "company" to "Company", "username" to "Username", "ssn" to "Social Security number",
                    "passportNumber" to "Passport number", "licenseNumber" to "License number").mapNotNull { (key, label) -> k[key]?.let { label to it } }
                if (extra.isNotEmpty() && wanted("custom-fields")) creds.put(JSONObject().put("type", "custom-fields").put("label", "Identity")
                    .put("fields", JSONArray().also { a -> extra.forEach { (l, v) -> a.put(field(if (l.contains("number")) "concealed-string" else "string", v).put("label", l)) } }))
            }
            i.notes?.takeIf { it.isNotBlank() && wanted("note") }?.let { creds.put(JSONObject().put("type", "note").put("content", field("string", it))) }
            val fields = i.fields.filter { !it.linked }
            if (fields.isNotEmpty() && wanted("custom-fields")) creds.put(JSONObject().put("type", "custom-fields").put("fields", JSONArray().also { a ->
                fields.forEach { f -> a.put(field(when { f.boolean -> "boolean"; f.hidden -> "concealed-string"; else -> "string" }, f.value).put("label", f.name)) }
            }))
            if (creds.length() == 0) return@forEach
            val o = JSONObject().put("id", idOf(i.id)).put("title", i.name).put("favorite", i.favorite)
                .put("creationAt", epoch(i.creationDate, now)).put("modifiedAt", epoch(i.revisionDate, now)).put("credentials", creds)
            val urls = i.login?.uris?.map { it.uri.trim() }.orEmpty().filter { it.isNotEmpty() }
            if (urls.isNotEmpty()) o.put("scope", JSONObject()
                .put("urls", JSONArray(urls.filter { !it.startsWith("androidapp://") }.map { if ("://" in it) it else "https://$it" }))
                .put("androidApps", JSONArray(urls.filter { it.startsWith("androidapp://") }.map { JSONObject().put("bundleId", it.removePrefix("androidapp://").trimEnd('/')) })))
            i.folderId?.let { folders[it] }?.let { o.put("tags", JSONArray().put(it)) }
            items.put(o)
        }
        val account = JSONObject().put("id", userId?.let { idOf(it) } ?: WebAuthn.b64u(email.toByteArray())).put("username", "")
            .put("email", email).put("collections", JSONArray()).put("items", items)
        return JSONObject().put("version", JSONObject().put("major", 1).put("minor", 0)).put("exporterRpId", EXPORTER_RP_ID)
            .put("exporterDisplayName", "Warden").put("timestamp", now.epochSecond).put("accounts", JSONArray().put(account)).toString()
    }

    private fun field(type: String, value: String) = JSONObject().put("fieldType", type).put("value", value)

    /** A Bitwarden id (a GUID) as CXF's base64url bytes. */
    private fun idOf(guid: String): String = runCatching {
        val u = UUID.fromString(guid)
        WebAuthn.b64u(ByteBuffer.allocate(16).putLong(u.mostSignificantBits).putLong(u.leastSignificantBits).array())
    }.getOrElse { WebAuthn.b64u(guid.toByteArray()) }

    private fun epoch(iso: String?, fallback: Instant) = runCatching { Instant.parse(iso).epochSecond }.getOrDefault(fallback.epochSecond)

    internal fun base32(b: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val out = StringBuilder(); var buffer = 0; var bits = 0
        for (x in b) { buffer = (buffer shl 8) or (x.toInt() and 0xff); bits += 8
            while (bits >= 5) { out.append(alphabet[(buffer shr (bits - 5)) and 31]); bits -= 5 } }
        if (bits > 0) out.append(alphabet[(buffer shl (5 - bits)) and 31])
        return out.toString()
    }

    // ----- reading -----

    /** A passkey brought in from another app, before it's encrypted into a login. */
    data class ImportedPasskey(val credentialId: ByteArray, val rpId: String, val userName: String?, val userDisplayName: String?, val userHandle: ByteArray?, val key: String)

    /** Reads another app's export into items Warden can save (with their passkeys, if any). */
    fun read(json: String): ImportPlan {
        val root = JSONObject(json)
        val accounts = root.optJSONArray("accounts") ?: JSONArray().put(root)
        val out = ArrayList<ImportedItem>()
        for (a in 0 until accounts.length()) {
            val acct = accounts.optJSONObject(a) ?: continue
            // Collections (folders) list the items in them.
            val folderOf = HashMap<String, String>()
            acct.optJSONArray("collections")?.let { cs -> for (c in 0 until cs.length()) cs.optJSONObject(c)?.let { col ->
                val title = col.optString("title").ifEmpty { return@let }
                col.optJSONArray("items")?.let { li -> for (k in 0 until li.length()) li.optJSONObject(k)?.optString("item")?.let { folderOf.putIfAbsent(it, title) } }
            } }
            val items = acct.optJSONArray("items") ?: continue
            for (n in 0 until items.length()) item(items.optJSONObject(n) ?: continue, folderOf)?.let(out::add)
        }
        return ImportPlan(out, 0, 0, "Credential Exchange")
    }

    private fun value(o: JSONObject?, name: String): String? = o?.opt(name)?.let { v ->
        when (v) { is JSONObject -> v.optString("value"); is String -> v; else -> v.toString() }
    }?.takeIf { it.isNotBlank() }

    private fun item(o: JSONObject, folderOf: Map<String, String>): ImportedItem? {
        val creds = o.optJSONArray("credentials") ?: return null
        val byType = (0 until creds.length()).mapNotNull { creds.optJSONObject(it) }.groupBy { it.optString("type") }
        val title = o.optString("title").ifBlank { "(no name)" }
        val urls = o.optJSONObject("scope")?.let { s ->
            val web = s.optJSONArray("urls")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf { u -> u.isNotBlank() } } }.orEmpty()
            val apps = s.optJSONArray("androidApps")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("bundleId")?.takeIf { b -> b.isNotBlank() }?.let { b -> "androidapp://$b" } } }.orEmpty()
            web + apps
        }.orEmpty()
        val notes = byType["note"].orEmpty().mapNotNull { value(it, "content") }.joinToString("\n\n")
        val fields = ArrayList<ItemField>()
        byType["custom-fields"].orEmpty().forEach { cf ->
            cf.optJSONArray("fields")?.let { a -> for (k in 0 until a.length()) a.optJSONObject(k)?.let { f ->
                val v = f.optString("value")
                val type = when (f.optString("fieldType")) { "concealed-string" -> 1; "boolean" -> 2; else -> 0 }
                fields.add(ItemField(f.optString("label").ifEmpty { "Field" }, if (type == 2) (if (v.equals("true", true)) "true" else "false") else v, type, null))
            } }
        }
        byType["api-key"].orEmpty().forEach { k -> value(k, "key")?.let { fields.add(ItemField("API key", it, 1, null)) } }
        val folder = folderOf[o.optString("id")] ?: o.optJSONArray("tags")?.optString(0)?.takeIf { it.isNotBlank() }
        val favorite = o.optBoolean("favorite")

        val basic = byType["basic-auth"]?.firstOrNull()
        val passkeys = byType["passkey"].orEmpty().mapNotNull { p ->
            runCatching { ImportedPasskey(WebAuthn.unb64u(p.getString("credentialId")), p.getString("rpId"), p.optString("username").ifEmpty { null },
                p.optString("userDisplayName").ifEmpty { null }, p.optString("userHandle").takeIf { it.isNotEmpty() }?.let(WebAuthn::unb64u), p.getString("key")) }.getOrNull()
        }
        val totp = byType["totp"]?.firstOrNull()?.let { t ->
            val secret = t.optString("secret").ifEmpty { return@let null }
            val algo = t.optString("algorithm", "sha1").uppercase()
            if (t.optInt("period", 30) == 30 && t.optInt("digits", 6) == 6 && algo == "SHA1") secret
            else "otpauth://totp/${java.net.URLEncoder.encode(title, "UTF-8")}?secret=$secret&period=${t.optInt("period", 30)}&digits=${t.optInt("digits", 6)}&algorithm=$algo"
        }
        if (basic != null || passkeys.isNotEmpty() || totp != null) {
            val username = value(basic, "username") ?: passkeys.firstOrNull()?.userName.orEmpty()
            val draftUris = (urls + passkeys.map { "https://${it.rpId}" }).distinct().ifEmpty { listOf("") }
            return ImportedItem(ItemDraft(type = ItemType.LOGIN, name = title, notes = notes, favorite = favorite, username = username,
                password = value(basic, "password").orEmpty(), totp = totp.orEmpty(), uris = draftUris, fields = fields), folder, passkeys = passkeys)
        }
        byType["credit-card"]?.firstOrNull()?.let { c ->
            val exp = value(c, "expiryDate")?.split('-')
            return ImportedItem(ItemDraft(type = ItemType.CARD, name = title, notes = notes, favorite = favorite, cardholderName = value(c, "fullName").orEmpty(),
                brand = value(c, "cardType").orEmpty(), number = value(c, "number").orEmpty(), code = value(c, "verificationNumber").orEmpty(),
                expMonth = exp?.getOrNull(1)?.trimStart('0').orEmpty(), expYear = exp?.getOrNull(0).orEmpty(), fields = fields), folder)
        }
        val name = byType["person-name"]?.firstOrNull()
        val address = byType["address"]?.firstOrNull()
        if (name != null || address != null) {
            val street = value(address, "streetAddress")?.split('\n').orEmpty()
            val id = buildMap {
                value(name, "title")?.let { put("title", it) }; value(name, "given")?.let { put("firstName", it) }
                value(name, "given2")?.let { put("middleName", it) }; value(name, "surname")?.let { put("lastName", it) }
                street.getOrNull(0)?.let { put("address1", it) }; street.getOrNull(1)?.let { put("address2", it) }
                street.drop(2).joinToString(", ").takeIf { it.isNotBlank() }?.let { put("address3", it) }
                value(address, "city")?.let { put("city", it) }; value(address, "territory")?.let { put("state", it) }
                value(address, "postalCode")?.let { put("postalCode", it) }; value(address, "country")?.let { put("country", it) }
                value(address, "tel")?.let { put("phone", it) }
                // Identity details that came back as custom fields (Warden's own export does this).
                listOf("Email" to "email", "Company" to "company", "Username" to "username", "Social Security number" to "ssn",
                    "Passport number" to "passportNumber", "License number" to "licenseNumber").forEach { (label, key) ->
                    fields.firstOrNull { it.name == label }?.let { put(key, it.value) } }
            }
            val rest = fields.filter { f -> f.name !in setOf("Email", "Company", "Username", "Social Security number", "Passport number", "License number") }
            return ImportedItem(ItemDraft(type = ItemType.IDENTITY, name = title, notes = notes, favorite = favorite, identity = id, fields = rest), folder)
        }
        if (notes.isNotEmpty() || fields.isNotEmpty())
            return ImportedItem(ItemDraft(type = ItemType.NOTE, name = title, notes = notes, favorite = favorite, fields = fields), folder)
        return null
    }
}
