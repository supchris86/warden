/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.exchange

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.credentials.providerevents.IntentHandler
import androidx.credentials.providerevents.ProviderEventsManager
import androidx.credentials.providerevents.exception.ImportCredentialsNoExportOptionException
import androidx.credentials.providerevents.exception.ImportCredentialsSystemErrorException
import androidx.credentials.providerevents.transfer.ClearExportRequest
import androidx.credentials.providerevents.transfer.CredentialTypes
import androidx.credentials.providerevents.transfer.ExportEntry
import androidx.credentials.providerevents.transfer.ImportCredentialsRequest
import androidx.credentials.providerevents.transfer.ImportCredentialsResponse
import androidx.credentials.providerevents.transfer.KnownExtensions
import androidx.credentials.providerevents.transfer.ProviderImportCredentialsRequest
import androidx.credentials.providerevents.transfer.RegisterExportRequest
import androidx.fragment.app.FragmentActivity
import com.williamsfyi.warden.R
import com.williamsfyi.warden.Screen
import com.williamsfyi.warden.Warden
import com.williamsfyi.warden.WardenApp
import com.williamsfyi.warden.ui.WardenRoot
import com.williamsfyi.warden.ui.WardenTheme
import com.williamsfyi.warden.vault.Cxf
import com.williamsfyi.warden.vault.ImportPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Credential Exchange (FIDO CXP) through Android's Credential Manager: another password manager on the phone can
 * import from Warden (Warden lists each of its accounts as a source), and Warden can import from another one.
 */
object Exchange {
    /** What Warden can hand over and take in. */
    val TYPES = setOf(
        CredentialTypes.CREDENTIAL_TYPE_BASIC_AUTH, CredentialTypes.CREDENTIAL_TYPE_PUBLIC_KEY, CredentialTypes.CREDENTIAL_TYPE_TOTP,
        CredentialTypes.CREDENTIAL_TYPE_CREDIT_CARD, CredentialTypes.CREDENTIAL_TYPE_ADDRESS, CredentialTypes.CREDENTIAL_TYPE_PERSON_NAME,
        CredentialTypes.CREDENTIAL_TYPE_NOTE, CredentialTypes.CREDENTIAL_TYPE_CUSTOM_FIELDS,
    )

    /** The callers allowed to ask Warden for an export: Android's credential selector. */
    private val SELECTORS = setOf("com.google.android.gms", "android", "com.android.credentialmanager", "com.google.android.credentialmanager")

    private fun prefs(c: Context) = c.getSharedPreferences("exchange", Context.MODE_PRIVATE)

    /** Each account's secret export id (the selector hands it back, so a request can be checked). */
    private fun ids(c: Context): JSONObject = runCatching { JSONObject(prefs(c).getString("ids", "{}")!!) }.getOrDefault(JSONObject())

    fun accountFor(c: Context, credId: String): String? {
        val m = ids(c)
        return m.keys().asSequence().firstOrNull { m.optString(it) == credId && credId.isNotEmpty() }
    }

    /** Tells Android which Warden accounts other apps can import from (or that there are none). */
    suspend fun register(context: Context, warden: Warden) {
        val manager = runCatching { ProviderEventsManager.create(context) }.getOrNull() ?: return
        val accounts = warden.accounts()
        runCatching {
            if (accounts.isEmpty()) { manager.clearExport(ClearExportRequest()); prefs(context).edit().remove("ids").apply(); return }
            val m = ids(context)
            val keep = JSONObject()
            val entries = accounts.map { a ->
                val id = m.optString(a.id).ifEmpty { java.util.UUID.randomUUID().toString() + java.util.UUID.randomUUID().toString() }
                keep.put(a.id, id)
                ExportEntry(id, "Warden", a.email, icon(context), TYPES)
            }
            prefs(context).edit().putString("ids", keep.toString()).apply()
            manager.registerExport(RegisterExportRequest.create(context, entries))
        }
    }

