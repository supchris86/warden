/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.vault

import android.content.Context
import com.williamsfyi.warden.Warden
import org.json.JSONObject

/**
 * One-tap password change: Warden makes a new password (with your generator settings), copies it, and opens the
 * site's change-password page. The old password stays in the item until you say the change worked; then the new one
 * is saved and the old one goes to the item's password history. Until then the new one waits on the item, sealed with
 * your account key, so you can copy it again, save it, or throw it away.
 *
 * The page is the site's own `/.well-known/change-password` address (a web standard that sends you to the right page);
 * sites that don't have it show their home page instead.
 */
object PasswordChange {
    data class Pending(val itemId: String, val password: String, val since: Long)

    /** The address to open for [item]'s site, or null for an item without a web address. */
    fun changeUrl(item: VaultItem): String? {
        val host = item.login?.uris.orEmpty().asSequence().mapNotNull { u ->
            val s = u.uri.trim()
            if (!(s.startsWith("https://", true) || s.startsWith("http://", true) || (!s.contains("://") && s.contains('.')))) return@mapNotNull null
            runCatching { java.net.URI(if ("://" in s) s else "https://$s").host }.getOrNull()?.lowercase()?.takeIf { it.contains('.') }
        }.firstOrNull() ?: return null
        return "https://$host/.well-known/change-password"
    }

    fun newPassword(context: Context): String {
        val p = context.getSharedPreferences("generator", Context.MODE_PRIVATE)
        val o = Generator.PasswordOptions(p.getInt("length", 20).coerceIn(12, 64), p.getBoolean("upper", true), p.getBoolean("lower", true),
            p.getBoolean("digits", true), p.getBoolean("symbols", true), p.getBoolean("avoid", true))
        return Generator.password(o)
    }

    private fun key(w: Warden, id: String) = w.setting("pw-change-$id")

    /** Makes and keeps the new password for [item]. */
    fun start(w: Warden, item: VaultItem): Pending {
        val pw = newPassword(w.appContext)
        val sealed = w.sealForAccount(pw) ?: throw IllegalStateException("Warden is locked")
        val now = System.currentTimeMillis()
        w.settings.edit().putString(key(w, item.id), JSONObject().put("p", sealed).put("t", now).toString()).apply()
        runCatching { w.addToHistory(pw) }
        return Pending(item.id, pw, now)
    }

    fun pending(w: Warden, id: String): Pending? {
        val o = w.settings.getString(key(w, id), null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val pw = w.openForAccount(o.optString("p")) ?: return null
        return Pending(id, pw, o.optLong("t"))
    }

    fun forget(w: Warden, id: String) = w.settings.edit().remove(key(w, id)).apply()

    /** The change worked: the new password goes into the item (the old one into its history). */
    suspend fun save(w: Warden, item: VaultItem) {
        val p = pending(w, item.id) ?: return
        w.saveItem(ItemDraft.of(item).copy(password = p.password))
        forget(w, item.id)
    }
}
