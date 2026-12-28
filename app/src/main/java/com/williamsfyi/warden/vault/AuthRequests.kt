/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.vault

import com.williamsfyi.warden.crypto.WardenCrypto
import org.json.JSONObject
import java.time.Duration
import java.time.Instant

/**
 * A "Log in with device" request: another Bitwarden app (the web vault, a browser extension, the desktop app) wants
 * to sign in to this account without the master password, and asks an app that's already signed in to approve it.
 *
 * Approving sends the account's user key to the requesting app, encrypted with the one-time public key it made for
 * this request; the server never sees it. The fingerprint phrase is made from that public key and the account email,
 * and the requesting app shows the same five words, so you can check you're approving the sign-in in front of you.
 */
data class AuthRequest(
    val id: String,
    val publicKey: ByteArray,
    val deviceType: Int,
    val deviceIdentifier: String,
    val ip: String,
    val created: Instant,
    val approved: Boolean?,
    val origin: String,
    /** Some servers send the device type as a name ("Chrome") instead of a number. */
    val deviceTypeName: String? = null,
) {
    val device: String get() = DEVICE_TYPES[deviceType] ?: deviceTypeName?.let(::spaced) ?: "A Bitwarden app"
    /** Bitwarden's requests last 15 minutes. */
    val expired: Boolean get() = Instant.now().isAfter(created.plus(LIFETIME))
    val pending: Boolean get() = approved == null && !expired

    fun fingerprint(email: String, words: List<String>): String = Fingerprint.phrase(email.lowercase(), publicKey, words)

    override fun equals(other: Any?) = other is AuthRequest && other.id == id && other.approved == approved
    override fun hashCode() = id.hashCode()

    companion object {
        val LIFETIME: Duration = Duration.ofMinutes(15)

        /** Bitwarden's DeviceType list. */
        val DEVICE_TYPES = mapOf(
            0 to "Android", 1 to "iPhone or iPad", 2 to "Chrome extension", 3 to "Firefox extension", 4 to "Opera extension",
            5 to "Edge extension", 6 to "Windows desktop app", 7 to "Mac desktop app", 8 to "Linux desktop app", 9 to "Chrome",
            10 to "Firefox", 11 to "Opera", 12 to "Edge", 13 to "Internet Explorer", 14 to "A web browser", 15 to "Android (Amazon)",
            16 to "Windows app", 17 to "Safari", 18 to "Vivaldi", 19 to "Vivaldi extension", 20 to "Safari extension",
            21 to "SDK", 22 to "Server", 23 to "Windows command line", 24 to "Mac command line", 25 to "Linux command line",
        )

        fun fromJson(o: JSONObject): AuthRequest? {
            val id = o.str("id") ?: return null
            val pk = o.str("publicKey") ?: return null
            return AuthRequest(
                id = id,
                publicKey = runCatching { WardenCrypto.unb64(pk) }.getOrNull() ?: return null,
                deviceType = (o.opt("requestDeviceTypeValue") as? Number ?: o.opt("requestDeviceType") as? Number)?.toInt() ?: -1,
                deviceTypeName = (o.opt("requestDeviceType") as? String)?.takeIf { it.isNotBlank() },
                deviceIdentifier = o.str("requestDeviceIdentifier") ?: "",
                ip = o.str("requestIpAddress") ?: "",
                created = runCatching { Instant.parse(o.str("creationDate")) }.getOrElse { Instant.now() },
                approved = if (o.isNull("requestApproved") || !o.has("requestApproved")) null else o.optBoolean("requestApproved"),
                origin = o.str("origin") ?: "",
            )
        }

        /** "ChromeBrowser" → "Chrome browser". */
        private fun spaced(n: String) = n.replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase().replaceFirstChar { it.uppercase() }

        /** The list answer ({"data": [...]}, keys already camelCase). */
        fun listFromJson(o: JSONObject): List<AuthRequest> {
            val a = o.optJSONArray("data") ?: return emptyList()
            return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::fromJson) }
        }

        /** The answer to send: the user key wrapped for the request's public key, or a refusal. */
        fun response(request: AuthRequest, userKey: WardenCrypto.SymmetricKey?, deviceId: String, approve: Boolean): JSONObject {
            val o = JSONObject().put("deviceIdentifier", deviceId).put("requestApproved", approve).put("masterPasswordHash", JSONObject.NULL)
            if (approve) {
                val key = userKey ?: throw IllegalStateException("Unlock Warden to approve")
                val bytes = key.toBytes()
                try { o.put("key", WardenCrypto.encryptRsa(bytes, request.publicKey)) } finally { bytes.fill(0) }
            } else o.put("key", "")  // some Vaultwarden versions want a string here even for a refusal
            return o
        }
    }
}
