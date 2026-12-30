/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.backup

import com.williamsfyi.warden.api.ClientCerts
import com.williamsfyi.warden.api.TailscaleDns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Mailflare Drive, for Warden's backups: Sign in with Mailflare (the browser, PKCE, the `warden` app on Mailflare's
 * list) gives Warden a Drive session of its own. It only ever writes to a "Warden backups" folder.
 */
class MailflareDrive(private val origin: String, private val session: String) {
    class SignedOut : Exception("Sign in to Mailflare Drive again to keep backing up")
    class DriveException(message: String) : Exception(message)

    private val http = ClientCerts.apply(OkHttpClient.Builder()).dns(TailscaleDns)
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS).build()

    private fun call(method: String, path: String, body: ByteArray? = null, type: String = "application/json"): JSONObject {
        val b = Request.Builder().url(origin + path).header("Authorization", "Bearer $session").header("Accept", "application/json")
        b.method(method, body?.toRequestBody(type.toMediaType()) ?: if (method == "GET") null else ByteArray(0).toRequestBody(type.toMediaType()))
        http.newCall(b.build()).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (r.code == 401) throw SignedOut()
            if (!r.isSuccessful) {
                val msg = runCatching { JSONObject(text).optString("error") }.getOrNull()?.takeIf { it.isNotEmpty() }
                throw DriveException(msg?.let { "Drive: $it" } ?: "Mailflare Drive answered ${r.code}")
            }
            return if (text.isBlank()) JSONObject() else runCatching { JSONObject(text) }.getOrElse { JSONObject() }
        }
    }

    private fun json(method: String, path: String, body: JSONObject?) = call(method, path, (body ?: JSONObject()).toString().toByteArray())
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    data class File(val id: String, val name: String, val updatedAt: String)

    private fun list(parent: String?): List<JSONObject> {
        val a: JSONArray = call("GET", if (parent == null) "/api/drive/items" else "/api/drive/items?parent=${enc(parent)}").optJSONArray("items") ?: JSONArray()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.isNull("trashedAt") || !it.has("trashedAt") }
    }

    /** The "Warden backups" folder at the top of Drive (made the first time). */
    fun folder(name: String = FOLDER): String {
        list(null).firstOrNull { it.optString("kind") == "folder" && it.optString("name") == name }?.let { return it.optString("id") }
        val made = json("POST", "/api/drive/items", JSONObject().put("name", name).put("parentId", JSONObject.NULL))
        return (made.optJSONObject("item") ?: made).optString("id").ifEmpty { throw DriveException("Drive didn't make the backups folder") }
    }

    /** Uploads [bytes] as [name] into [parent], in Drive's resumable parts. */
    fun upload(parent: String, name: String, bytes: ByteArray, type: String = "application/json") {
        val start = json("POST", "/api/drive/upload", JSONObject().put("name", name).put("size", bytes.size).put("contentType", type)
            .put("parentId", parent).put("fingerprint", "${System.currentTimeMillis()}-${bytes.size}-${enc(name)}".take(100)))
        if (start.optBoolean("complete")) return
        val id = start.optString("id").ifEmpty { throw DriveException("Drive didn't start the upload") }
        val partSize = start.optLong("partSize", bytes.size.toLong()).coerceAtLeast(1)
        val parts = start.optInt("parts", 1)
        for (i in 0 until parts) {
            val from = (i * partSize).toInt(); val to = minOf(bytes.size, (from + partSize).toInt())
            var attempt = 0
            while (true) {
                try { call("PUT", "/api/drive/upload/${enc(id)}?part=${i + 1}", bytes.copyOfRange(from, to), "application/octet-stream"); break }
                catch (e: SignedOut) { throw e }
                catch (e: Exception) { if (++attempt >= 4) throw e; Thread.sleep(1000L shl (attempt - 1)) }
            }
        }
        json("POST", "/api/drive/upload/${enc(id)}", null)
    }

    /** Files in [parent] whose names start with [prefix], newest name first (backup names sort by date). */
    fun files(parent: String, prefix: String): List<File> = list(parent)
        .filter { it.optString("kind") != "folder" && it.optString("name").startsWith(prefix) }
        .map { File(it.optString("id"), it.optString("name"), it.optString("updatedAt")) }
        .sortedByDescending { it.name }

    /** Into Drive's trash (it can be restored from Drive on the web for 30 days). */
    fun trash(ids: List<String>) {
        if (ids.isEmpty()) return
        json("POST", "/api/drive/items/bulk", JSONObject().put("action", "trash").put("ids", JSONArray(ids)))
    }

    companion object {
        const val FOLDER = "Warden backups"
        const val CLIENT_ID = "warden"
        const val REDIRECT = "com.williamsfyi.warden:/sso"

        fun approveUrl(origin: String, state: String, challenge: String, device: String) =
            "$origin/api/auth/sso/approve?client_id=$CLIENT_ID&redirect_uri=${URLEncoder.encode(REDIRECT, "UTF-8")}" +
                "&state=${URLEncoder.encode(state, "UTF-8")}&code_challenge=$challenge&code_challenge_method=S256&device_name=${URLEncoder.encode(device, "UTF-8")}"

        /** Trades the one-time code for a Drive session: (session, email). */
        fun exchange(origin: String, code: String, verifier: String): Pair<String, String> {
            val http = ClientCerts.apply(OkHttpClient.Builder()).dns(TailscaleDns).callTimeout(30, TimeUnit.SECONDS).build()
            val body = JSONObject().put("code", code).put("codeVerifier", verifier).put("clientId", CLIENT_ID).put("redirectUri", REDIRECT)
            val req = Request.Builder().url("$origin/api/auth/sso/token").header("Accept", "application/json")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            http.newCall(req).execute().use { r ->
                val o = runCatching { JSONObject(r.body?.string().orEmpty()) }.getOrDefault(JSONObject())
                if (r.code == 404) throw DriveException("This Mailflare doesn't have Sign in with Mailflare yet")
                if (!r.isSuccessful) throw DriveException(o.optString("error").ifEmpty { "Mailflare didn't sign you in (${r.code})" })
                val s = o.optString("session").ifEmpty { throw DriveException("Mailflare didn't send a Drive session. Update Mailflare's server, then try again.") }
                return s to o.optString("email")
            }
        }
    }
}
