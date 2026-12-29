/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.passkey

import com.williamsfyi.warden.crypto.WardenCrypto
import com.williamsfyi.warden.crypto.WardenCrypto.SymmetricKey
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Instant
import java.util.Base64
import java.util.UUID

/**
 * The WebAuthn authenticator side of passkeys (ES256 on P-256, "none" attestation), storing each passkey in the
 * login's fido2Credentials list the way Bitwarden's apps do, so the same passkeys work in the Bitwarden apps and
 * extensions too.
 */
object WebAuthn {
    /** A passkey from a login, decrypted. */
    data class Passkey(
        val credentialId: ByteArray, val rpId: String, val rpName: String?, val userHandle: ByteArray?,
        val userName: String?, val userDisplayName: String?, val keyValue: String, val counter: Long,
    )

    fun b64u(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    fun unb64u(s: String): ByteArray = Base64.getUrlDecoder().decode(s.trim().replace('+', '-').replace('/', '_').trimEnd('='))

    /** Bitwarden keeps a credential id as a GUID string when it is 16 bytes, or as "b64.<base64url>". */
    fun idToBytes(s: String): ByteArray = if (s.startsWith("b64.")) unb64u(s.removePrefix("b64.")) else {
        val u = UUID.fromString(s)
        ByteBuffer.allocate(16).putLong(u.mostSignificantBits).putLong(u.leastSignificantBits).array()
    }

    fun idToString(b: ByteArray): String = if (b.size == 16) {
        val bb = ByteBuffer.wrap(b); UUID(bb.long, bb.long).toString()
    } else "b64." + b64u(b)

    fun decrypt(raw: JSONObject, key: SymmetricKey): Passkey? = runCatching {
        fun d(n: String): String? = if (raw.isNull(n) || !raw.has(n)) null else WardenCrypto.decryptString(raw.getString(n), key)
        Passkey(
            credentialId = idToBytes(d("credentialId")!!), rpId = d("rpId")!!, rpName = d("rpName"),
            userHandle = d("userHandle")?.let(::unb64u), userName = d("userName"), userDisplayName = d("userDisplayName"),
            keyValue = d("keyValue")!!, counter = d("counter")?.toLongOrNull() ?: 0,
        )
    }.getOrNull()

    /** A passkey brought in from another app (Credential Exchange), encrypted the way [create] stores one. */
    fun stored(p: com.williamsfyi.warden.vault.Cxf.ImportedPasskey, key: SymmetricKey, now: String): JSONObject {
        fun e(s: String?): Any = s?.let { WardenCrypto.encryptString(it, key) } ?: JSONObject.NULL
        return JSONObject()
            .put("credentialId", e(idToString(p.credentialId))).put("keyType", e("public-key")).put("keyAlgorithm", e("ECDSA"))
            .put("keyCurve", e("P-256")).put("keyValue", e(p.key)).put("rpId", e(p.rpId)).put("rpName", e(p.rpId))
            .put("userHandle", e(p.userHandle?.let(::b64u))).put("userName", e(p.userName)).put("userDisplayName", e(p.userDisplayName))
            .put("counter", e("0")).put("discoverable", e("true")).put("creationDate", now)
    }

    // ----- registration -----

    class Created(val stored: JSONObject, val responseJson: String)

    /**
     * Makes a new passkey for [requestJson] (WebAuthn PublicKeyCredentialCreationOptions as JSON). [origin] is the
     * web origin or "android:apk-key-hash:..."; when [clientDataHash] is given (a browser), the browser's own client
     * data is used instead of Warden's.
     */
    fun create(requestJson: String, origin: String, clientDataHash: ByteArray?, key: SymmetricKey, now: Instant = Instant.now()): Created {
        val req = JSONObject(requestJson)
        val rp = req.getJSONObject("rp")
        val rpId = rp.optString("id").ifEmpty { originHost(origin) ?: throw IllegalArgumentException("No relying party") }
        val user = req.getJSONObject("user")
        val algs = req.optJSONArray("pubKeyCredParams")
        if (algs != null && (0 until algs.length()).none { algs.optJSONObject(it)?.optInt("alg") == -7 })
            throw IllegalArgumentException("This site doesn't accept the kind of passkey Warden makes (ES256)")

        val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val pub = kp.public as ECPublicKey
        val id = WardenCrypto.randomBytes(16)
        val cose = cbor(linkedMapOf<Any, Any>(1L to 2L, 3L to -7L, -1L to 1L, -2L to fixed32(pub.w.affineX), -3L to fixed32(pub.w.affineY)))
        val attested = ByteArray(16) /* AAGUID: none */ + byteArrayOf((id.size shr 8).toByte(), id.size.toByte()) + id + cose
        val authData = WardenCrypto.sha256(rpId.toByteArray()) + byteArrayOf((FLAG_UP or FLAG_UV or FLAG_BE or FLAG_BS or FLAG_AT).toByte()) +
            ByteArray(4) + attested
        val clientData = clientDataJson("webauthn.create", req.getString("challenge"), origin)
        val attestation = cbor(linkedMapOf<Any, Any>("fmt" to "none", "attStmt" to linkedMapOf<Any, Any>(), "authData" to authData))

        val response = JSONObject()
            .put("clientDataJSON", if (clientDataHash != null) b64u(ByteArray(0)) else b64u(clientData))
            .put("attestationObject", b64u(attestation))
            .put("authenticatorData", b64u(authData))
            .put("transports", JSONArray().put("internal").put("hybrid"))
            .put("publicKey", b64u(pub.encoded))
            .put("publicKeyAlgorithm", -7)
        val json = JSONObject().put("id", b64u(id)).put("rawId", b64u(id)).put("type", "public-key")
            .put("authenticatorAttachment", "platform").put("response", response)
            .put("clientExtensionResults", JSONObject().put("credProps", JSONObject().put("rk", true)))

        fun e(s: String?): Any = s?.let { WardenCrypto.encryptString(it, key) } ?: JSONObject.NULL
        val stored = JSONObject()
            .put("credentialId", e(idToString(id))).put("keyType", e("public-key")).put("keyAlgorithm", e("ECDSA"))
            .put("keyCurve", e("P-256")).put("keyValue", e(b64u(kp.private.encoded))).put("rpId", e(rpId))
            .put("rpName", e(rp.optString("name").ifEmpty { rpId }))
            .put("userHandle", e(user.optString("id").takeIf { it.isNotEmpty() }))
            .put("userName", e(user.optString("name").takeIf { it.isNotEmpty() }))
            .put("userDisplayName", e(user.optString("displayName").takeIf { it.isNotEmpty() }))
            .put("counter", e("0")).put("discoverable", e("true")).put("creationDate", now.toString())
        return Created(stored, json.toString())
    }

    /** Credential ids the site says it already has (a second passkey for the same account isn't made). */
    fun excluded(requestJson: String): List<ByteArray> {
        val a = JSONObject(requestJson).optJSONArray("excludeCredentials") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("id")?.takeIf { s -> s.isNotEmpty() }?.let(::unb64u) }
    }

