/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.backup

import com.williamsfyi.warden.api.ClientCerts
import com.williamsfyi.warden.api.TailscaleDns
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * A WebDAV folder for backups: Nextcloud, ownCloud, Synology, a NAS, Fastmail Files, Koofr, most self-hosted storage.
 * [folderUrl] is the folder itself (made if it isn't there), for Nextcloud something like
 * `https://cloud.example.com/remote.php/dav/files/you/Warden backups/`. Use an app password where the service has them.
 */
class WebDav(folderUrl: String, private val user: String, private val password: String) {
    class DavException(message: String) : Exception(message)

    val folder: String = normalise(folderUrl)

    private val http = ClientCerts.apply(OkHttpClient.Builder()).dns(TailscaleDns)
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS).build()

    private fun call(method: String, url: String, body: ByteArray? = null, type: String = "application/octet-stream",
                     headers: Map<String, String> = emptyMap()): Pair<Int, String> {
        val b = Request.Builder().url(url).header("Authorization", Credentials.basic(user, password, Charsets.UTF_8))
        headers.forEach { (k, v) -> b.header(k, v) }
        b.method(method, body?.toRequestBody(type.toMediaType()))
        return try {
            http.newCall(b.build()).execute().use { r -> r.code to (r.body?.string().orEmpty()) }
        } catch (e: java.io.IOException) { throw DavException("Couldn't reach ${URI(url).host}: ${e.message ?: "no answer"}") }
    }

    private fun check(code: Int, what: String) {
        when {
            code in 200..299 -> {}
            code == 401 || code == 403 -> throw DavException("The WebDAV server didn't accept that user name and password")
            code == 404 || code == 409 -> throw DavException("The WebDAV folder's parent doesn't exist. Check the address.")
            code == 507 -> throw DavException("The WebDAV storage is full")
            else -> throw DavException("$what didn't work (the server answered $code)")
        }
    }

    /** Checks the sign-in and makes the folder if needed. */
    fun prepare() {
        val (code, _) = call("PROPFIND", folder, "".toByteArray(), "application/xml", mapOf("Depth" to "0"))
        if (code == 404) { val (made, _) = call("MKCOL", folder); check(made, "Making the backups folder") }
        else check(code, "Opening the backups folder")
    }

    fun upload(name: String, bytes: ByteArray) {
        val (code, _) = call("PUT", folder + enc(name), bytes, "application/json")
        check(code, "Uploading the backup")
    }

    /** File names in the folder starting with [prefix]. */
    fun files(prefix: String): List<String> {
        val (code, xml) = call("PROPFIND", folder, PROPFIND.toByteArray(), "application/xml", mapOf("Depth" to "1"))
        check(code, "Listing the backups folder")
        return Regex("<(?:[a-zA-Z0-9]+:)?href>([^<]+)</(?:[a-zA-Z0-9]+:)?href>").findAll(xml)
            .map { URLDecoder.decode(it.groupValues[1].trim().trimEnd('/').substringAfterLast('/'), "UTF-8") }
            .filter { it.startsWith(prefix) }.distinct().toList()
    }

    fun delete(name: String) { call("DELETE", folder + enc(name)) }

    companion object {
        private const val PROPFIND = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:displayname/></d:prop></d:propfind>"""

        /** Spaces and other characters in the folder's path are escaped; it always ends in a slash. */
        fun normalise(url: String): String {
            val u = url.trim().let { if ("://" in it) it else "https://$it" }
            val i = u.indexOf('/', u.indexOf("://") + 3)
            if (i < 0) return "$u/"
            val path = u.substring(i).split('/').joinToString("/") { seg ->
                if (seg.contains('%')) seg else URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
            }
            return u.substring(0, i) + path.trimEnd('/') + "/"
        }

        private fun enc(name: String) = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
    }
}
