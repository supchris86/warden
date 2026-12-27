/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden

import com.williamsfyi.warden.crypto.WardenCrypto
import com.williamsfyi.warden.store.SecureStore
import org.json.JSONObject
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * PIN unlock. The account key is wrapped with a key made from the PIN by Argon2id (64 MiB, so guessing is slow), and
 * that file is sealed again by the Android Keystore. Five wrong PINs in a row remove it, and the master password is
 * needed again.
 */
class PinUnlock(private val store: SecureStore) {
    private companion object { const val FILE = "pin"; const val MAX_TRIES = 5 }

    val isEnabled: Boolean get() = store.read(FILE) != null

    private fun derive(pin: String, salt: ByteArray): ByteArray = WardenCrypto.argon2id(pin.toByteArray(), salt, 3, 65536, 1, 32)

    fun enable(pin: String, userKey: ByteArray) {
        val salt = WardenCrypto.randomBytes(16)
        val k = derive(pin, salt)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(k, "AES")) }
        val ct = c.doFinal(userKey); k.fill(0)
        store.write(FILE, JSONObject().put("salt", WardenCrypto.b64(salt)).put("iv", WardenCrypto.b64(c.iv)).put("ct", WardenCrypto.b64(ct))
            .put("tries", 0).toString().toByteArray())
    }

    fun disable() = store.delete(FILE)

    /** The account key, or null for a wrong PIN; the second value is how many tries are left (0 = PIN removed). */
    fun open(pin: String): Pair<ByteArray?, Int> {
        val j = store.read(FILE)?.let { JSONObject(String(it)) } ?: return null to 0
        val k = derive(pin, WardenCrypto.unb64(j.getString("salt")))
        val key = runCatching {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, WardenCrypto.unb64(j.getString("iv"))))
            }.doFinal(WardenCrypto.unb64(j.getString("ct")))
        }.getOrNull()
        k.fill(0)
        if (key != null) { store.write(FILE, j.put("tries", 0).toString().toByteArray()); return key to MAX_TRIES }
        val tries = j.optInt("tries") + 1
        if (tries >= MAX_TRIES) { disable(); return null to 0 }
        store.write(FILE, j.put("tries", tries).toString().toByteArray())
        return null to (MAX_TRIES - tries)
    }
}
