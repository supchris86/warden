/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.vault

import com.williamsfyi.warden.crypto.WardenCrypto
import org.json.JSONArray
import org.json.JSONObject

/** The vault as an unencrypted JSON export in the format Bitwarden and Vaultwarden import. Personal items only. */
object Export {
    fun json(vault: Vault): String {
        fun n(s: String?): Any = s?.takeIf { it.isNotEmpty() } ?: JSONObject.NULL
        val folders = JSONArray().also { a -> vault.folders.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name)) } }
        val items = JSONArray()
        vault.items.filter { !it.deleted && it.organizationId == null && it.problems == 0 }.forEach { i ->
            val o = JSONObject().put("id", i.id).put("organizationId", JSONObject.NULL).put("folderId", n(i.folderId))
                .put("type", i.type.code).put("reprompt", if (i.reprompt) 1 else 0).put("name", i.name).put("notes", n(i.notes))
                .put("favorite", i.favorite).put("collectionIds", JSONObject.NULL)
                .put("fields", JSONArray().also { a -> i.fields.forEach { f -> a.put(JSONObject().put("name", f.name).put("value", f.value).put("type", f.type).put("linkedId", f.linkedId ?: JSONObject.NULL)) } })
            when (i.type) {
                ItemType.LOGIN -> i.login?.let { l ->
                    o.put("login", JSONObject().put("username", n(l.username)).put("password", n(l.password)).put("totp", n(l.totp))
                        .put("uris", JSONArray().also { a -> l.uris.forEach { u -> a.put(JSONObject().put("uri", u.uri).put("match", u.match ?: JSONObject.NULL)) } }))
                }
                ItemType.NOTE -> o.put("secureNote", JSONObject().put("type", 0))
                ItemType.CARD -> i.card?.let { c ->
                    o.put("card", JSONObject().put("cardholderName", n(c.cardholderName)).put("brand", n(c.brand)).put("number", n(c.number))
                        .put("expMonth", n(c.expMonth)).put("expYear", n(c.expYear)).put("code", n(c.code)))
                }
                ItemType.IDENTITY -> o.put("identity", JSONObject().also { id ->
                    VaultReader.IDENTITY_FIELDS.forEach { (k, _) -> id.put(k, n(i.identity?.byKey?.get(k))) }
                })
                ItemType.SSH_KEY -> i.sshKey?.let { k ->
                    o.put("sshKey", JSONObject().put("privateKey", n(k.privateKey)).put("publicKey", n(k.publicKey)).put("keyFingerprint", n(k.fingerprint)))
                }
            }
            if (i.passwordHistory.isNotEmpty()) o.put("passwordHistory", JSONArray().also { a ->
                i.passwordHistory.forEach { h -> a.put(JSONObject().put("password", h.password).put("lastUsedDate", n(h.lastUsedDate))) }
            })
            items.put(o)
        }
        return JSONObject().put("encrypted", false).put("folders", folders).put("items", items).toString(2)
    }

    /**
     * Bitwarden's CSV export: logins and secure notes only (the format has no columns for cards, identities or SSH
     * keys). Columns: folder, favorite, type, name, notes, fields, reprompt, login_uri, login_username, login_password,
     * login_totp. Custom fields are "name: value" lines; several websites are comma-separated.
     */
    fun csv(vault: Vault): String {
        val folders = vault.folders.associate { it.id to it.name }
        val sb = StringBuilder("folder,favorite,type,name,notes,fields,reprompt,login_uri,login_username,login_password,login_totp\n")
        vault.items.filter { !it.deleted && it.organizationId == null && it.problems == 0 && (it.type == ItemType.LOGIN || it.type == ItemType.NOTE) }.forEach { i ->
            val login = i.login
            val row = listOf(
                i.folderId?.let { folders[it] }.orEmpty(), if (i.favorite) "1" else "", if (i.type == ItemType.LOGIN) "login" else "note",
                i.name, i.notes.orEmpty(), i.fields.joinToString("\n") { "${it.name}: ${it.value}" }, if (i.reprompt) "1" else "0",
                login?.uris?.joinToString(",") { it.uri }.orEmpty(), login?.username.orEmpty(), login?.password.orEmpty(), login?.totp.orEmpty(),
            )
            sb.append(row.joinToString(",") { cell(it) }).append('\n')
        }
        return sb.toString()
    }

    /** One CSV cell, quoted when it has a comma, quote or line break. */
    internal fun cell(v: String): String = if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v

    /**
     * Bitwarden's encrypted export locked to this account: the items stay encrypted with the account's keys, so only
     * this account can import the file again (in Warden, Bitwarden or the web vault).
     */
    fun accountEncrypted(sync: JSONObject, userKey: WardenCrypto.SymmetricKey): String {
        val folders = JSONArray()
        sync.optJSONArray("folders")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { f -> folders.put(JSONObject().put("id", f.optString("id")).put("name", f.opt("name"))) } }
        val items = JSONArray()
        sync.optJSONArray("ciphers")?.let { a ->
            for (i in 0 until a.length()) {
                val c = a.optJSONObject(i) ?: continue
                if (!c.isNull("organizationId") && c.has("organizationId") || (c.has("deletedDate") && !c.isNull("deletedDate"))) continue
                val o = JSONObject(c.toString())
                listOf("object", "edit", "viewPassword", "permissions", "attachments", "organizationUseTotp", "data", "deletedDate").forEach { o.remove(it) }
                o.put("organizationId", JSONObject.NULL).put("collectionIds", JSONObject.NULL)
                items.put(o)
            }
        }
        return JSONObject().put("encrypted", true)
            .put("encKeyValidation_DO_NOT_EDIT", WardenCrypto.encryptString(java.util.UUID.randomUUID().toString(), userKey))
            .put("folders", folders).put("items", items).toString(2)
    }

    /** PBKDF2-SHA256 rounds for password-protected exports (Bitwarden's default). */
    const val PROTECTED_ITERATIONS = 600_000

    /**
     * Bitwarden's password-protected export: the plain JSON export, encrypted with a key made from a password of your
     * choosing (PBKDF2-SHA256, 600,000 rounds, a random salt, then stretched like a master key). Any Bitwarden-compatible
     * app can import it with that password, under any account.
     */
    fun passwordProtected(plainJson: String, password: String, salt: String = WardenCrypto.b64(WardenCrypto.randomBytes(16))): String {
        val key = protectedKey(password, salt, PROTECTED_ITERATIONS)
        try { return protectedWith(plainJson, key, salt) } finally { key.wipe() }
    }

    /** A password-protected export with a key already made from the password (and [salt]): automatic backups. */
    fun protectedWith(plainJson: String, key: WardenCrypto.SymmetricKey, salt: String): String =
        JSONObject().put("encrypted", true).put("passwordProtected", true).put("salt", salt)
            .put("kdfType", 0).put("kdfIterations", PROTECTED_ITERATIONS).put("kdfMemory", JSONObject.NULL).put("kdfParallelism", JSONObject.NULL)
            .put("encKeyValidation_DO_NOT_EDIT", WardenCrypto.encryptString(java.util.UUID.randomUUID().toString(), key))
            .put("data", WardenCrypto.encryptString(plainJson, key)).toString(2)

    /** The key for a password-protected export: the salt is used as text, as Bitwarden does. */
    fun protectedKey(password: String, salt: String, iterations: Int): WardenCrypto.SymmetricKey {
        val mk = WardenCrypto.pbkdf2(password.toByteArray(Charsets.UTF_8), salt.toByteArray(Charsets.UTF_8), iterations, 32)
        try { return WardenCrypto.stretch(mk) } finally { mk.fill(0) }
    }
}
