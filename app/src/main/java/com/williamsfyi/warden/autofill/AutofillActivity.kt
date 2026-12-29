/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.autofill

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.view.autofill.AutofillManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.williamsfyi.warden.Screen
import com.williamsfyi.warden.SecretClipboard
import com.williamsfyi.warden.WardenApp
import com.williamsfyi.warden.crypto.Totp
import com.williamsfyi.warden.ui.WardenRoot
import com.williamsfyi.warden.ui.WardenTheme
import com.williamsfyi.warden.vault.ItemType
import com.williamsfyi.warden.vault.VaultItem

/** Unlocks Warden for autofill, then lets the person pick a login (fill), or saves a typed sign-in (save). */
class AutofillActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        val warden = (application as WardenApp).warden
        val target = FillTarget(
            intent.getStringExtra(EXTRA_PACKAGE) ?: "", intent.getStringExtra(EXTRA_DOMAIN),
            intent.ids(EXTRA_USER_IDS), intent.ids(EXTRA_PASSWORD_IDS),
            intent.getStringExtra(EXTRA_USERNAME), intent.getStringExtra(EXTRA_PASSWORD),
            intent.ids(EXTRA_IDENTITY_IDS).zip(intent.getStringArrayListExtra(EXTRA_IDENTITY_KEYS).orEmpty()),
        )
        val saving = intent.getBooleanExtra(EXTRA_SAVE, false)
        setContent {
            WardenTheme {
                val screen by warden.screen.collectAsState()
                val s = screen
                if (s !is Screen.Unlocked) WardenRoot(warden, s)
                else if (saving) Saving(target)
                else Surface(Modifier.fillMaxSize()) { Picker(target, s.vault.items) { pick(it, target) } }
            }
        }
    }

    @Composable
    private fun Saving(target: FillTarget) {
        LaunchedEffect(Unit) {
            WardenAutofillService.saveLogin(this@AutofillActivity, target, target.usernameValue, target.passwordValue ?: "")
            finish()
        }
        Surface(Modifier.fillMaxSize()) { Column(horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator(Modifier.padding(64.dp)) } }
    }

    private fun pick(item: VaultItem, target: FillTarget) {
        if (target.isIdentity) {
            val ds = WardenAutofillService.identityDataset(target, item, WardenAutofillService.presentation(this, item.name, WardenAutofillService.identitySubtitle(item)))
            if (ds == null) { Toast.makeText(this, "That identity has nothing for these boxes", Toast.LENGTH_SHORT).show(); return }
            setResult(Activity.RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, ds)); finish(); return
        }
        val warden = (application as WardenApp).warden
        val view = WardenAutofillService.presentation(this, item.name, item.login?.username ?: "")
        val dataset = WardenAutofillService.dataset(this, target, item, view)
        if (dataset == null) { Toast.makeText(this, "That login has no username or password", Toast.LENGTH_SHORT).show(); return }
        // The 2-step code goes on the clipboard, ready for the next screen.
        item.login?.totp?.let { Totp.parse(it) }?.let { spec ->
            SecretClipboard.copy(this, "Verification code", Totp.code(spec, System.currentTimeMillis()).code, true, warden.clearClipboardSeconds)
            Toast.makeText(this, "Verification code copied", Toast.LENGTH_SHORT).show()
        }
        setResult(Activity.RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, dataset))
        finish()
    }

    companion object {
        private const val EXTRA_PACKAGE = "pkg"
        private const val EXTRA_DOMAIN = "domain"
        private const val EXTRA_USER_IDS = "userIds"
        private const val EXTRA_PASSWORD_IDS = "passwordIds"
        private const val EXTRA_USERNAME = "username"
        private const val EXTRA_PASSWORD = "password"
        private const val EXTRA_SAVE = "save"
        private const val EXTRA_IDENTITY_IDS = "identityIds"
        private const val EXTRA_IDENTITY_KEYS = "identityKeys"

        private fun base(context: Context, t: FillTarget) = Intent(context, AutofillActivity::class.java)
            .putExtra(EXTRA_PACKAGE, t.packageName).putExtra(EXTRA_DOMAIN, t.webDomain)
            .putIds(EXTRA_USER_IDS, t.usernameIds).putIds(EXTRA_PASSWORD_IDS, t.passwordIds)
            .putIds(EXTRA_IDENTITY_IDS, t.identityFields.map { it.first })
            .putStringArrayListExtra(EXTRA_IDENTITY_KEYS, ArrayList(t.identityFields.map { it.second }))

        fun fillIntent(context: Context, t: FillTarget) = base(context, t)

        fun saveIntent(context: Context, t: FillTarget, username: String?, password: String) =
            base(context, t).putExtra(EXTRA_SAVE, true).putExtra(EXTRA_USERNAME, username).putExtra(EXTRA_PASSWORD, password)
    }
}

@Composable
internal fun Picker(target: FillTarget, all: List<VaultItem>, onPick: (VaultItem) -> Unit) {
    var query by remember { mutableStateOf("") }
    var reprompt by remember { mutableStateOf<VaultItem?>(null) }
    val wanted = if (target.isIdentity) ItemType.IDENTITY else ItemType.LOGIN
    val logins = remember(all) { all.filter { it.type == wanted && !it.deleted } }
    val matches = remember(logins) { if (target.isIdentity) emptyList() else target.matches(logins) }
    val shown = remember(query, logins) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) matches + (logins - matches.toSet())
        else logins.filter { it.name.lowercase().contains(q) || it.login?.username?.lowercase()?.contains(q) == true || it.host?.contains(q) == true ||
            it.identity?.byKey?.values?.any { v -> v.lowercase().contains(q) } == true }
    }
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Text("Fill in ${target.label}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp))
        OutlinedTextField(query, { query = it }, singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) },
            placeholder = { Text(if (target.isIdentity) "Search identities" else "Search logins") }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
            if (query.isBlank() && matches.isNotEmpty()) item { Header("For this ${if (target.webDomain != null) "site" else "app"}") }
            items(shown, key = { it.id }) { item ->
                if (query.isBlank() && matches.isNotEmpty() && item == shown.getOrNull(matches.size)) Header("All logins")
                ListItem(
                    headlineContent = { Text(item.name) },
                    supportingContent = { Text(if (target.isIdentity) WardenAutofillService.identitySubtitle(item) else listOfNotNull(item.login?.username, item.host).joinToString(" · ")) },
                    modifier = Modifier.clickable { if (item.reprompt) reprompt = item else onPick(item) },
                )
                HorizontalDivider()
            }
        }
    }
    reprompt?.let { item ->
        com.williamsfyi.warden.ui.MasterPasswordDialog(onDone = { ok -> reprompt = null; if (ok) onPick(item) })
    }
}

@Composable
private fun Header(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(16.dp, 12.dp))
}
