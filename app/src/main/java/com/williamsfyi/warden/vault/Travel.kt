/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.vault

import com.williamsfyi.warden.Warden
import org.json.JSONArray
import org.json.JSONObject

/**
 * Travel mode: before a trip (a border, anywhere the phone might be looked through), keep only the folders you choose
 * on this phone. Everything else is removed from the phone's copy of the vault, not just hidden: it isn't in the
 * sealed vault file, in search, autofill, passkeys or exports. The server and your other devices keep it all.
 *
 * Each sync while travel mode is on brings back only what's kept. Turning it off asks for the master password (not the
 * PIN or a fingerprint), then syncs everything back.
 */
object Travel {
    data class Settings(val on: Boolean, val folders: Set<String>, val noFolder: Boolean, val organizations: Boolean)

    fun read(w: Warden): Settings = w.settings.let { p ->
        Settings(p.getBoolean(w.setting("travel-on"), false), p.getStringSet(w.setting("travel-folders"), emptySet()).orEmpty(),
            p.getBoolean(w.setting("travel-nofolder"), false), p.getBoolean(w.setting("travel-orgs"), false))
    }

    fun isOn(w: Warden) = w.settings.getBoolean(w.setting("travel-on"), false)

    fun save(w: Warden, s: Settings) {
        w.settings.edit().putBoolean(w.setting("travel-on"), s.on).putStringSet(w.setting("travel-folders"), s.folders)
            .putBoolean(w.setting("travel-nofolder"), s.noFolder).putBoolean(w.setting("travel-orgs"), s.organizations).apply()
    }

    /** Removes what travel mode doesn't keep from a sync answer (in place), when it's on. */
    fun filter(w: Warden, sync: JSONObject): JSONObject {
        val s = read(w)
        return if (s.on) apply(sync, s) else sync
    }

    /** The rule itself: an item stays if it's in a kept folder (or in none, or in an organization, when those are kept). */
    fun keeps(cipher: JSONObject, s: Settings): Boolean {
        val org = cipher.optString("organizationId").takeIf { it.isNotEmpty() && it != "null" }
        if (org != null) return s.organizations
        val folder = cipher.optString("folderId").takeIf { it.isNotEmpty() && it != "null" }
        return if (folder == null) s.noFolder else folder in s.folders
    }

    fun apply(sync: JSONObject, s: Settings): JSONObject {
        sync.optJSONArray("ciphers")?.let { old ->
            val kept = JSONArray()
            for (i in 0 until old.length()) old.optJSONObject(i)?.let { if (keeps(it, s)) kept.put(it) }
            sync.put("ciphers", kept)
        }
        // Folder names can say a lot by themselves: only the kept ones stay.
        sync.optJSONArray("folders")?.let { old ->
            val kept = JSONArray()
            for (i in 0 until old.length()) old.optJSONObject(i)?.let { if (it.optString("id") in s.folders) kept.put(it) }
            sync.put("folders", kept)
        }
        if (!s.organizations) {
            sync.put("collections", JSONArray())
        }
        return sync
    }
}