    // ----- signing in -----

    fun rpId(requestJson: String, origin: String?): String? =
        JSONObject(requestJson).optString("rpId").ifEmpty { origin?.let(::originHost) ?: "" }.ifEmpty { null }

    fun allowed(requestJson: String): List<ByteArray> {
        val a = JSONObject(requestJson).optJSONArray("allowCredentials") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("id")?.takeIf { s -> s.isNotEmpty() }?.let(::unb64u) }
    }

    fun assert(requestJson: String, passkey: Passkey, origin: String, clientDataHash: ByteArray?): String {
        val req = JSONObject(requestJson)
        val authData = WardenCrypto.sha256(passkey.rpId.toByteArray()) + byteArrayOf((FLAG_UP or FLAG_UV or FLAG_BE or FLAG_BS).toByte()) + ByteArray(4)
        val clientData = clientDataJson("webauthn.get", req.getString("challenge"), origin)
        val hash = clientDataHash ?: WardenCrypto.sha256(clientData)
        val key: PrivateKey = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(unb64u(passkey.keyValue)))
        val sig = Signature.getInstance("SHA256withECDSA").apply { initSign(key); update(authData + hash) }.sign()
        val response = JSONObject()
            .put("clientDataJSON", if (clientDataHash != null) b64u(ByteArray(0)) else b64u(clientData))
            .put("authenticatorData", b64u(authData))
            .put("signature", b64u(sig))
            .put("userHandle", passkey.userHandle?.let(::b64u) ?: JSONObject.NULL)
        return JSONObject().put("id", b64u(passkey.credentialId)).put("rawId", b64u(passkey.credentialId)).put("type", "public-key")
            .put("authenticatorAttachment", "platform").put("response", response).put("clientExtensionResults", JSONObject()).toString()
    }

    // ----- helpers -----

    private const val FLAG_UP = 0x01
    private const val FLAG_UV = 0x04
    private const val FLAG_BE = 0x08
    private const val FLAG_BS = 0x10
    private const val FLAG_AT = 0x40

    fun clientDataJson(type: String, challenge: String, origin: String): ByteArray {
        // Written by hand so the key order is the one WebAuthn describes.
        val sb = StringBuilder("{\"type\":").append(JSONObject.quote(type))
            .append(",\"challenge\":").append(JSONObject.quote(challenge))
            .append(",\"origin\":").append(JSONObject.quote(origin))
            .append(",\"crossOrigin\":false}")
        return sb.toString().toByteArray()
    }

    fun originHost(origin: String): String? = runCatching { java.net.URI(origin).host }.getOrNull()

    private fun fixed32(v: BigInteger): ByteArray {
        val b = v.toByteArray()
        return when {
            b.size == 32 -> b
            b.size > 32 -> b.copyOfRange(b.size - 32, b.size)
            else -> ByteArray(32 - b.size) + b
        }
    }

    /** A small CBOR encoder: maps, byte strings, text, integers (all WebAuthn needs here). */
    fun cbor(v: Any): ByteArray = ByteArrayOutputStream().also { enc(it, v) }.toByteArray()

    private fun head(out: ByteArrayOutputStream, major: Int, n: Long) {
        val m = major shl 5
        when {
            n < 24 -> out.write(m or n.toInt())
            n < 0x100 -> { out.write(m or 24); out.write(n.toInt()) }
            n < 0x10000 -> { out.write(m or 25); out.write((n shr 8).toInt()); out.write(n.toInt() and 0xff) }
            else -> { out.write(m or 26); for (s in 24 downTo 0 step 8) out.write(((n shr s) and 0xff).toInt()) }
        }
    }

    private fun enc(out: ByteArrayOutputStream, v: Any) {
        when (v) {
            is Int -> enc(out, v.toLong())
            is Long -> if (v >= 0) head(out, 0, v) else head(out, 1, -1 - v)
            is ByteArray -> { head(out, 2, v.size.toLong()); out.write(v) }
            is String -> { val b = v.toByteArray(); head(out, 3, b.size.toLong()); out.write(b) }
            is Map<*, *> -> { head(out, 5, v.size.toLong()); v.forEach { (k, x) -> enc(out, k!!); enc(out, x!!) } }
            else -> throw IllegalArgumentException("Can't encode ${v.javaClass}")
        }
    }
}
