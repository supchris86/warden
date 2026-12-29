/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.vault

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.ZipInputStream

/** One item read from another password manager's export, ready for [VaultWriter]. */
data class ImportedItem(val draft: ItemDraft, val folder: String?, val passwordHistory: List<String> = emptyList(),
                        /** Passkeys that come with a login (Credential Exchange). */
                        val passkeys: List<Cxf.ImportedPasskey> = emptyList())

/** What an export held: the items Warden can bring over, and what it had to leave out. */
data class ImportPlan(val items: List<ImportedItem>, val skippedDocuments: Int, val skippedTrashed: Int, val format: String) {
    val counts: Map<ItemType, Int> get() = items.groupingBy { it.draft.type }.eachCount()
}

/**
 * Reads 1Password's exports: the full **1PUX** file (1Password 8: File, Export, "1PUX"; a zip with export.data) and
 * its **CSV** export. Logins, passwords, cards, identities, SSH keys and secure notes keep their own shape; everything
 * else (bank accounts, licenses, Wi-Fi, servers…) becomes a secure note with its fields kept as fields. Each
 * 1Password vault becomes a folder when the export has more than one. Documents (files) and trashed items are left
 * out, since Warden doesn't upload attachments.
 */
object OnePasswordImport {
    class ImportException(message: String) : Exception(message)

    fun read(bytes: ByteArray): ImportPlan {
        val zip = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        return if (zip) read1pux(bytes) else readCsv(String(bytes, Charsets.UTF_8).removePrefix("\uFEFF"))
    }

    // ----- 1PUX -----

