/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.autofill.AutofillManager
import android.widget.Toast
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.williamsfyi.warden.Biometric
import com.williamsfyi.warden.Warden

object BiometricPrompts {
    /** Turns biometric unlock on: one fingerprint or face check, then the open account key is wrapped. */
    fun enable(activity: FragmentActivity, warden: Warden, done: (Boolean) -> Unit) {
        val cipher = runCatching { Biometric.cipherToEnable() }.getOrElse {
            Toast.makeText(activity, "Biometrics aren't set up on this phone", Toast.LENGTH_LONG).show(); done(false); return
        }
        prompt(activity, "Turn on biometric unlock", "Confirm it's you", BiometricPrompt.CryptoObject(cipher),
            onOk = { r -> done(r.cryptoObject?.cipher?.let(warden::enableBiometric) == true) }, onFail = { done(false) })
    }

    /** Unlocks with a fingerprint or face. False when there's nothing to unlock with (set up again with the password). */
    fun unlock(activity: FragmentActivity, warden: Warden, onOk: () -> Unit = {}, onFail: () -> Unit = {}): Boolean {
        val cipher = Biometric.cipherToUnlock(activity) ?: return false
        prompt(activity, "Unlock Warden", null, BiometricPrompt.CryptoObject(cipher),
            onOk = { r -> r.cryptoObject?.cipher?.let { warden.unlockWithBiometric(it); onOk() } ?: onFail() }, onFail = onFail)
        return true
    }

    /** "Is it you?" before using a passkey: a fingerprint, face, or the phone's PIN, pattern or password. */
    fun verify(activity: FragmentActivity, title: String, onOk: () -> Unit, onFail: () -> Unit) {
        val info = BiometricPrompt.PromptInfo.Builder().setTitle(title)
            .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL).build()
        BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onOk()
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onFail()
        }).authenticate(info)
    }

    private fun prompt(activity: FragmentActivity, title: String, subtitle: String?, crypto: BiometricPrompt.CryptoObject,
                       onOk: (BiometricPrompt.AuthenticationResult) -> Unit, onFail: () -> Unit) {
        val info = BiometricPrompt.PromptInfo.Builder().setTitle(title).apply { subtitle?.let(::setSubtitle) }
            .setNegativeButtonText("Use master password").setAllowedAuthenticators(BIOMETRIC_STRONG)
            // Face unlock signs straight in once it sees you, without a Confirm button to press.
            .setConfirmationRequired(false).build()
        BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onOk(result)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onFail()
        }).authenticate(info, crypto)
    }
}

/** The system settings Warden plugs into. */
object Integrations {
    fun autofillEnabled(context: Context): Boolean =
        runCatching { context.getSystemService(AutofillManager::class.java)?.hasEnabledAutofillServices() == true }.getOrDefault(false)

    fun openAutofillSettings(context: Context) {
        val i = Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:${context.packageName}"))
        runCatching { context.startActivity(i) }.onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
    }

    fun openCredentialSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= 34) {
            val i = Intent(Settings.ACTION_CREDENTIAL_PROVIDER, Uri.parse("package:${context.packageName}"))
            if (runCatching { context.startActivity(i) }.isSuccess) return
        }
        openAutofillSettings(context)
    }
}
