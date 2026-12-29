/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.crypto

import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.crypto.params.KeyParameter
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/**
 * The Bitwarden encryption protocol, as Vaultwarden speaks it, written on standard primitives:
 *
 *  - master key: PBKDF2-SHA256(password, lowercased email, iterations) or Argon2id(password, SHA-256(email), ...)
 *  - master password hash sent to the server: PBKDF2-SHA256(masterKey, password, 1 iteration), base64
 *  - stretched master key: HKDF-Expand(masterKey, "enc") and HKDF-Expand(masterKey, "mac"), 32 bytes each
 *  - EncString type 2: "2.<iv>|<ciphertext>|<mac>", AES-256-CBC with PKCS#7, HMAC-SHA256 over iv || ciphertext
 *  - EncString types 3, 4 and 6: RSA-2048-OAEP (SHA-256 for 3, SHA-1 for 4 and 6), for organization keys
 *
 * Nothing here talks to the network or stores anything; the callers decide what to keep and for how long.
 */
object WardenCrypto {
    private val random = SecureRandom()

    const val KDF_PBKDF2 = 0
    const val KDF_ARGON2ID = 1

    data class KdfParams(val type: Int, val iterations: Int, val memoryMiB: Int? = null, val parallelism: Int? = null) {
        init {
            require(type == KDF_PBKDF2 || type == KDF_ARGON2ID) { "Unknown key derivation type $type" }
            if (type == KDF_PBKDF2) require(iterations >= 5000) { "Too few PBKDF2 iterations ($iterations)" }
            else {
                require(iterations >= 1) { "Too few Argon2 iterations" }
                require((memoryMiB ?: 0) in 15..1024) { "Argon2 memory out of range" }
                require((parallelism ?: 0) in 1..16) { "Argon2 parallelism out of range" }
            }
        }
    }

    /** A symmetric key: 32 bytes for AES-256 and, for type 2, 32 bytes for HMAC-SHA256. */
    class SymmetricKey(val enc: ByteArray, val mac: ByteArray?) {
        init {
            require(enc.size == 32) { "Encryption key must be 32 bytes" }
            require(mac == null || mac.size == 32) { "MAC key must be 32 bytes" }
        }
        fun wipe() { enc.fill(0); mac?.fill(0) }
        fun toBytes(): ByteArray = if (mac == null) enc.copyOf() else enc + mac

        companion object {
            /** 64 bytes = encryption key || MAC key; 32 bytes = an old key with no MAC. */
            fun of(bytes: ByteArray): SymmetricKey = when (bytes.size) {
                64 -> SymmetricKey(bytes.copyOfRange(0, 32), bytes.copyOfRange(32, 64))
                32 -> SymmetricKey(bytes.copyOf(), null)
                else -> throw CryptoException("A key must be 32 or 64 bytes, not ${bytes.size}")
            }
            fun random(): SymmetricKey = of(randomBytes(64))
        }
    }