    fun read1pux(bytes: ByteArray): ImportPlan {
        val data = ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            generateSequence { z.nextEntry }.firstOrNull { it.name.substringAfterLast('/') == "export.data" } ?: throw ImportException("That zip isn't a 1Password export (no export.data inside).")
            z.readBytes()
        }
        return parse1pux(JSONObject(String(data, Charsets.UTF_8)))
    }

    fun parse1pux(root: JSONObject): ImportPlan {
        val vaults = buildList {
            val accounts = root.optJSONArray("accounts") ?: throw ImportException("That file isn't a 1Password export.")
            for (a in 0 until accounts.length()) accounts.optJSONObject(a)?.optJSONArray("vaults")?.let { v -> for (i in 0 until v.length()) v.optJSONObject(i)?.let(::add) }
        }
        val useFolders = vaults.size > 1
        val items = mutableListOf<ImportedItem>()
        var documents = 0; var trashed = 0
        for (v in vaults) {
            val folder = v.optJSONObject("attrs")?.str("name")?.takeIf { useFolders }
            val list = v.optJSONArray("items") ?: continue
            for (i in 0 until list.length()) {
                val raw = list.optJSONObject(i) ?: continue
                // Newer exports nest each item one level down ({"item": {...}}).
                val item = raw.optJSONObject("item") ?: raw
                if (item.optBoolean("trashed") || item.str("state") == "deleted") { trashed++; continue }
                if (item.str("categoryUuid") == "006") { documents++; continue }
                items += item(item, folder)
            }
        }
        return ImportPlan(items, documents, trashed, "1PUX")
    }

    private fun item(item: JSONObject, folder: String?): ImportedItem {
        val overview = item.optJSONObject("overview") ?: JSONObject()
        val details = item.optJSONObject("details") ?: JSONObject()
        val category = item.str("categoryUuid") ?: "001"
        val title = overview.str("title") ?: "(no name)"
        val notes = StringBuilder(details.str("notesPlain").orEmpty())
        val fields = mutableListOf<ItemField>()

        var username = ""; var password = ""; var totp = ""
        details.optJSONArray("loginFields")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { f ->
                val value = f.str("value") ?: return@let
                when {
                    f.str("designation") == "username" && username.isEmpty() -> username = value
                    f.str("designation") == "password" && password.isEmpty() -> password = value
                    f.str("fieldType") == "P" -> fields += ItemField(f.str("name") ?: "Password", value, 1)
                    f.str("fieldType") in listOf("T", "E", "U", "N", "TEL") -> fields += ItemField(f.str("name") ?: "Field", value, 0)
                }
            }
        }
        if (password.isEmpty()) details.str("password")?.let { password = it }

        val urls = buildList {
            overview.optJSONArray("urls")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.str("url")?.let(::add) }
            overview.str("url")?.let { if (it !in this) add(0, it) }
        }

        // Section fields: the ones each category is known for go into place, the rest become custom fields.
        val known = mutableMapOf<String, JSONObject>()
        details.optJSONArray("sections")?.let { s ->
            for (i in 0 until s.length()) s.optJSONObject(i)?.optJSONArray("fields")?.let { a ->
                for (j in 0 until a.length()) a.optJSONObject(j)?.let { f ->
                    val id = f.str("id").orEmpty()
                    val v = f.optJSONObject("value") ?: return@let
                    if (v.has("totp") && totp.isEmpty()) { totp = v.str("totp").orEmpty(); return@let }
                    if (v.has("file")) return@let
                    if (id.isNotEmpty() && id !in known && claims(category, id, v)) { known[id] = v; return@let }
                    val (text, hidden) = text(v) ?: return@let
                    if (text.isNotEmpty()) fields += ItemField(f.str("title") ?: id.ifEmpty { "Field" }, text, if (hidden) 1 else 0)
                }
            }
        }
        val history = buildList { details.optJSONArray("passwordHistory")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.str("value")?.let(::add) } }

        fun k(id: String) = known[id]?.let { text(it)?.first }.orEmpty()
        val base = ItemDraft(name = title, folderId = null, favorite = item.optInt("favIndex", 0) > 0, fields = fields)
        val draft = when (category) {
            "001", "005" -> base.copy(type = ItemType.LOGIN, username = username, password = password, totp = totp, uris = urls.ifEmpty { listOf("") })
            "002" -> {
                val exp = known["expiry"]?.optLong("monthYear")?.takeIf { it > 0 }
                base.copy(type = ItemType.CARD, cardholderName = k("cardholder"), brand = brand(k("type")), number = k("ccnum"), code = k("cvv"),
                    expMonth = exp?.let { (it % 100).toString() }.orEmpty(), expYear = exp?.let { (it / 100).toString() }.orEmpty())
            }
            "004" -> {
                val addr = known["address"]?.optJSONObject("address")
                base.copy(type = ItemType.IDENTITY, identity = buildMap {
                    put("firstName", k("firstname")); put("middleName", k("initial")); put("lastName", k("lastname"))
                    put("company", k("company")); put("email", k("email")); put("username", k("username"))
                    put("phone", listOf("defphone", "cellphone", "homephone", "busphone").map(::k).firstOrNull { it.isNotEmpty() }.orEmpty())
                    addr?.let { put("address1", it.str("street").orEmpty()); put("city", it.str("city").orEmpty()); put("state", it.str("state").orEmpty())
                        put("postalCode", it.str("zip").orEmpty()); put("country", it.str("country").orEmpty()) }
                }.filterValues { it.isNotEmpty() })
            }
            "114" -> {
                val key = known.values.firstOrNull { it.has("sshKey") }?.optJSONObject("sshKey")
                val meta = key?.optJSONObject("metadata")
                base.copy(type = ItemType.SSH_KEY, privateKey = key?.str("privateKey") ?: meta?.str("privateKey").orEmpty(),
                    publicKey = meta?.str("publicKey").orEmpty(), fingerprint = meta?.str("fingerprint").orEmpty())
            }
            else -> {
                // Anything else is a secure note; a username/password it had stays as fields.
                val extra = buildList {
                    if (username.isNotEmpty()) add(ItemField("Username", username, 0))
                    if (password.isNotEmpty()) add(ItemField("Password", password, 1))
                    if (totp.isNotEmpty()) add(ItemField("One-time password", totp, 1))
                    urls.forEach { add(ItemField("Website", it, 0)) }
                }
                base.copy(type = ItemType.NOTE, fields = extra + fields)
            }
        }
        val tags = overview.optJSONArray("tags")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } }.orEmpty()
        if (tags.isNotEmpty()) { if (notes.isNotEmpty()) notes.append("\n\n"); notes.append("Tags: ").append(tags.joinToString(", ")) }
        return ImportedItem(draft.copy(notes = notes.toString()), folder, history.filter { it.isNotEmpty() && it != draft.password }.take(5))
    }

    /** Section fields a category keeps in its own place instead of as a custom field. */
    private fun claims(category: String, id: String, v: JSONObject): Boolean = when (category) {
        "002" -> id in setOf("cardholder", "type", "ccnum", "cvv", "expiry")
        "004" -> id in setOf("firstname", "initial", "lastname", "company", "email", "username", "defphone", "cellphone", "homephone", "busphone", "address")
        "114" -> v.has("sshKey")
        else -> false
    }

    /** A section field's value as text, and whether it should be hidden. Null for kinds Warden can't show. */
    private fun text(v: JSONObject): Pair<String, Boolean>? {
        val kind = v.keys().asSequence().firstOrNull() ?: return null
        return when (kind) {
            "concealed", "creditCardNumber" -> (v.str(kind) ?: "") to true
            "string", "url", "phone", "menu", "gender", "reference", "totp" -> (v.str(kind) ?: "") to (kind == "totp")
            "creditCardType" -> brand(v.str(kind).orEmpty()) to false
            "email" -> (v.optJSONObject(kind)?.str("email_address") ?: v.str(kind) ?: "") to false
            "date" -> v.optLong(kind).takeIf { it > 0 }?.let { Instant.ofEpochSecond(it).atOffset(ZoneOffset.UTC).toLocalDate().toString() to false }
            "monthYear" -> v.optLong(kind).takeIf { it > 0 }?.let { "%02d/%d".format(it % 100, it / 100) to false }
            "address" -> v.optJSONObject(kind)?.let { a -> listOf("street", "city", "state", "zip", "country").mapNotNull { a.str(it) }.joinToString(", ") to false }
            "sshKey" -> v.optJSONObject(kind)?.str("privateKey")?.let { it to true }
            else -> v.opt(kind)?.takeIf { it is String || it is Number || it is Boolean }?.toString()?.let { it to false }
        }
    }

    private fun brand(t: String) = when (t.lowercase()) {
        "visa" -> "Visa"; "mc", "mastercard" -> "Mastercard"; "amex", "american express" -> "Amex"; "discover" -> "Discover"
        "diners", "diners club" -> "Diners Club"; "jcb" -> "JCB"; "unionpay" -> "UnionPay"; "maestro" -> "Maestro"
        else -> t.replaceFirstChar { it.uppercase() }
    }

    // ----- CSV -----

    fun readCsv(text: String): ImportPlan {
        val rows = csv(text).filter { r -> r.any { it.isNotBlank() } }
        if (rows.isEmpty()) throw ImportException("That file is empty.")
        val head = rows.first().map { it.trim().lowercase() }
        fun col(vararg names: String) = names.firstNotNullOfOrNull { n -> head.indexOf(n).takeIf { it >= 0 } }
        val title = col("title", "name") ?: throw ImportException("That CSV doesn't look like a 1Password export (no Title column).")
        val url = col("url", "website", "urls", "login_uri")
        val user = col("username", "login_username")
        val pass = col("password", "login_password")
        val otp = col("otpauth", "one-time password", "totp", "login_totp")
        val notes = col("notes", "notesplain", "note")
        val fav = col("favorite")
        val tags = col("tags")
        val items = rows.drop(1).map { r ->
            fun g(i: Int?) = i?.let { r.getOrNull(it) }?.trim().orEmpty()
            val tagText = g(tags)
            val noteText = listOf(g(notes), tagText.takeIf { it.isNotEmpty() }?.let { "Tags: $it" }).filterNotNull().filter { it.isNotEmpty() }.joinToString("\n\n")
            ImportedItem(ItemDraft(type = ItemType.LOGIN, name = g(title).ifEmpty { "(no name)" }, username = g(user), password = g(pass), totp = g(otp),
                uris = g(url).split('\n', ' ').map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("") }, notes = noteText,
                favorite = g(fav).lowercase() in setOf("true", "1", "yes")), null)
        }
        return ImportPlan(items, 0, 0, "CSV")
    }

    /** RFC 4180 CSV: quoted fields may hold commas, quotes ("") and line breaks. */
    fun csv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>(); var row = mutableListOf<String>(); val f = StringBuilder()
        var q = false; var i = 0
        while (i < text.length) {
            val c = text[i]
            if (q) {
                if (c == '"') { if (i + 1 < text.length && text[i + 1] == '"') { f.append('"'); i++ } else q = false } else f.append(c)
            } else when (c) {
                '"' -> q = true
                ',' -> { row.add(f.toString()); f.clear() }
                '\r' -> {}
                '\n' -> { row.add(f.toString()); f.clear(); rows.add(row); row = mutableListOf() }
                else -> f.append(c)
            }
            i++
        }
        if (f.isNotEmpty() || row.isNotEmpty()) { row.add(f.toString()); rows.add(row) }
        return rows
    }
}
