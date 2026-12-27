/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.vault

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
}
