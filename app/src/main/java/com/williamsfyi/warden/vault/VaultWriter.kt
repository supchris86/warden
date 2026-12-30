/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.vault

import com.williamsfyi.warden.crypto.WardenCrypto
import com.williamsfyi.warden.crypto.WardenCrypto.SymmetricKey
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** What the editor fills in. Everything is plain text here; [VaultWriter] encrypts it. */
data class ItemDraft(
    val id: String? = null,
    val type: ItemType = ItemType.LOGIN,
    val name: String = "",
    val notes: String = "",
    val folderId: String? = null,
    val favorite: Boolean = false,
    val reprompt: Boolean = false,
    val username: String = "",
    val password: String = "",
    val totp: String = "",
    val uris: List<String> = listOf(""),
    val cardholderName: String = "",
    val brand: String = "",
    val number: String = "",
    val expMonth: String = "",
    val expYear: String = "",
    val code: String = "",
    val identity: Map<String, String> = emptyMap(),
    val privateKey: String = "",
    val publicKey: String = "",
    val fingerprint: String = "",
    val fields: List<ItemField> = emptyList(),
) {
    companion object {
        fun of(item: VaultItem) = ItemDraft(
            id = item.id, type = item.type, name = item.name, notes = item.notes.orEmpty(), folderId = item.folderId,
            favorite = item.favorite, reprompt = item.reprompt,
            username = item.login?.username.orEmpty(), password = item.login?.password.orEmpty(), totp = item.login?.totp.orEmpty(),
            uris = item.login?.uris?.map { it.uri }?.ifEmpty { listOf("") } ?: listOf(""),
            cardholderName = item.card?.cardholderName.orEmpty(), brand = item.card?.brand.orEmpty(), number = item.card?.number.orEmpty(),
            expMonth = item.card?.expMonth.orEmpty(), expYear = item.card?.expYear.orEmpty(), code = item.card?.code.orEmpty(),
            identity = item.identity?.byKey ?: emptyMap(),
            privateKey = item.sshKey?.privateKey.orEmpty(), publicKey = item.sshKey?.publicKey.orEmpty(), fingerprint = item.sshKey?.fingerprint.orEmpty(),
            fields = item.fields,
        )
    }
}

/**
 * Builds the encrypted request for Vaultwarden's cipher endpoints. An edit starts from the item exactly as the server
 * sent it, so whatever Warden doesn't edit (passkeys, attachments, URI match rules, linked fields, the item's own
 * key) goes back unchanged.
 */
object VaultWriter {
    /** Keys in a sync answer that describe the item on the server and aren't part of a request. */
    // archivedDate is sent back as it was: Vaultwarden reads a missing or null one as "unarchive".
    private val RESPONSE_ONLY = listOf("id", "object", "revisionDate", "creationDate", "deletedDate", "edit", Outbox.LOCAL_FLAG,
        "viewPassword", "permissions", "collectionIds", "attachments", "organizationUseTotp", "data")

    /**
     * The key an item's fields are encrypted with: its own item key when it has one, else its organization's key or
     * the account's key. Null when this device doesn't hold that key.
     */
    fun keyFor(raw: JSONObject?, keys: Keyring): SymmetricKey? {
        val outer = raw?.str("organizationId")?.let { keys.orgs[it] ?: return null } ?: keys.user
        val itemKey = raw?.str("key") ?: return outer
        return runCatching { SymmetricKey.of(WardenCrypto.decrypt(WardenCrypto.EncString.parse(itemKey), outer)) }.getOrNull()
    }

