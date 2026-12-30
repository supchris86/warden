/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.ui

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.williamsfyi.warden.Screen
import com.williamsfyi.warden.Warden
import com.williamsfyi.warden.backup.Backups
import com.williamsfyi.warden.vault.BreachWatch
import com.williamsfyi.warden.vault.Travel
import kotlinx.coroutines.launch

/** Settings → Protection: breach alerts, travel mode and automatic backups. */
@Composable
fun ProtectionSection(warden: Warden, s: Screen.Unlocked) {
    Section(title = "Protection") {
        BreachAlertsRow(warden)
        TravelRow(warden, s)
        BackupsRow(warden)
    }
}

@Composable
private fun BreachAlertsRow(warden: Warden) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(BreachWatch.isOn(warden)) }
    var checking by remember { mutableStateOf(false) }
    var last by remember { mutableStateOf(BreachWatch.lastCheck(warden)) }
    val sub = when {
        checking -> "Checking your passwords…"
        !on -> "Off. Watchtower can still check by hand"
        last > 0 -> "Checked ${DateUtils.getRelativeTimeSpanString(last)}. Tap to check now"
        else -> "Warns you when a password shows up in a new data breach"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            SettingRow("Breach alerts", sub, Icons.Rounded.GppMaybe) {
                if (checking) return@SettingRow
                checking = true
                scope.launch {
                    val r = runCatching { BreachWatch.maybeCheck(warden, force = true) }
                    checking = false; last = BreachWatch.lastCheck(warden)
                    val msg = r.fold({ n -> if ((n ?: 0) == 0) "No new breaches" else "$n new — see your notifications or Watchtower" },
                        { "Couldn't check: ${it.message}" })
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
        Switch(on, { on = it; BreachWatch.setOn(warden, it) }, Modifier.padding(end = 16.dp))
    }
}

@Composable
private fun TravelRow(warden: Warden, s: Screen.Unlocked) {
    var open by remember { mutableStateOf(false) }
    val settings = remember(s.travel, open) { Travel.read(warden) }
    SettingRow("Travel mode", if (s.travel) "On: only the folders you chose are on this phone" else "Keep only chosen folders on this phone while you travel", Icons.Rounded.Flight) { open = true }
    if (open) {
        if (s.travel) EndTravelDialog(warden) { open = false } else StartTravelDialog(warden, s, settings) { open = false }
    }
}

@Composable
private fun StartTravelDialog(warden: Warden, s: Screen.Unlocked, start: Travel.Settings, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var folders by remember { mutableStateOf(start.folders.intersect(s.vault.folders.map { it.id }.toSet())) }
    var noFolder by remember { mutableStateOf(start.noFolder) }
    var orgs by remember { mutableStateOf(start.organizations) }
    val keep = Travel.Settings(true, folders, noFolder, orgs)
    val kept = s.vault.items.count { !it.deleted && keepsItem(it.organizationId, it.folderId, keep) }
    val gone = s.vault.items.count { !it.deleted } - kept
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Travel mode") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text("Choose what stays on this phone. Everything else is removed from it (not just hidden) until you turn travel mode off with your master password. The server and your other devices keep it all.",
                    style = MaterialTheme.typography.bodyMedium)
                CheckRow("Items in no folder", noFolder) { noFolder = it }
                s.vault.folders.sortedBy { it.name.lowercase() }.forEach { f ->
                    CheckRow(f.name, f.id in folders) { on -> folders = if (on) folders + f.id else folders - f.id }
                }
                if (s.vault.organizations.isNotEmpty()) CheckRow("Organization items (shared with you)", orgs) { orgs = it }
                Text("$kept items stay, $gone leave this phone.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    runCatching { warden.startTravel(keep) }
                        .onSuccess { Toast.makeText(context, "Travel mode is on", Toast.LENGTH_SHORT).show(); onDismiss() }
                        .onFailure { Toast.makeText(context, it.message ?: "Couldn't turn travel mode on", Toast.LENGTH_LONG).show() }
                }
            }) { Text("Turn on") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

private fun keepsItem(org: String?, folder: String?, s: Travel.Settings) = when {
    org != null -> s.organizations
    folder == null -> s.noFolder
    else -> folder in s.folders
}

@Composable
private fun EndTravelDialog(warden: Warden, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text("Turn travel mode off") },
        text = {
            Column {
                Text("Enter your master password to bring everything back to this phone.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(pw, { pw = it; wrong = false }, label = { Text("Master password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), isError = wrong,
                    supportingText = if (wrong) { { Text("That's not the master password") } } else null,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
            }
        },
        confirmButton = {
            TextButton(enabled = pw.isNotEmpty() && !busy, onClick = {
                busy = true
                scope.launch { val ok = warden.endTravel(pw); busy = false; if (ok) onDismiss() else wrong = true }
            }) { Text(if (busy) "Checking…" else "Turn off") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChange)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun BackupsRow(warden: Warden) {
    var open by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    val st = remember(version, open) { Backups.status(warden) }
    val sub = when {
        st.where == Backups.Where.NONE || !st.hasPassword -> "Off. Encrypted backups to a folder or WebDAV, on a schedule"
        st.error != null -> "Didn't work last time: ${st.error}"
        st.last > 0 -> "${whereLabel(st)} · last ${DateUtils.getRelativeTimeSpanString(st.last)}"
        else -> "${whereLabel(st)} · first one after the next sync"
    }
    SettingRow("Automatic backups", sub, Icons.Rounded.Backup) { open = true }
    if (open) BackupsDialog(warden, onChanged = { version++ }) { open = false }
}

private fun whereLabel(st: Backups.Status) = when (st.where) {
    Backups.Where.WEBDAV -> "WebDAV" + (st.davUrl?.let { runCatching { " (" + Uri.parse(it).host + ")" }.getOrDefault("") } ?: "")
    Backups.Where.FOLDER -> st.folderName ?: "A folder"
    Backups.Where.NONE -> "Off"
}

@Composable
private fun BackupsDialog(warden: Warden, onChanged: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    val st = remember(version) { Backups.status(warden) }
    fun changed() { version++; onChanged() }
    var askPassword by remember { mutableStateOf(false) }
    var askDav by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            val name = uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')?.ifEmpty { null } ?: "Chosen folder"
            Backups.setFolder(warden, uri, name); changed()
        }
    }

    AlertDialog(onDismissRequest = onDismiss, title = { Text("Automatic backups") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text("A password-protected export of your vault (Bitwarden's format, so any Bitwarden or Vaultwarden account can import it), made while Warden is open and synced. The newest ${Backups.KEEP} are kept.",
                    style = MaterialTheme.typography.bodyMedium)
                Text("Where", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
                Choice("Off", st.where == Backups.Where.NONE) { Backups.setWhere(warden, Backups.Where.NONE); changed() }
                Choice("A folder" + (st.folderName?.let { " · $it" } ?: ""), st.where == Backups.Where.FOLDER) { pickFolder.launch(null) }
                Text("On the phone, or in any storage app that offers folders: Files, Google Drive, Dropbox, OneDrive, a USB stick…",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 48.dp))
                Choice("WebDAV" + (st.davUrl?.let { " · " + (Uri.parse(it).host ?: it) } ?: ""), st.where == Backups.Where.WEBDAV) {
                    if (st.davUrl != null && st.where != Backups.Where.WEBDAV) { Backups.setWhere(warden, Backups.Where.WEBDAV); changed() } else askDav = true
                }
                Text("Nextcloud, ownCloud, Synology, a NAS, most self-hosted storage", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 48.dp))
                Text("How often", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
                Choice("Every day", st.everyDays == 1) { Backups.setEvery(warden, 1); changed() }
                Choice("Every week", st.everyDays == 7) { Backups.setEvery(warden, 7); changed() }
                TextButton(onClick = { askPassword = true }) { Text(if (st.hasPassword) "Change the backup password" else "Set a backup password") }
                if (st.davUrl != null) TextButton(onClick = { Backups.forgetWebDav(warden); changed() }) { Text("Forget the WebDAV sign-in") }
                st.error?.let { Text("Last time: $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && st.where != Backups.Where.NONE && st.hasPassword, onClick = {
                busy = true
                scope.launch {
                    runCatching { Backups.run(warden) }
                        .onSuccess { Toast.makeText(context, "Saved $it", Toast.LENGTH_SHORT).show() }
                        .onFailure { Toast.makeText(context, it.message ?: "The backup didn't work", Toast.LENGTH_LONG).show() }
                    busy = false; changed()
                }
            }) { Text(if (busy) "Backing up…" else "Back up now") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Done") } })

    if (askPassword) BackupPasswordDialog { pw ->
        askPassword = false
        if (pw != null) scope.launch {
            Backups.setPassword(warden, pw); changed()
            Toast.makeText(context, "Backup password set. Keep it somewhere safe: you'll need it to restore.", Toast.LENGTH_LONG).show()
        }
    }
    if (askDav) WebDavDialog(warden, st) { ok -> askDav = false; if (ok) changed() }
}

@Composable
private fun WebDavDialog(warden: Warden, st: Backups.Status, onDone: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(st.davUrl ?: "") }
    var user by remember { mutableStateOf(st.davUser ?: "") }
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = { if (!busy) onDone(false) }, title = { Text("WebDAV folder") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("The address of the folder for backups (Warden makes it if it isn't there). For Nextcloud: https://your-cloud/remote.php/dav/files/your-name/Warden backups. Use an app password if your service has them.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(url, { url = it; error = null }, label = { Text("Folder address") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                OutlinedTextField(user, { user = it; error = null }, label = { Text("User name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(pw, { pw = it; error = null }, label = { Text("Password or app password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), isError = error != null,
                    supportingText = error?.let { { Text(it) } }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && url.isNotBlank() && user.isNotBlank() && pw.isNotEmpty(), onClick = {
                busy = true; error = null
                scope.launch {
                    runCatching { Backups.setWebDav(warden, url, user.trim(), pw) }
                        .onSuccess { Toast.makeText(context, "WebDAV folder ready for backups", Toast.LENGTH_SHORT).show(); onDone(true) }
                        .onFailure { error = it.message ?: "Couldn't open that folder" }
                    busy = false
                }
            }) { Text(if (busy) "Checking…" else "Save") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { onDone(false) }) { Text("Cancel") } })
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun BackupPasswordDialog(onDone: (String?) -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = { onDone(null) }, title = { Text("Backup password") },
        text = {
            Column {
                Text("You'll need it to open a backup. Use one you'll remember even if this phone is gone: it isn't your master password, and Warden can't show it to you later.",
                    style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(a, { a = it }, label = { Text("Password (at least 8 characters)") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                OutlinedTextField(b, { b = it }, label = { Text("Again") }, singleLine = true, isError = b.isNotEmpty() && a != b,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(enabled = a.length >= 8 && a == b, onClick = { onDone(a) }) { Text("Set") } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Cancel") } })
}

/** Settings → Your data: save the Emergency Kit PDF to print. */
@Composable
fun EmergencyKitRow(warden: Warden, email: String, server: String, name: String?) {
    val context = LocalContext.current
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri: Uri? ->
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)?.use { com.williamsfyi.warden.vault.EmergencyKit.write(it, email, server, name) }
        }.onSuccess { Toast.makeText(context, "Saved. Print it, write in your master password, keep it safe.", Toast.LENGTH_LONG).show() }
            .onFailure { Toast.makeText(context, "Couldn't save it: ${it.message}", Toast.LENGTH_LONG).show() }
    }
    SettingRow("Emergency Kit", "A page to print with your server and email, and a box for your master password", Icons.Rounded.Description) {
        save.launch("Warden Emergency Kit.pdf")
    }
}
