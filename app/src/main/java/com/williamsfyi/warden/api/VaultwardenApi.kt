/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.api

import com.williamsfyi.warden.crypto.WardenCrypto
import com.williamsfyi.warden.vault.VaultReader
import com.williamsfyi.warden.vault.str
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The parts of Vaultwarden's API (the Bitwarden server API) that Warden uses: prelogin, sign in with 2-step
 * verification, token refresh and the vault sync. Everything goes over HTTPS; the server only ever sees the master
 * password hash, never the master password.
 */
class VaultwardenApi(
    serverUrl: String,
    private val deviceId: String,
    private val deviceName: String,
    private val appVersion: String,
    private val http: OkHttpClient = defaultClient(),
) {
    val base: String = normaliseServer(serverUrl)

    sealed class TokenResult {
        data class Success(
            val accessToken: String, val refreshToken: String?, val expiresIn: Long,
            val protectedUserKey: String?, val kdf: WardenCrypto.KdfParams?, val rememberToken: String?,
        ) : TokenResult()
        /** Providers by number: 0 authenticator app, 1 email, 3 YubiKey OTP, 7 FIDO2/passkey... [emailHint] for 1. */
        data class TwoFactor(val providers: List<Int>, val emailHint: String?) : TokenResult()
        data class Failure(val message: String, val status: Int) : TokenResult()
    }

    class ApiException(message: String, val status: Int = 0) : IOException(message)

    fun prelogin(email: String): WardenCrypto.KdfParams {
        val body = JSONObject().put("email", email.trim().lowercase()).toString().toRequestBody(JSON)
        var res = call(Request.Builder().url("$base/identity/accounts/prelogin").post(body))
        if (res.code == 404) { res.close(); res = call(Request.Builder().url("$base/api/accounts/prelogin").post(body)) }
        res.use {
            val text = it.body?.string().orEmpty()
            if (!it.isSuccessful && ClientCerts.looksRequired(text)) throw ApiException(CERT_NEEDED, it.code)
            if (!it.isSuccessful) throw ApiException(errorMessage(text) ?: "The server answered ${it.code}", it.code)
            val j = VaultReader.parse(text)
            return WardenCrypto.KdfParams(
                type = j.optInt("kdf", WardenCrypto.KDF_PBKDF2),
                iterations = j.optInt("kdfIterations", 600000),
                memoryMiB = if (j.isNull("kdfMemory")) null else j.optInt("kdfMemory"),
                parallelism = if (j.isNull("kdfParallelism")) null else j.optInt("kdfParallelism"),
            )
        }
    }

    /**
     * Signs in with the master password hash. With [twoFactorProvider] and [twoFactorToken] it finishes a 2-step
     * sign-in; provider 5 with a saved remember token skips the 2-step on a device that was remembered.
     */
    fun login(email: String, passwordHash: String, twoFactorProvider: Int? = null, twoFactorToken: String? = null, remember: Boolean = false): TokenResult {
        val form = FormBody.Builder()
            .add("grant_type", "password")
            .add("username", email.trim().lowercase())
            .add("password", passwordHash)
            .add("scope", "api offline_access")
            .add("client_id", "mobile")
            .add("deviceType", DEVICE_TYPE)
            .add("deviceIdentifier", deviceId)
            .add("deviceName", deviceName)
        if (twoFactorProvider != null && twoFactorToken != null) {
            form.add("twoFactorToken", twoFactorToken).add("twoFactorProvider", twoFactorProvider.toString())
                .add("twoFactorRemember", if (remember) "1" else "0")
        }
        val req = Request.Builder().url("$base/identity/connect/token").post(form.build())
            .header("Auth-Email", WardenCrypto.b64url(email.trim().lowercase().toByteArray()))
        call(req).use { res -> return tokenResult(res) }
    }

    fun refresh(refreshToken: String): TokenResult {
        val form = FormBody.Builder().add("grant_type", "refresh_token").add("client_id", "mobile").add("refresh_token", refreshToken).build()
        call(Request.Builder().url("$base/identity/connect/token").post(form)).use { res -> return tokenResult(res) }
    }

    /** Asks the server to email a 2-step code (provider 1). */
    fun sendEmailCode(email: String, passwordHash: String) {
        val body = JSONObject().put("email", email.trim().lowercase()).put("masterPasswordHash", passwordHash)
            .put("deviceIdentifier", deviceId).toString().toRequestBody(JSON)
        call(Request.Builder().url("$base/api/two-factor/send-email-login").post(body)).use {
            if (!it.isSuccessful) throw ApiException(errorMessage(it.body?.string().orEmpty()) ?: "Couldn't send the code (${it.code})", it.code)
        }
    }

    /** The whole vault, still encrypted. */
    fun sync(accessToken: String): String {
        val req = Request.Builder().url("$base/api/sync?excludeDomains=true").get().header("Authorization", "Bearer $accessToken")
        call(req).use {
            val text = it.body?.string().orEmpty()
            if (!it.isSuccessful) throw ApiException(errorMessage(text) ?: "The server answered ${it.code}", it.code)
            return text
        }
    }

    /** Saves a new personal item, or changes an item; the server answers with the item as it now stands. */
    fun saveCipher(accessToken: String, id: String?, request: JSONObject): String {
        val body = request.toString().toRequestBody(JSON)
        val b = Request.Builder().header("Authorization", "Bearer $accessToken")
        if (id == null) b.url("$base/api/ciphers").post(body) else b.url("$base/api/ciphers/$id").put(body)
        return text(call(b), "Couldn't save the item")
    }

    /** Moves an item to the trash (it can be restored from the web vault for 30 days). */
    fun trashCipher(accessToken: String, id: String) {
        text(call(Request.Builder().url("$base/api/ciphers/$id/delete").put(ByteArray(0).toRequestBody(null))
            .header("Authorization", "Bearer $accessToken")), "Couldn't delete the item")
    }

    /**
     * Adds many items at once (Vaultwarden's import, as the web vault's Import uses): `ciphers`, the new `folders`
     * and `folderRelationships` (item index to folder index). The server answers with nothing; sync afterwards.
     */
    fun importCiphers(token: String, body: JSONObject) {
        text(call(authed("/api/ciphers/import", token).post(body.toString().toRequestBody(JSON))), "Couldn't import")
    }

    /** "Log in with device" requests waiting for this account ({"data": [...]}). */
    fun authRequests(token: String): String = text(call(authed("/api/auth-requests", token).get()), "Couldn't load sign-in requests")

    fun authRequest(token: String, id: String): String = text(call(authed("/api/auth-requests/$id", token).get()), "Couldn't load the sign-in request")

    /** Approves (with the wrapped user key) or denies a request. */
    fun answerAuthRequest(token: String, id: String, body: JSONObject): String =
        text(call(authed("/api/auth-requests/$id", token).put(body.toString().toRequestBody(JSON))), "Couldn't answer the sign-in request")

    /** The live-updates socket: wss://server/notifications/hub?access_token=… */
    fun liveUpdatesUrl(token: String): String = base.replaceFirst("https://", "wss://") + "/notifications/hub?access_token=" + java.net.URLEncoder.encode(token, "UTF-8")

    val client: OkHttpClient get() = http

    fun createFolder(accessToken: String, encryptedName: String): String =
        text(call(Request.Builder().url("$base/api/folders").post(JSONObject().put("name", encryptedName).toString().toRequestBody(JSON))
            .header("Authorization", "Bearer $accessToken")), "Couldn't make the folder")

    private fun authed(path: String, token: String) = Request.Builder().url("$base$path").header("Authorization", "Bearer $token")
    private val empty get() = ByteArray(0).toRequestBody(null)

    /** Takes an item out of the trash. */
    fun restoreCipher(token: String, id: String): String = text(call(authed("/api/ciphers/$id/restore", token).put(empty)), "Couldn't restore the item")

    /** Archives an item (for this user only) or puts it back in the vault. Answers with the item. */
    fun archiveCipher(token: String, id: String, archive: Boolean): String =
        text(call(authed("/api/ciphers/$id/${if (archive) "archive" else "unarchive"}", token).put(empty)),
            if (archive) "Couldn't archive the item" else "Couldn't take the item out of the archive")

    /** Deletes an item for good (from the trash). */
    fun deleteCipher(token: String, id: String) { text(call(authed("/api/ciphers/$id", token).delete()), "Couldn't delete the item") }

    fun renameFolder(token: String, id: String, encryptedName: String): String =
        text(call(authed("/api/folders/$id", token).put(JSONObject().put("name", encryptedName).toString().toRequestBody(JSON))), "Couldn't rename the folder")

    fun deleteFolder(token: String, id: String) { text(call(authed("/api/folders/$id", token).delete()), "Couldn't delete the folder") }

    fun createSend(token: String, body: JSONObject): String =
        text(call(authed("/api/sends", token).post(body.toString().toRequestBody(JSON))), "Couldn't make the Send")

    fun deleteSend(token: String, id: String) { text(call(authed("/api/sends/$id", token).delete()), "Couldn't delete the Send") }

    /** Where to download an attachment (Vaultwarden answers with a short-lived link). */
    fun attachmentInfo(token: String, cipherId: String, attachmentId: String): JSONObject =
        VaultReader.parse(text(call(authed("/api/ciphers/$cipherId/attachment/$attachmentId", token).get()), "Couldn't find the attachment"))

    /**
     * Starts adding an attachment (Bitwarden's v2 flow, which Vaultwarden supports): the server answers with where to
     * upload the encrypted file ({ attachmentId, url, fileUploadType, cipherResponse }).
     */
    fun attachmentV2(token: String, cipherId: String, body: JSONObject): JSONObject =
        VaultReader.parse(text(call(authed("/api/ciphers/$cipherId/attachment/v2", token).post(body.toString().toRequestBody(JSON))), "Couldn't add the attachment"))

    /** Starts a file Send ({ url, fileUploadType, sendResponse }). */
    fun sendFileV2(token: String, body: JSONObject): JSONObject =
        VaultReader.parse(text(call(authed("/api/sends/file/v2", token).post(body.toString().toRequestBody(JSON))), "Couldn't make the Send"))

    /**
     * Uploads an encrypted file to the address a v2 answer gave (relative to /api, like "/ciphers/…/attachment/…").
     * Only direct uploads to the server are supported (Vaultwarden's kind; Bitwarden's cloud uses Azure instead).
     */
    fun uploadFile(token: String, answer: JSONObject, encryptedName: String, bytes: ByteArray, what: String) {
        if (answer.optInt("fileUploadType", 0) != 0) throw ApiException("$what: this server stores files somewhere Warden can't upload to")
        val url = answer.optString("url").ifEmpty { throw ApiException("$what: the server didn't say where to upload") }
        val path = if (url.startsWith("http")) url.removePrefix(base) else "/api" + (if (url.startsWith("/")) url else "/$url")
        val body = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("data", encryptedName, bytes.toRequestBody("application/octet-stream".toMediaType())).build()
        text(call(authed(path, token).post(body)), what)
    }

    fun deleteAttachment(token: String, cipherId: String, attachmentId: String) {
        text(call(authed("/api/ciphers/$cipherId/attachment/$attachmentId", token).delete()), "Couldn't delete the attachment")
    }

    fun getCipher(token: String, id: String): String = text(call(authed("/api/ciphers/$id", token).get()), "Couldn't load the item")

    /** The attachment file, still encrypted. */
    fun download(url: String, token: String): ByteArray {
        val full = if (url.startsWith("http")) url else base + (if (url.startsWith("/")) url else "/$url")
        val b = Request.Builder().url(full)
        if (full.startsWith(base)) b.header("Authorization", "Bearer $token")
        val res = try { http.newCall(b.build()).execute() } catch (e: IOException) { throw ApiException(networkMessage(e)) }
        res.use {
            if (!it.isSuccessful) throw ApiException("Couldn't download the attachment (${it.code})", it.code)
            return it.body?.bytes() ?: ByteArray(0)
        }
    }

    private fun text(res: Response, what: String): String = res.use {
        val t = it.body?.string().orEmpty()
        if (!it.isSuccessful && ClientCerts.looksRequired(t)) throw ApiException(CERT_NEEDED, it.code)
        if (!it.isSuccessful) throw ApiException(errorMessage(t)?.let { m -> "$what: $m" } ?: "$what (the server answered ${it.code})", it.code)
        t
    }

    private fun call(builder: Request.Builder): Response {
        val req = builder
            .header("Accept", "application/json")
            .header("Device-Type", DEVICE_TYPE)
            .header("Bitwarden-Client-Name", "mobile")
            .header("Bitwarden-Client-Version", CLIENT_VERSION)
            .header("User-Agent", "Warden/$appVersion (Android)")
            .build()
        return try { http.newCall(req).execute() } catch (e: IOException) { throw ApiException(networkMessage(e)) }
    }

    private fun tokenResult(res: Response): TokenResult {
        val text = res.body?.string().orEmpty()
        val j = runCatching { VaultReader.parse(text) }.getOrNull()
        if (res.isSuccessful && j != null && j.str("access_token") != null) {
            val kdf = runCatching {
                if (j.has("kdf")) WardenCrypto.KdfParams(j.optInt("kdf"), j.optInt("kdfIterations"),
                    if (j.isNull("kdfMemory")) null else j.optInt("kdfMemory"), if (j.isNull("kdfParallelism")) null else j.optInt("kdfParallelism")) else null
            }.getOrNull()
            return TokenResult.Success(j.str("access_token")!!, j.str("refresh_token"), j.optLong("expires_in", 3600),
                j.str("key"), kdf, j.str("twoFactorToken"))
        }
        if (j != null && j.has("twoFactorProviders")) {
            val raw = j.optJSONArray("twoFactorProviders")
            val providers = buildList { if (raw != null) for (i in 0 until raw.length()) raw.optString(i).toIntOrNull()?.let(::add) }
            val p2 = j.optJSONObject("twoFactorProviders2")
            val emailHint = p2?.optJSONObject("1")?.let { it.str("email") ?: it.str("Email") }
            return TokenResult.TwoFactor(providers, emailHint)
        }
        return TokenResult.Failure(errorMessage(text) ?: "Sign-in failed (${res.code})", res.code)
    }

    companion object {
        /** Android, in the Bitwarden server's device type list. */
        const val DEVICE_TYPE = "0"
        /** The Bitwarden client version Warden's features line up with; Vaultwarden uses it to pick what it sends. */
        const val CLIENT_VERSION = "2025.12.0"
        private val JSON = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = ClientCerts.apply(OkHttpClient.Builder())
            .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false)
            .dns(TailscaleDns)
            .build()

        const val CERT_NEEDED = "The server asked for a client certificate. Add one under Client certificate."


        /** "vault.example.com/" -> "https://vault.example.com". Plain http isn't allowed (Android blocks it too). */
        fun normaliseServer(input: String): String {
            var s = input.trim()
            require(s.isNotEmpty()) { "Enter your server's address" }
            s = s.substringBefore('#').substringBefore('?')
            if (!s.contains("://")) s = "https://$s"
            require(s.startsWith("https://", ignoreCase = true)) { "The server address must start with https://" }
            s = s.trimEnd('/')
            // People often paste the web vault's address; the API lives at the server's root.
            for (suffix in listOf("/#", "/login", "/vault")) if (s.endsWith(suffix)) s = s.removeSuffix(suffix).trimEnd('/')
            val host = runCatching { java.net.URI(s).host }.getOrNull()
            require(!host.isNullOrBlank()) { "That doesn't look like a server address" }
            return s
        }

        fun errorMessage(body: String): String? {
            val j = runCatching { VaultReader.parse(body) }.getOrNull() ?: return null
            j.optJSONObject("errorModel")?.str("message")?.let { return it }
            j.str("message")?.let { return it }
            return when (j.str("error_description")) {
                "invalid_username_or_password" -> "Email or master password is incorrect"
                null -> j.str("error")
                else -> j.str("error_description")
            }
        }

        fun networkMessage(e: IOException): String = when (e) {
            is java.net.UnknownHostException -> e.message?.takeIf { it.length > 40 } ?: "Couldn't find that server. Check the address."
            is javax.net.ssl.SSLException -> if (ClientCerts.looksRequired(e.message) || ClientCerts.looksRequired(e.cause?.message)) CERT_NEEDED
                else "The server's HTTPS certificate wasn't trusted."
            is java.net.SocketTimeoutException -> "The server took too long to answer."
            is java.net.ConnectException -> "Couldn't connect to the server."
            else -> e.message ?: "Network error"
        }
    }
}
