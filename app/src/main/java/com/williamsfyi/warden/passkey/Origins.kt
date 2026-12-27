/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.passkey

import android.content.Context
import android.content.pm.SigningInfo
import androidx.credentials.provider.CallingAppInfo
import com.williamsfyi.warden.api.TailscaleDns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Who is asking for a passkey. A browser on Google's list of privileged browsers passes the web origin of the page;
 * any other app gets an "android:apk-key-hash:" origin and may use a site's passkeys only if that site lists the app
 * in its Digital Asset Links file (as Google Password Manager requires too).
 */
object Origins {
    private const val ALLOWLIST_URL = "https://www.gstatic.com/gpm-passkeys-privileged-apps/apps.json"
    private val http = OkHttpClient.Builder().dns(TailscaleDns).connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false).build()

    class Caller(val origin: String, val isBrowser: Boolean)

    /** The browser list, refreshed once a day and kept for when the phone is offline. */
    private fun allowlist(context: Context): String? {
        val f = File(context.filesDir, "privileged-browsers.json")
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < 86_400_000L) return f.readText()
        val fresh = runCatching {
            http.newCall(Request.Builder().url(ALLOWLIST_URL).build()).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        }.getOrNull()?.takeIf { runCatching { JSONObject(it).getJSONArray("apps") }.isSuccess }
        if (fresh != null) { f.writeText(fresh); return fresh }
        return if (f.exists()) f.readText() else null
    }

    /** Works out the caller's origin, checking it may use [rpId]; throws with a reason when it may not. */
    fun resolve(context: Context, app: CallingAppInfo, rpId: String): Caller {
        if (app.isOriginPopulated()) {
            val list = allowlist(context) ?: throw SecurityException("Couldn't check the browser (offline?). Try again.")
            val origin = runCatching { app.getOrigin(list) }.getOrNull()
                ?: throw SecurityException("${app.packageName} isn't a browser Warden can trust with passkeys")
            val host = WebAuthn.originHost(origin) ?: throw SecurityException("Bad origin")
            if (host != rpId && !host.endsWith(".$rpId")) throw SecurityException("$host can't use passkeys for $rpId")
            return Caller(origin.trimEnd('/'), true)
        }
        val certs = signingCerts(app.signingInfo)
        if (certs.isEmpty()) throw SecurityException("Couldn't read the app's signature")
        if (!assetLinked(rpId, app.packageName, certs)) throw SecurityException("$rpId hasn't linked ${app.packageName} to its passkeys")
        return Caller("android:apk-key-hash:" + WebAuthn.b64u(certs.first()), false)
    }

    private fun signingCerts(info: SigningInfo): List<ByteArray> {
        val sigs = if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        return sigs.orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()) }
    }

    /** https://<rpId>/.well-known/assetlinks.json lists the app (package and certificate) for sign-in credentials. */
    private fun assetLinked(rpId: String, pkg: String, certs: List<ByteArray>): Boolean {
        val text = runCatching {
            http.newCall(Request.Builder().url("https://$rpId/.well-known/assetlinks.json").build()).execute()
                .use { r -> if (r.isSuccessful) r.body?.string() else null }
        }.getOrNull() ?: return false
        val wanted = certs.map { c -> c.joinToString(":") { "%02X".format(it) } }.toSet()
        val a = runCatching { JSONArray(text) }.getOrNull() ?: return false
        for (i in 0 until a.length()) {
            val s = a.optJSONObject(i) ?: continue
            val rel = s.optJSONArray("relation") ?: continue
            val ok = (0 until rel.length()).any { rel.optString(it) in setOf("delegate_permission/common.get_login_creds", "delegate_permission/common.handle_all_urls") }
            val t = s.optJSONObject("target") ?: continue
            if (!ok || t.optString("namespace") != "android_app" || t.optString("package_name") != pkg) continue
            val fps = t.optJSONArray("sha256_cert_fingerprints") ?: continue
            if ((0 until fps.length()).any { fps.optString(it).uppercase() in wanted }) return true
        }
        return false
    }
}