    class CryptoException(message: String) : Exception(message)

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }

    // ----- key derivation -----

    fun masterKey(password: String, email: String, kdf: KdfParams): ByteArray {
        val pw = password.toByteArray(Charsets.UTF_8)
        val salt = email.trim().lowercase().toByteArray(Charsets.UTF_8)
        return try {
            when (kdf.type) {
                KDF_PBKDF2 -> pbkdf2(pw, salt, kdf.iterations, 32)
                else -> argon2id(pw, sha256(salt), kdf.iterations, kdf.memoryMiB!! * 1024, kdf.parallelism!!, 32)
            }
        } finally { pw.fill(0) }
    }

    fun masterPasswordHash(masterKey: ByteArray, password: String): String {
        val pw = password.toByteArray(Charsets.UTF_8)
        return try { b64(pbkdf2(masterKey, pw, 1, 32)) } finally { pw.fill(0) }
    }

    fun stretch(masterKey: ByteArray): SymmetricKey =
        SymmetricKey(hkdfExpand(masterKey, "enc".toByteArray(), 32), hkdfExpand(masterKey, "mac".toByteArray(), 32))

    fun pbkdf2(password: ByteArray, salt: ByteArray, iterations: Int, length: Int): ByteArray {
        val gen = PKCS5S2ParametersGenerator(SHA256Digest())
        gen.init(password, salt, iterations)
        return (gen.generateDerivedMacParameters(length * 8) as KeyParameter).key
    }

    fun argon2id(password: ByteArray, salt: ByteArray, iterations: Int, memoryKiB: Int, parallelism: Int, length: Int): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withIterations(iterations).withMemoryAsKB(memoryKiB).withParallelism(parallelism)
            .withSalt(salt).build()
        val gen = Argon2BytesGenerator()
        gen.init(params)
        val out = ByteArray(length)
        gen.generateBytes(password, out)
        return out
    }

    /** HKDF-Expand (RFC 5869) with HMAC-SHA256, using the input key directly as the pseudorandom key. */
    /** Full HKDF-SHA256 (extract, then expand); Sends derive their key this way. */
    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray = hkdfExpand(hmac(salt, ikm), info, length)

    /** A Send's encryption key from its 16 random bytes. */
    fun sendKey(material: ByteArray): SymmetricKey = SymmetricKey.of(hkdf(material, "bitwarden-send".toByteArray(), "send".toByteArray(), 64))

    fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(prk, "HmacSHA256")) }
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var done = 0
        var counter = 1
        while (done < length) {
            mac.update(previous); mac.update(info); mac.update(counter.toByte())
            previous = mac.doFinal()
            val n = minOf(previous.size, length - done)
            System.arraycopy(previous, 0, out, done, n)
            done += n; counter++
        }
        return out
    }

    fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        parts.forEach { mac.update(it) }
        return mac.doFinal()
    }

    // ----- EncStrings -----

    /** A parsed EncString. [type] 0 and 2 are symmetric; 3, 4 and 6 are RSA. */
    class EncString(val type: Int, val iv: ByteArray?, val data: ByteArray, val mac: ByteArray?) {
        override fun toString(): String = when (type) {
            0 -> "0.${b64(iv!!)}|${b64(data)}"
            2 -> "2.${b64(iv!!)}|${b64(data)}|${b64(mac!!)}"
            6 -> "6.${b64(data)}|${b64(mac!!)}"
            else -> "$type.${b64(data)}"
        }

        companion object {
            fun parse(s: String): EncString {
                val dot = s.indexOf('.')
                val (type, rest) = if (dot > 0 && dot <= 2) s.substring(0, dot).toIntOrNull()?.let { it to s.substring(dot + 1) }
                    ?: throw CryptoException("Bad encrypted value") else {
                    // An EncString with no type is the oldest form: type 0 if it has 2 parts, type 2 if it has 3.
                    val parts = s.split('|')
                    (if (parts.size == 3) 2 else 0) to s
                }
                val p = rest.split('|')
                return try {
                    when (type) {
                        0 -> { check(p.size == 2); EncString(0, unb64(p[0]), unb64(p[1]), null) }
                        2 -> { check(p.size == 3); EncString(2, unb64(p[0]), unb64(p[1]), unb64(p[2])) }
                        3, 4 -> { check(p.size == 1); EncString(type, null, unb64(p[0]), null) }
                        6 -> { check(p.size == 2); EncString(6, null, unb64(p[0]), unb64(p[1])) }
                        else -> throw CryptoException("Unsupported encryption type $type")
                    }
                } catch (e: IllegalStateException) { throw CryptoException("Bad encrypted value (type $type)") }
                catch (e: IllegalArgumentException) { throw CryptoException("Bad base64 in encrypted value") }
            }
        }
    }

    fun decrypt(enc: EncString, key: SymmetricKey): ByteArray {
        when (enc.type) {
            2 -> {
                val macKey = key.mac ?: throw CryptoException("This key can't check a type 2 value")
                val expected = hmac(macKey, enc.iv!!, enc.data)
                if (!MessageDigest.isEqual(expected, enc.mac)) throw CryptoException("The encrypted value didn't pass its integrity check")
            }
            0 -> if (key.mac != null) throw CryptoException("Refusing an unauthenticated value with an authenticated key")
            else -> throw CryptoException("Type ${enc.type} needs an RSA key")
        }
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key.enc, "AES"), IvParameterSpec(enc.iv))
        return try { c.doFinal(enc.data) } catch (e: javax.crypto.BadPaddingException) { throw CryptoException("Couldn't decrypt (wrong key)") }
    }

    /** A file's bytes: one byte of type (2), the 16-byte IV, the 32-byte MAC, then the data (an "EncArrayBuffer"). */
    /** Encrypts a file the way Bitwarden stores attachments and file Sends: type byte 2, IV, MAC, then the data. */
    fun encryptFile(plain: ByteArray, key: SymmetricKey): ByteArray {
        val e = encrypt(plain, key)
        return byteArrayOf(2) + e.iv!! + e.mac!! + e.data
    }

    fun decryptFile(b: ByteArray, key: SymmetricKey): ByteArray {
        if (b.size < 49 || b[0].toInt() != 2) throw CryptoException("Unsupported file encryption")
        return decrypt(EncString(2, b.copyOfRange(1, 17), b.copyOfRange(49, b.size), b.copyOfRange(17, 49)), key)
    }

    fun decryptString(s: String, key: SymmetricKey): String = String(decrypt(EncString.parse(s), key), Charsets.UTF_8)

    fun encrypt(plain: ByteArray, key: SymmetricKey): EncString {
        val macKey = key.mac ?: throw CryptoException("Encrypting needs a key with a MAC key")
        val iv = randomBytes(16)
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.enc, "AES"), IvParameterSpec(iv))
        val data = c.doFinal(plain)
        return EncString(2, iv, data, hmac(macKey, iv, data))
    }

    fun encryptString(s: String, key: SymmetricKey): String = encrypt(s.toByteArray(Charsets.UTF_8), key).toString()

    /** Decrypts an RSA EncString (an organization's key) with the account's private key (PKCS#8 DER). */
    fun decryptRsa(enc: EncString, privateKeyDer: ByteArray): ByteArray {
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(privateKeyDer))
        val c = Cipher.getInstance("RSA/ECB/OAEPPadding")
        val spec = when (enc.type) {
            3 -> OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)
            4, 6 -> OAEPParameterSpec("SHA-1", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)
            else -> throw CryptoException("Type ${enc.type} isn't an RSA value")
        }
        c.init(Cipher.DECRYPT_MODE, key, spec)
        return try { c.doFinal(enc.data) } catch (e: Exception) { throw CryptoException("Couldn't decrypt an organization key") }
    }

    /**
     * Encrypts for someone else's RSA public key (X.509 SubjectPublicKeyInfo DER): RSA-OAEP with SHA-1, as the
     * Bitwarden clients do for "Log in with device" (EncString type 4).
     */
    fun encryptRsa(plain: ByteArray, publicKeyDer: ByteArray): String {
        val key = KeyFactory.getInstance("RSA").generatePublic(java.security.spec.X509EncodedKeySpec(publicKeyDer))
        val c = Cipher.getInstance("RSA/ECB/OAEPPadding")
        c.init(Cipher.ENCRYPT_MODE, key, OAEPParameterSpec("SHA-1", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT))
        return "4." + b64(c.doFinal(plain))
    }

    fun b64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)
    fun unb64(s: String): ByteArray = Base64.getDecoder().decode(s.trim())
    fun b64url(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
}
