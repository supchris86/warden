/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.vault

import com.williamsfyi.warden.vault.OnePasswordImport.ImportException
import org.json.JSONObject

/** The password managers Warden imports from, and the files each one exports. */
enum class ImportSource(val label: String, val howTo: String) {
    ONE_PASSWORD("1Password", "In 1Password 8 on a computer: File, Export, pick the account, and choose 1PUX (keeps cards, identities and SSH keys) or CSV."),
    LASTPASS("LastPass", "In the LastPass browser extension or web vault: Account, Fix a problem yourself, Advanced, Export, and save the CSV file."),
    KEEPER("Keeper", "In Keeper's web vault or desktop app: Settings, Export, and choose JSON (keeps more) or CSV.");

    fun read(bytes: ByteArray): ImportPlan = when (this) {
        ONE_PASSWORD -> OnePasswordImport.read(bytes)
        LASTPASS -> LastPassImport.read(String(bytes, Charsets.UTF_8).removePrefix("\uFEFF"))
        KEEPER -> KeeperImport.read(String(bytes, Charsets.UTF_8).removePrefix("\uFEFF"))
    }
}

/**
 * LastPass's CSV export: url, username, password, totp, extra, name, grouping, fav. Secure notes have the url
 * `http://sn` and keep their typed fields in `extra` ("NoteType:Credit Card", then "Name:value" lines): cards and
 * addresses keep their shape, other note types become secure notes with those lines as fields. `grouping` is the
 * folder (LastPass's `\` subfolders become `/`).
 */
object LastPassImport {
    fun read(text: String): ImportPlan {
        val rows = OnePasswordImport.csv(text).filter { r -> r.any { it.isNotBlank() } }
        if (rows.isEmpty()) throw ImportException("That file is empty.")
        val head = rows.first().map { it.trim().lowercase() }
        if ("url" !in head || "name" !in head) throw ImportException("That CSV doesn't look like a LastPass export (it needs url and name columns).")
        fun col(n: String) = head.indexOf(n).takeIf { it >= 0 }
        val items = rows.drop(1).map { r ->
            fun g(n: String) = col(n)?.let { r.getOrNull(it) }.orEmpty()
            val folder = g("grouping").trim().replace('\\', '/').takeIf { it.isNotEmpty() && it != "(none)" }
            val base = ItemDraft(name = g("name").trim().ifEmpty { "(no name)" }, favorite = g("fav").trim() == "1")
            val draft = if (g("url").trim() == "http://sn") note(base, g("extra"))
            else base.copy(type = ItemType.LOGIN, username = g("username"), password = g("password"), totp = g("totp").trim(),
                uris = listOf(g("url").trim()).filter { it.isNotEmpty() && it != "http://" }.ifEmpty { listOf("") }, notes = g("extra"))
            ImportedItem(draft, folder)
        }
        return ImportPlan(items, 0, 0, "CSV")
    }

    private fun note(base: ItemDraft, extra: String): ItemDraft {
        if (!extra.startsWith("NoteType:")) return base.copy(type = ItemType.NOTE, notes = extra)
        val lines = extra.lines()
        val type = lines.first().removePrefix("NoteType:").trim()
        val values = linkedMapOf<String, String>()
        var notes = ""
        for ((i, line) in lines.drop(1).withIndex()) {
            val k = line.substringBefore(':', ""); val v = line.substringAfter(':', "")
            if (k == "Notes") { notes = (listOf(v) + lines.drop(i + 2)).joinToString("\n").trim(); break }
            if (k.isNotEmpty() && v.isNotBlank()) values[k] = v.trim()
        }
        fun take(vararg keys: String) = keys.firstNotNullOfOrNull { values.remove(it) }.orEmpty()
        return when (type) {
            "Credit Card" -> {
                // "Expiration Date" is like "January,2027".
                val exp = take("Expiration Date").split(',')
                val month = java.time.Month.entries.firstOrNull { it.name.equals(exp.firstOrNull()?.trim(), true) }?.value?.toString().orEmpty()
                base.copy(type = ItemType.CARD, cardholderName = take("Name on Card"), brand = take("Type"), number = take("Number"),
                    code = take("Security Code"), expMonth = month, expYear = exp.getOrNull(1)?.trim().orEmpty(),
                    notes = notes, fields = values.map { ItemField(it.key, it.value, 0) })
            }
            "Address" -> base.copy(type = ItemType.IDENTITY, identity = mapOf(
                "title" to take("Title"), "firstName" to take("First Name"), "middleName" to take("Middle Name"), "lastName" to take("Last Name"),
                "username" to take("Username"), "company" to take("Company"), "email" to take("Email Address"),
                "phone" to take("Phone", "Mobile Phone", "Evening Phone"), "address1" to take("Address 1"), "address2" to take("Address 2"),
                "address3" to take("Address 3"), "city" to take("City / Town"), "state" to take("State"), "postalCode" to take("Zip / Postal Code"),
                "country" to take("Country")).filterValues { it.isNotEmpty() }, notes = notes, fields = values.map { ItemField(it.key, it.value, 0) })
            "SSH Key" -> base.copy(type = ItemType.SSH_KEY, privateKey = take("Private Key"), publicKey = take("Public Key"), notes = notes,
                fields = values.map { ItemField(it.key, it.value, if (it.key.contains("pass", true)) 1 else 0) })
            else -> base.copy(type = ItemType.NOTE, notes = notes,
                fields = listOf(ItemField("Type", type, 0)) + values.map { ItemField(it.key, it.value, if (it.key.contains("password", true) || it.key == "PIN") 1 else 0) })
        }
    }
}

