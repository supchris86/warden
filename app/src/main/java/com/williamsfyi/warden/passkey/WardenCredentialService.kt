/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.passkey

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import androidx.annotation.RequiresApi
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.provider.AuthenticationAction
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginCreatePublicKeyCredentialRequest
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPublicKeyCredentialOption
import androidx.credentials.provider.CreateEntry
import androidx.credentials.provider.CredentialEntry
import androidx.credentials.provider.CredentialProviderService
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import androidx.credentials.provider.PublicKeyCredentialEntry
import com.williamsfyi.warden.Warden
import com.williamsfyi.warden.WardenApp
import com.williamsfyi.warden.vault.VaultWriter
import java.util.concurrent.atomic.AtomicInteger

/** Warden as a passkey provider for Android's Credential Manager (Android 14 and later). */
@RequiresApi(34)
class WardenCredentialService : CredentialProviderService() {
    private val warden: Warden get() = (application as WardenApp).warden

    override fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest, cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>,
    ) {
        if (request !is BeginCreatePublicKeyCredentialRequest) {
            callback.onError(CreateCredentialUnknownException("Warden only saves passkeys here")); return
        }
        val account = warden.account?.first ?: "Warden"
        val pi = pending(this, PasskeyActivity.createIntent(this))
        callback.onResult(BeginCreateCredentialResponse.Builder().addCreateEntry(
            CreateEntry.Builder(account, pi).setDescription("Save the passkey in your Vaultwarden vault").build()).build())
    }

    override fun onBeginGetCredentialRequest(
        request: BeginGetCredentialRequest, cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>,
    ) {
        if (request.beginGetCredentialOptions.none { it is BeginGetPublicKeyCredentialOption }) {
            callback.onResult(BeginGetCredentialResponse()); return
        }
        if (!warden.isUnlocked) {
            val pi = pending(this, PasskeyActivity.unlockIntent(this))
            callback.onResult(BeginGetCredentialResponse.Builder()
                .addAuthenticationAction(AuthenticationAction("Unlock Warden", pi)).build())
            return
        }
        callback.onResult(response(this, warden, request))
    }

    override fun onClearCredentialStateRequest(
        request: ProviderClearCredentialStateRequest, cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialException>,
    ) = callback.onResult(null)

    companion object {
        private val codes = AtomicInteger(1000)

        fun pending(context: Context, intent: Intent): PendingIntent =
            PendingIntent.getActivity(context, codes.incrementAndGet(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)

        /** One entry per saved passkey for the site asking (its allowed credentials only, when it names them). */
        fun response(context: Context, warden: Warden, request: BeginGetCredentialRequest): BeginGetCredentialResponse {
            val entries = ArrayList<CredentialEntry>()
            for (option in request.beginGetCredentialOptions) {
                if (option !is BeginGetPublicKeyCredentialOption) continue
                val rpId = runCatching { WebAuthn.rpId(option.requestJson, null) }.getOrNull() ?: continue
                val allowed = runCatching { WebAuthn.allowed(option.requestJson) }.getOrDefault(emptyList())
                for (m in find(warden, rpId)) {
                    if (allowed.isNotEmpty() && allowed.none { it.contentEquals(m.passkey.credentialId) }) continue
                    val intent = PasskeyActivity.getIntent(context, m.itemId, WebAuthn.idToString(m.passkey.credentialId))
                    entries.add(PublicKeyCredentialEntry.Builder(context, m.passkey.userName ?: m.itemName, pending(context, intent), option)
                        .setDisplayName(m.passkey.userDisplayName ?: m.itemName).build())
                }
            }
            return BeginGetCredentialResponse.Builder().setCredentialEntries(entries).build()
        }

        class Match(val itemId: String, val itemName: String, val passkey: WebAuthn.Passkey)

        /** The vault's passkeys for [rpId], decrypted. */
        fun find(warden: Warden, rpId: String): List<Match> {
            val vault = warden.vault ?: return emptyList()
            return vault.items.filter { !it.deleted && it.passkeys.isNotEmpty() }.flatMap { item ->
                warden.withKeys { keys ->
                    val key = VaultWriter.keyFor(warden.rawItem(item.id), keys) ?: return@withKeys emptyList()
                    item.passkeys.mapNotNull { WebAuthn.decrypt(it, key) }.filter { it.rpId == rpId }.map { Match(item.id, item.name, it) }
                } ?: emptyList()
            }
        }

        fun supported() = Build.VERSION.SDK_INT >= 34
    }
}
