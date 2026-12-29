/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.store

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.williamsfyi.warden.crypto.WardenCrypto
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Files only this app can read, each sealed with AES-256-GCM under a key that never leaves the Android Keystore
 * (hardware-backed where the phone has it). Holds the session (server, tokens, the protected user key) and the
 * encrypted copy of the vault. The vault copy stays encrypted with the account's keys as well; sealing it again
 * here hides even its shape (names of folders, how many items) from anything else on the phone.
 */
class SecureStore(context: Context, private val prefix: String = "") {
    private val dir = File(context.noBackupFilesDir, "warden").apply { mkdirs() }

    /** Another account's files on this phone (see [ACCOUNT_PREFIX]). */
    fun forAccount(prefix: String) = SecureStore(dirContext, prefix)
    private val dirContext = context

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return gen.generateKey()
    }

    fun write(name: String, data: ByteArray) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = c.iv + c.doFinal(data)
        val file = prefix + name
        val tmp = File(dir, "$file.tmp")
        tmp.writeBytes(sealed)
        if (!tmp.renameTo(File(dir, file))) { File(dir, file).delete(); tmp.renameTo(File(dir, file)) }
    }

    fun read(name: String): ByteArray? {
        val f = File(dir, prefix + name)
        if (!f.exists()) return null
        return try {
            val b = f.readBytes()
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }
            c.doFinal(b, 12, b.size - 12)
        } catch (e: Exception) { null }
    }

    fun delete(name: String) { File(dir, prefix + name).delete() }

    /** Removes this account's files (the first account's are the ones without an account prefix). */
    fun clear() {
        dir.listFiles()?.forEach { f ->
            val mine = if (prefix.isEmpty()) !f.name.startsWith(ACCOUNT_PREFIX) && !f.name.startsWith(SHARED_PREFIX) else f.name.startsWith(prefix)
            if (mine) f.delete()
        }
    }

    companion object {
        private const val ALIAS = "warden-store"
        /** Files of accounts added after the first start with this, then the account's id: "acct-1a2b3c4d-session". */
        const val ACCOUNT_PREFIX = "acct-"
        /** Files that belong to the phone, not an account (client certificates); signing out leaves them. */
        const val SHARED_PREFIX = "shared-"
    }
}

/** The signed-in account, kept between launches (never the master password or the decrypted keys). */
data class Session(
    val serverUrl: String,
    val email: String,
    val deviceId: String,
    val accessToken: String?,
    val refreshToken: String?,
    val accessExpiresAt: Long,
    val kdf: WardenCrypto.KdfParams,
    val protectedUserKey: String?,
    val rememberToken: String?,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("serverUrl", serverUrl).put("email", email).put("deviceId", deviceId)
        .put("accessToken", accessToken ?: JSONObject.NULL).put("refreshToken", refreshToken ?: JSONObject.NULL)
        .put("accessExpiresAt", accessExpiresAt)
        .put("kdf", JSONObject().put("type", kdf.type).put("iterations", kdf.iterations)
            .put("memory", kdf.memoryMiB ?: JSONObject.NULL).put("parallelism", kdf.parallelism ?: JSONObject.NULL))
        .put("protectedUserKey", protectedUserKey ?: JSONObject.NULL)
        .put("rememberToken", rememberToken ?: JSONObject.NULL)

    companion object {
        fun fromJson(j: JSONObject): Session {
            val k = j.getJSONObject("kdf")
            fun s(o: JSONObject, n: String) = if (o.isNull(n)) null else o.optString(n)
            return Session(
                j.getString("serverUrl"), j.getString("email"), j.getString("deviceId"), s(j, "accessToken"), s(j, "refreshToken"),
                j.optLong("accessExpiresAt"),
                WardenCrypto.KdfParams(k.getInt("type"), k.getInt("iterations"), if (k.isNull("memory")) null else k.getInt("memory"),
                    if (k.isNull("parallelism")) null else k.getInt("parallelism")),
                s(j, "protectedUserKey"), s(j, "rememberToken"),
            )
        }
    }
}