/**
 * Keeper's exports. **JSON**: `records` with title, login, password, login_url, notes, custom_fields (a one-time code
 * as `$oneTimeCode` or a `TFC:` field becomes the item's TOTP; `$paymentCard` makes a card) and folders. **CSV** (no
 * header): folder, title, login, password, website, notes, shared folder, then custom field name/value pairs.
 */
object KeeperImport {
    fun read(text: String): ImportPlan =
        if (text.trimStart().startsWith("{")) json(JSONObject(text)) else csv(text)

    private fun json(root: JSONObject): ImportPlan {
        val records = root.optJSONArray("records") ?: throw ImportException("That file isn't a Keeper export (no records).")
        val items = (0 until records.length()).mapNotNull { records.optJSONObject(it) }.map { r ->
            val folder = r.optJSONArray("folders")?.optJSONObject(0)?.let { f -> listOfNotNull(f.str("shared_folder"), f.str("folder")).joinToString("/") }?.takeIf { it.isNotEmpty() }
            val custom = r.optJSONObject("custom_fields") ?: JSONObject()
            var totp = ""
            var card: JSONObject? = null
            val fields = mutableListOf<ItemField>()
            for (key in custom.keys()) {
                val v = custom.opt(key)
                when {
                    key.startsWith("\$oneTimeCode") || key.startsWith("TFC:") -> if (totp.isEmpty()) totp = v.toString()
                    key.startsWith("\$paymentCard") && v is JSONObject -> card = v
                    v is JSONObject || v is org.json.JSONArray -> fields += ItemField(label(key), flatten(v), 0)
                    else -> v?.toString()?.takeIf { it.isNotEmpty() }?.let { fields += ItemField(label(key), it, if (key.contains("pin", true) || key.contains("secret", true)) 1 else 0) }
                }
            }
            val base = ItemDraft(name = r.str("title") ?: "(no name)", notes = r.str("notes").orEmpty(), fields = fields)
            val c = card
            val draft = if (c != null) {
                val exp = c.str("cardExpirationDate").orEmpty().split('/')
                base.copy(type = ItemType.CARD, number = c.str("cardNumber").orEmpty(), code = c.str("cardSecurityCode").orEmpty(),
                    expMonth = exp.getOrNull(0)?.trimStart('0').orEmpty(), expYear = exp.getOrNull(1).orEmpty(),
                    cardholderName = (custom.opt("text:cardholderName") ?: "").toString())
            } else if (r.str("login") == null && r.str("password") == null && r.str("login_url") == null && r.str("\$type") !in listOf(null, "login"))
                base.copy(type = ItemType.NOTE)
            else base.copy(type = ItemType.LOGIN, username = r.str("login").orEmpty(), password = r.str("password").orEmpty(), totp = totp,
                uris = listOfNotNull(r.str("login_url")).ifEmpty { listOf("") })
            ImportedItem(if (draft.type != ItemType.LOGIN && totp.isNotEmpty()) draft.copy(fields = draft.fields + ItemField("One-time code", totp, 1)) else draft, folder)
        }
        return ImportPlan(items, 0, 0, "JSON")
    }

    private fun csv(text: String): ImportPlan {
        val rows = OnePasswordImport.csv(text).filter { r -> r.any { it.isNotBlank() } }
        if (rows.isEmpty()) throw ImportException("That file is empty.")
        if (rows.first().size < 6) throw ImportException("That CSV doesn't look like a Keeper export.")
        val items = rows.map { r ->
            fun g(i: Int) = r.getOrNull(i).orEmpty()
            var totp = ""
            val fields = buildList {
                var i = 7
                while (i + 1 < r.size) {
                    val (k, v) = g(i) to g(i + 1)
                    if (k.startsWith("TFC:") && totp.isEmpty()) totp = v else if (k.isNotBlank() || v.isNotBlank()) add(ItemField(k.ifBlank { "Field" }, v, 0))
                    i += 2
                }
            }
            val folder = listOf(g(6), g(0)).map { it.trim() }.filter { it.isNotEmpty() }.joinToString("/").replace('\\', '/').takeIf { it.isNotEmpty() }
            ImportedItem(ItemDraft(type = ItemType.LOGIN, name = g(1).trim().ifEmpty { "(no name)" }, username = g(2), password = g(3), totp = totp,
                uris = listOf(g(4).trim()).filter { it.isNotEmpty() }.ifEmpty { listOf("") }, notes = g(5), fields = fields), folder)
        }
        return ImportPlan(items, 0, 0, "CSV")
    }

    /** `text:Security Question` → "Security Question"; `$pinCode` → "Pin code". */
    private fun label(key: String) = key.substringAfter(':').removePrefix("$").replace(Regex("([a-z])([A-Z])"), "$1 $2")
        .replaceFirstChar { it.uppercase() }.substringBefore(":")

    private fun flatten(v: Any): String = when (v) {
        is JSONObject -> v.keys().asSequence().mapNotNull { k -> v.opt(k)?.toString()?.takeIf { it.isNotEmpty() } }.joinToString(", ")
        is org.json.JSONArray -> (0 until v.length()).joinToString(", ") { flatten(v.get(it)) }
        else -> v.toString()
    }
}
