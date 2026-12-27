/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.passkey

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.GetCredentialResponse
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import androidx.credentials.exceptions.domerrors.InvalidStateError
import androidx.credentials.provider.PendingIntentHandler
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.williamsfyi.warden.Screen
import com.williamsfyi.warden.WardenApp
import com.williamsfyi.warden.ui.BiometricPrompts
import com.williamsfyi.warden.ui.WardenRoot
import com.williamsfyi.warden.ui.WardenTheme
import com.williamsfyi.warden.vault.ItemDraft
import com.williamsfyi.warden.vault.ItemType
import com.williamsfyi.warden.vault.VaultItem
import com.williamsfyi.warden.vault.VaultWriter
import com.williamsfyi.warden.vault.hostOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * The screens Credential Manager opens: unlock Warden, then make a passkey (choosing where to save it), use one,
 * or just unlock so the list of passkeys can be shown.
 */
@RequiresApi(34)
class PasskeyActivity : FragmentActivity() {
    private val warden get() = (application as WardenApp).warden
    private var working by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        val mode = intent.getStringExtra(EXTRA_MODE)
        setContent {
            WardenTheme {
                val screen by warden.screen.collectAsState()
                val s = screen
                if (s !is Screen.Unlocked) { WardenRoot(warden, s); return@WardenTheme }
                Surface(Modifier.fillMaxSize()) {
                    working?.let { Busy(it); return@Surface }
                    when (mode) {
                        MODE_CREATE -> CreateChooser(s.vault.items)
                        MODE_GET -> LaunchedEffect(Unit) { use() }
                        else -> LaunchedEffect(Unit) { unlocked() }
                    }
                }
            }
        }
    }

    // ----- unlock only: hand back the passkeys list -----

    private fun unlocked() {
        val req = PendingIntentHandler.retrieveBeginGetCredentialRequest(intent) ?: return fail()
        val result = Intent()
        PendingIntentHandler.setBeginGetCredentialResponse(result, WardenCredentialService.response(this, warden, req))
        setResult(Activity.RESULT_OK, result); finish()
    }

    // ----- use a passkey -----

    private fun use() {
        val req = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent) ?: return fail()
        val option = req.credentialOptions.filterIsInstance<GetPublicKeyCredentialOption>().firstOrNull() ?: return fail()
        val itemId = intent.getStringExtra(EXTRA_ITEM) ?: return fail()
        val credId = intent.getStringExtra(EXTRA_CRED) ?: return fail()
        verifyThen("Sign in with your passkey", onCancel = {
            val r = Intent(); PendingIntentHandler.setGetCredentialException(r, GetCredentialCancellationException("Cancelled"))
            setResult(Activity.RESULT_OK, r); finish()
        }) {
            working = "Signing in…"
            lifecycleScope.launch {
                val r = Intent()
                try {
                    val rpId = WebAuthn.rpId(option.requestJson, null) ?: throw IllegalArgumentException("No relying party")
                    val caller = withContext(Dispatchers.IO) { Origins.resolve(this@PasskeyActivity, req.callingAppInfo, rpId) }
                    val match = WardenCredentialService.find(warden, rpId).firstOrNull { it.itemId == itemId && WebAuthn.idToString(it.passkey.credentialId) == credId }
                        ?: throw IllegalStateException("That passkey isn't in Warden any more")
                    val json = WebAuthn.assert(option.requestJson, match.passkey, caller.origin, option.clientDataHash)
                    PendingIntentHandler.setGetCredentialResponse(r, GetCredentialResponse(PublicKeyCredential(json)))
                } catch (e: Exception) {
                    PendingIntentHandler.setGetCredentialException(r, GetCredentialUnknownException(e.message ?: "Couldn't use the passkey"))
                }
                setResult(Activity.RESULT_OK, r); finish()
            }
        }
    }

    // ----- make a passkey -----

    @Composable
    private fun CreateChooser(items: List<VaultItem>) {
        val req = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent)
        val call = req?.callingRequest as? CreatePublicKeyCredentialRequest
        if (req == null || call == null) { LaunchedEffect(Unit) { fail() }; return }
        val json = JSONObject(call.requestJson)
        val rpId = json.optJSONObject("rp")?.optString("id").orEmpty()
        val rpName = json.optJSONObject("rp")?.optString("name").orEmpty().ifEmpty { rpId }
        val userName = json.optJSONObject("user")?.optString("name").orEmpty()
        // Logins for this site that don't have a passkey yet can take it.
        val candidates = items.filter { it.type == ItemType.LOGIN && !it.deleted && it.canEdit && it.passkeys.isEmpty() &&
            it.login?.uris.orEmpty().any { u -> hostOf(u.uri)?.let { h -> h == rpId || rpId.endsWith(".$h") || h.endsWith(".$rpId") } == true } }
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Text("Save a passkey for $rpName", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp, 16.dp, 16.dp, 4.dp))
            if (userName.isNotEmpty()) Text(userName, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
            LazyColumn(Modifier.padding(top = 12.dp)) {
                item {
                    ListItem(headlineContent = { Text("New login") }, supportingContent = { Text("$rpName · $userName") },
                        leadingContent = { Icon(Icons.Rounded.Add, null) },
                        modifier = Modifier.clickable { create(call, req.callingAppInfo, rpId, null) })
                    HorizontalDivider()
                }
                items(candidates, key = { it.id }) { item ->
                    ListItem(headlineContent = { Text(item.name) }, supportingContent = { Text("Add to this login · ${item.login?.username.orEmpty()}") },
                        leadingContent = { Icon(Icons.Rounded.Key, null) },
                        modifier = Modifier.clickable { create(call, req.callingAppInfo, rpId, item) })
                    HorizontalDivider()
                }
            }
            TextButton(onClick = { cancelCreate() }, modifier = Modifier.align(Alignment.End).padding(16.dp)) { Text("Cancel") }
        }
    }

    private fun cancelCreate() {
        val r = Intent(); PendingIntentHandler.setCreateCredentialException(r, CreateCredentialCancellationException("Cancelled"))
        setResult(Activity.RESULT_OK, r); finish()
    }

    private fun create(call: CreatePublicKeyCredentialRequest, app: androidx.credentials.provider.CallingAppInfo, rpId: String, into: VaultItem?) {
        verifyThen("Save your passkey", onCancel = ::cancelCreate) {
            working = "Saving the passkey…"
            lifecycleScope.launch {
                val r = Intent()
                try {
                    val caller = withContext(Dispatchers.IO) { Origins.resolve(this@PasskeyActivity, app, rpId) }
                    val excluded = WebAuthn.excluded(call.requestJson)
                    if (excluded.isNotEmpty() && WardenCredentialService.find(warden, rpId).any { m -> excluded.any { it.contentEquals(m.passkey.credentialId) } }) {
                        PendingIntentHandler.setCreateCredentialException(r, CreatePublicKeyCredentialDomException(InvalidStateError(), "You already have a passkey for this account in Warden"))
                        setResult(Activity.RESULT_OK, r); finish(); return@launch
                    }
                    val json = JSONObject(call.requestJson)
                    val user = json.optJSONObject("user")
                    var response: String? = null
                    val draft = into?.let { ItemDraft.of(it) } ?: ItemDraft(type = ItemType.LOGIN,
                        name = json.optJSONObject("rp")?.optString("name").orEmpty().ifEmpty { rpId },
                        username = user?.optString("name").orEmpty(), uris = listOf("https://$rpId"))
                    warden.saveRequest(into?.id) { raw, key, previous ->
                        val created = WebAuthn.create(call.requestJson, caller.origin, call.clientDataHash, key)
                        response = created.responseJson
                        VaultWriter.request(draft, raw, key, previous).also { req ->
                            // One passkey per login, as in Bitwarden's apps.
                            req.getJSONObject("login").put("fido2Credentials", JSONArray().put(created.stored))
                        }
                    }
                    PendingIntentHandler.setCreateCredentialResponse(r, CreatePublicKeyCredentialResponse(response!!))
                } catch (e: Exception) {
                    PendingIntentHandler.setCreateCredentialException(r, CreateCredentialUnknownException(e.message ?: "Couldn't save the passkey"))
                }
                setResult(Activity.RESULT_OK, r); finish()
            }
        }
    }

    /** User verification: the phone's fingerprint, face or screen lock. Phones with no screen lock skip it. */
    private fun verifyThen(title: String, onCancel: () -> Unit, then: () -> Unit) {
        val secure = getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
        if (!secure) { then(); return }
        BiometricPrompts.verify(this, title, onOk = then, onFail = onCancel)
    }

    private fun fail() { setResult(Activity.RESULT_CANCELED); finish() }

    companion object {
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_ITEM = "item"
        private const val EXTRA_CRED = "cred"
        private const val MODE_CREATE = "create"
        private const val MODE_GET = "get"
        private const val MODE_UNLOCK = "unlock"

        fun createIntent(c: Context) = Intent(c, PasskeyActivity::class.java).putExtra(EXTRA_MODE, MODE_CREATE)
        fun unlockIntent(c: Context) = Intent(c, PasskeyActivity::class.java).putExtra(EXTRA_MODE, MODE_UNLOCK)
        fun getIntent(c: Context, itemId: String, credId: String) =
            Intent(c, PasskeyActivity::class.java).putExtra(EXTRA_MODE, MODE_GET).putExtra(EXTRA_ITEM, itemId).putExtra(EXTRA_CRED, credId)
    }
}

@Composable
private fun Busy(text: String) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
        CircularProgressIndicator()
        Text(text, modifier = Modifier.padding(16.dp))
    }
}
