/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Biometric unlock. The account key is wrapped with an AES key that lives in the Android Keystore and can be used
 * only right after a strong biometric check (a fingerprint or a secure face unlock). Adding a new fingerprint or
 * face invalidates that key, so Warden then asks for the master password again.
 */
object Biometric {
    /** Which account's key and file (each account on the phone has its own; "" is the first account). */
    @Volatile var slot: String = ""
    private val ALIAS get() = "warden-biometric$slot"
    private fun file(context: Context) = File(File(context.noBackupFilesDir, "warden").apply { mkdirs() }, "${slot}biometric")

    fun available(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    fun isEnabled(context: Context) = file(context).exists()

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun newKey(): SecretKey {
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (android.os.Build.VERSION.SDK_INT >= 30) spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        gen.init(spec.build())
        return gen.generateKey()
    }

    /** A cipher to unlock with after the biometric prompt confirms it; makes a fresh key. */
    fun cipherToEnable(): Cipher {
        runCatching { keyStore().deleteEntry(ALIAS) }
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, newKey()) }
    }

    /** A cipher to open the saved key with, or null when biometrics changed (or the key is gone). */
    fun cipherToUnlock(context: Context): Cipher? {
        val f = file(context)
        if (!f.exists()) return null
        return try {
            val key = keyStore().getKey(ALIAS, null) as? SecretKey ?: run { forget(context); return null }
            val iv = f.readBytes().copyOfRange(0, 12)
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv)) }
        } catch (e: KeyPermanentlyInvalidatedException) {
            forget(context); null
        } catch (e: Exception) { null }
    }

    fun save(context: Context, cipher: Cipher, secret: ByteArray) {
        val sealed = cipher.iv + cipher.doFinal(secret)
        file(context).writeBytes(sealed)
    }

    fun open(context: Context, cipher: Cipher): ByteArray {
        val b = file(context).readBytes()
        return cipher.doFinal(b, 12, b.size - 12)
    }

    fun forget(context: Context) {
        file(context).delete()
        runCatching { keyStore().deleteEntry(ALIAS) }
    }
}