    fun request(draft: ItemDraft, raw: JSONObject?, key: SymmetricKey, previous: VaultItem?, now: Instant = Instant.now()): JSONObject {
        fun e(s: String?): Any = s?.takeIf { it.isNotEmpty() }?.let { WardenCrypto.encryptString(it, key) } ?: JSONObject.NULL
        val r = raw?.let { JSONObject(it.toString()) } ?: JSONObject()
        val revision = raw?.str("revisionDate")
        RESPONSE_ONLY.forEach { r.remove(it) }
        if (draft.id == null) r.remove("archivedDate") // a clone or a new item starts out in the vault
        if (revision != null) r.put("lastKnownRevisionDate", revision)
        if (raw == null) r.put("organizationId", JSONObject.NULL)
        r.put("type", draft.type.code)
        r.put("folderId", draft.folderId ?: JSONObject.NULL)
        r.put("favorite", draft.favorite)
        r.put("reprompt", if (draft.reprompt) 1 else 0)
        r.put("name", e(draft.name.trim().ifEmpty { "(no name)" }))
        r.put("notes", e(draft.notes))

        val rawFields = raw?.optJSONArray("fields")
        r.put("fields", JSONArray().also { a ->
            draft.fields.forEach { f ->
                a.put(JSONObject().put("name", e(f.name)).put("value", e(f.value)).put("type", f.type)
                    .put("linkedId", f.linkedId ?: JSONObject.NULL))
            }
        }.takeIf { it.length() > 0 || rawFields != null } ?: JSONObject.NULL)

        listOf("login", "card", "identity", "secureNote", "sshKey").forEach { r.put(it, JSONObject.NULL) }
        when (draft.type) {
            ItemType.LOGIN -> {
                val l = raw?.optJSONObject("login")?.let { JSONObject(it.toString()) } ?: JSONObject()
                l.put("username", e(draft.username)).put("totp", e(draft.totp.trim()))
                val oldPassword = previous?.login?.password
                l.put("password", e(draft.password))
                if (oldPassword != null && oldPassword.isNotEmpty() && oldPassword != draft.password) {
                    // The old password goes into the history (newest first, five kept), as Bitwarden's apps do.
                    val history = JSONArray().put(JSONObject().put("password", e(oldPassword)).put("lastUsedDate", now.toString()))
                    r.optJSONArray("passwordHistory")?.let { old -> for (i in 0 until minOf(old.length(), 4)) history.put(old.get(i)) }
                    r.put("passwordHistory", history)
                    l.put("passwordRevisionDate", now.toString())
                }
                val oldUris = previous?.login?.uris.orEmpty()
                val oldRaw = raw?.optJSONObject("login")?.optJSONArray("uris")
                l.put("uris", JSONArray().also { a ->
                    draft.uris.map { it.trim() }.filter { it.isNotEmpty() }.forEach { u ->
                        val i = oldUris.indexOfFirst { it.uri == u }
                        val o = if (i >= 0 && oldRaw != null && i < oldRaw.length()) JSONObject(oldRaw.getJSONObject(i).toString()) else JSONObject().put("match", JSONObject.NULL)
                        o.put("uri", e(u))
                        o.put("uriChecksum", WardenCrypto.encryptString(WardenCrypto.b64(WardenCrypto.sha256(u.toByteArray())), key))
                        a.put(o)
                    }
                })
                r.put("login", l)
            }
            ItemType.NOTE -> r.put("secureNote", JSONObject().put("type", 0))
            ItemType.CARD -> r.put("card", JSONObject()
                .put("cardholderName", e(draft.cardholderName)).put("brand", e(draft.brand)).put("number", e(draft.number.replace(" ", "")))
                .put("expMonth", e(draft.expMonth)).put("expYear", e(draft.expYear)).put("code", e(draft.code)))
            ItemType.IDENTITY -> r.put("identity", JSONObject().also { o ->
                VaultReader.IDENTITY_FIELDS.forEach { (k, _) -> o.put(k, e(draft.identity[k]?.trim())) }
            })
            ItemType.SSH_KEY -> r.put("sshKey", JSONObject()
                .put("privateKey", e(draft.privateKey)).put("publicKey", e(draft.publicKey)).put("keyFingerprint", e(draft.fingerprint)))
        }
        return r
    }

    /** Puts a cipher the server sent back (after a save) into the saved sync answer, replacing the old copy. */
    fun replaceCipher(sync: JSONObject, cipher: JSONObject): JSONObject {
        val id = cipher.str("id")
        val old = sync.optJSONArray("ciphers") ?: JSONArray()
        val next = JSONArray()
        var placed = false
        for (i in 0 until old.length()) {
            val c = old.optJSONObject(i) ?: continue
            if (id != null && c.str("id") == id) { next.put(cipher); placed = true } else next.put(c)
        }
        if (!placed) next.put(cipher)
        sync.put("ciphers", next)
        return sync
    }

    fun removeCipher(sync: JSONObject, id: String): JSONObject {
        val old = sync.optJSONArray("ciphers") ?: return sync
        val next = JSONArray()
        for (i in 0 until old.length()) old.optJSONObject(i)?.let { if (it.str("id") != id) next.put(it) }
        sync.put("ciphers", next)
        return sync
    }

    fun addFolder(sync: JSONObject, folder: JSONObject): JSONObject {
        val a = sync.optJSONArray("folders") ?: JSONArray().also { sync.put("folders", it) }
        a.put(folder)
        return sync
    }
}
