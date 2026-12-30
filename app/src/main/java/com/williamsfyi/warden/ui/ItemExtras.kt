/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.williamsfyi.warden.SecretClipboard
import com.williamsfyi.warden.Warden
import com.williamsfyi.warden.vault.PasswordChange
import com.williamsfyi.warden.vault.VaultItem
import com.williamsfyi.warden.watch.WristCodes
import kotlinx.coroutines.launch

/** "Saved on this phone, waiting to sync" on an item changed offline. */
@Composable
fun PendingBanner() {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CloudUpload, null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(20.dp))
            Text("Saved on this phone. It goes to the server when Warden can reach it.", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.padding(start = 12.dp))
        }
    }
}

/** "On my watch" and "Send to watch" for a login with a 2-step code. */
@Composable
fun WatchCodeSection(warden: Warden, item: VaultItem) {
    if (item.login?.totp.isNullOrEmpty() || item.deleted) return
    val context = LocalContext.current
    var on by remember(item.id) { mutableStateOf(WristCodes.isChosen(warden, item.id)) }
    Section {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                SettingRow("On my watch", if (on) "Sent with the Codes on watch tile" else "Add this code to the Codes on watch tile", Icons.Rounded.Watch) {
                    on = !on; WristCodes.setChosen(warden, item.id, on)
                }
            }
            Switch(on, { on = it; WristCodes.setChosen(warden, item.id, it) }, Modifier.padding(end = 16.dp))
        }
        TextButton(onClick = {
            Toast.makeText(context, WristCodes.message(WristCodes.send(context, warden, listOf(item.id))), Toast.LENGTH_SHORT).show()
        }, modifier = Modifier.padding(start = 56.dp, bottom = 4.dp)) { Text("Send the code to my watch now") }
    }
}

/** One-tap password change, and the new password waiting to be saved. */
@Composable
fun ChangePasswordSection(warden: Warden, item: VaultItem) {
    if (!item.canEdit || item.deleted || item.type != com.williamsfyi.warden.vault.ItemType.LOGIN) return
    val url = remember(item.id, item.login?.uris) { PasswordChange.changeUrl(item) } ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    val pending = remember(item.id, version) { PasswordChange.pending(warden, item.id) }
    var confirm by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf(false) }
    var left by remember { mutableStateOf(false) }

    // Back from the browser with a change under way: ask how it went (once).
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, pending) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP && pending != null) left = true
            if (e == Lifecycle.Event.ON_RESUME && left && pending != null) { left = false; ask = true }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    fun open() {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Toast.makeText(context, "No browser to open the site in", Toast.LENGTH_SHORT).show() }
    }
    fun save() = scope.launch {
        runCatching { PasswordChange.save(warden, item) }
            .onSuccess { Toast.makeText(context, "New password saved. The old one is in the password history.", Toast.LENGTH_SHORT).show(); version++ }
            .onFailure { Toast.makeText(context, it.message ?: "Couldn't save it", Toast.LENGTH_LONG).show() }
    }

    Section {
        if (pending == null) {
            SettingRow("Change password", "Make a new one, copy it and open the site's change-password page", Icons.Rounded.Key) { confirm = true }
        } else {
            Column(Modifier.padding(16.dp, 12.dp)) {
                Text("New password waiting", style = MaterialTheme.typography.titleSmall)
                Text("Paste it on the site's change-password page. Save it here once the site has accepted it; until then the old password stays.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                    Button(onClick = { save() }) { Text("It worked: save") }
                    OutlinedButton(onClick = { SecretClipboard.copy(context, "New password", pending.password, true, warden.clearClipboardSeconds); open() }) { Text("Copy and open") }
                }
                TextButton(onClick = { PasswordChange.forget(warden, item.id); version++ }) { Text("Throw it away") }
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Change this password?") },
        text = { Text("Warden makes a new password, copies it and opens ${Uri.parse(url).host}. Sign in there if asked, paste the new password, then come back. The old one stays saved until you confirm the change worked.") },
        confirmButton = {
            TextButton(onClick = {
                confirm = false
                runCatching { PasswordChange.start(warden, item) }.onSuccess { p ->
                    SecretClipboard.copy(context, "New password", p.password, true, warden.clearClipboardSeconds); version++; open()
                }.onFailure { Toast.makeText(context, it.message ?: "Couldn't start", Toast.LENGTH_SHORT).show() }
            }) { Text("Start") }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
    if (ask && pending != null) AlertDialog(onDismissRequest = { ask = false }, title = { Text("Did the new password work?") },
        text = { Text("If the site accepted it, save it now. The old password goes to this item's history.") },
        confirmButton = { TextButton(onClick = { ask = false; save() }) { Text("Yes, save it") } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text("Not yet") } })
}