    private fun icon(context: Context): Bitmap {
        val d = context.getDrawable(R.mipmap.ic_launcher)!!
        return Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).also { b -> d.setBounds(0, 0, 64, 64); d.draw(Canvas(b)) }
    }

    /** Asks Android to let the person pick another password manager, and reads what it sends. */
    suspend fun importFromAnotherApp(activity: Activity): Pair<String, ImportPlan> {
        val manager = ProviderEventsManager.create(activity)
        val response = manager.importCredentials(activity, ImportCredentialsRequest(TYPES, setOf(KnownExtensions.KNOWN_EXTENSION_SHARED)))
        val from = runCatching {
            val pm = activity.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(response.callingAppInfo.packageName, 0)).toString()
        }.getOrDefault(response.callingAppInfo.packageName)
        val plan = withContext(Dispatchers.Default) { Cxf.read(response.response.responseJson) }
        return from to plan
    }
}

/**
 * Started by Android when another password manager imports from Warden. Checks the request is genuine (the secret
 * export id Warden registered, from Android's selector), unlocks Warden if needed, asks the person, then hands over
 * the account's items in the Credential Exchange Format.
 */
class CredentialExportActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        val request = runCatching { IntentHandler.retrieveProviderImportCredentialsRequest(intent) }.getOrNull()
        if (request == null) { setResult(Activity.RESULT_CANCELED); finish(); return }
        val warden = (application as WardenApp).warden
        val account = Exchange.accountFor(this, request.credId)
        val caller = callingPackage
        if (account == null || (caller != null && caller !in setOf("com.google.android.gms", "android", "com.android.credentialmanager", "com.google.android.credentialmanager"))) {
            fail(ImportCredentialsNoExportOptionException("Warden didn't recognise this request")); return
        }
        if (warden.accounts().none { it.id == account }) { fail(ImportCredentialsNoExportOptionException("That Warden account isn't on this phone any more")); return }
        warden.switchAccount(account)
        val to = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(request.callingAppInfo.packageName, 0)).toString() }
            .getOrDefault(request.callingAppInfo.packageName)
        setContent {
            WardenTheme {
                val screen by warden.screen.collectAsState()
                val s = screen
                if (s !is Screen.Unlocked) WardenRoot(warden, s)
                else Surface(Modifier.fillMaxSize()) { Confirm(warden, request, to, s.vault.items.count { !it.deleted && it.organizationId == null }) }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun Confirm(warden: Warden, request: ProviderImportCredentialsRequest, to: String, count: Int) {
        var busy by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Copy your vault to $to?", style = MaterialTheme.typography.headlineSmall)
            Text("$to will get $count items from ${warden.account?.first ?: "this account"}: logins (with their passkeys and 2-step keys), cards, identities and notes. " +
                "They stay in Warden too. Items in organizations aren't included.", style = MaterialTheme.typography.bodyLarge)
            if (busy) CircularProgressIndicator()
            else Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { fail(ImportCredentialsNoExportOptionException("Cancelled in Warden")) }, modifier = Modifier.weight(1f)) { Text("Cancel") }
                Button(onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val json = withContext(Dispatchers.Default) { warden.exportCxf(request.request.credentialTypes) }
                            withContext(Dispatchers.IO) { IntentHandler.setImportCredentialsResponse(this@CredentialExportActivity, request.uri, intent, ImportCredentialsResponse(json)) }
                            setResult(Activity.RESULT_OK, intent); finish()
                        } catch (e: Exception) { fail(ImportCredentialsSystemErrorException(e.message ?: "Warden couldn't prepare the export")) }
                    }
                }, modifier = Modifier.weight(1f)) { Text("Copy") }
            }
        }
    }

    private fun fail(e: androidx.credentials.providerevents.exception.ImportCredentialsException) {
        IntentHandler.setImportCredentialsException(intent, e)
        // Android passes the error on only with RESULT_OK.
        setResult(Activity.RESULT_OK, intent)
        finish()
    }
}
