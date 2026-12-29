/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.ui

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.williamsfyi.warden.SecretClipboard
import com.williamsfyi.warden.Warden
import com.williamsfyi.warden.vault.Health
import com.williamsfyi.warden.vault.Send
import com.williamsfyi.warden.vault.Vault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolScaffold(title: String, onBack: () -> Unit, fab: @Composable () -> Unit = {}, content: @Composable (PaddingValues) -> Unit) {
    BackHandler(onBack = onBack)
    Scaffold(topBar = {
        TopAppBar(title = { Text(title) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } })
    }, floatingActionButton = fab, content = content)
}

// ----- Send -----

/** Sends: share a note or a file by link; it deletes itself after a few days or a number of views. */
@Composable
fun SendsScreen(warden: Warden, vault: Vault, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Send?>(null) }
    fun share(link: String) {
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), "Share Send link"))
    }
    if (creating) { NewSendScreen(warden, onDone = { link -> creating = false; link?.let(::share) }); return }
    ToolScaffold("Send", onBack, fab = {
        ExtendedFloatingActionButton(onClick = { creating = true }, icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("New Send") })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                Text("Share a note or a file with anyone, even without Bitwarden or Warden. It's encrypted on this phone; the key is in the link, so the server can't read it.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            }
            if (vault.sends.isEmpty()) item { Text("No Sends yet.", modifier = Modifier.padding(16.dp)) }
            items(vault.sends, key = { it.id }) { send ->
                val link = send.keyMaterial?.let { warden.sendLink(send.accessId, it) }
                ListItem(
                    leadingContent = { Icon(Icons.AutoMirrored.Rounded.Send, null) },
                    headlineContent = { Text(send.name) },
                    supportingContent = {
                        Text(listOfNotNull(
                            if (send.isFile) "File" else null,
                            send.deletionDate?.take(10)?.let { "deletes $it" },
                            send.maxAccessCount?.let { "${send.accessCount}/$it views" } ?: "${send.accessCount} views",
                            if (send.hasPassword) "password" else null,
                            if (send.disabled) "disabled" else null,
                        ).joinToString(" · "))
                    },
                    trailingContent = {
                        Row {
                            if (link != null) IconButton(onClick = { share(link) }) { Icon(Icons.Rounded.Share, "Share link") }
                            IconButton(onClick = { deleting = send }) { Icon(Icons.Rounded.Delete, "Delete") }
                        }
                    },
                    modifier = Modifier.clickable(enabled = link != null) {
                        SecretClipboard.copy(context, "Send link", link!!, false, 0)
                        Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
                    },
                )
                HorizontalDivider()
            }
        }
    }
    deleting?.let { send ->
        ConfirmDialog("Delete \"${send.name}\"?", "The link stops working straight away.", "Delete", onConfirm = {
            deleting = null
            scope.launch { try { warden.deleteSend(send.id) } catch (e: Exception) { Toast.makeText(context, e.message, Toast.LENGTH_LONG).show() } }
        }, onDismiss = { deleting = null })
    }
}

@Composable
private fun NewSendScreen(warden: Warden, onDone: (String?) -> Unit) {
    var name by remember { mutableStateOf("") }
    var isFile by remember { mutableStateOf(false) }
    var file by remember { mutableStateOf<PickedFile?>(null) }
    var reading by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var days by remember { mutableStateOf(7f) }
    var limit by remember { mutableStateOf(false) }
    var views by remember { mutableStateOf(3f) }
    var hidden by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { reading = true; error = null; scope.launch {
            try { file = readPicked(context, uri, warden.maxFileBytes) } catch (e: Exception) { error = e.message } finally { reading = false }
        } }
    }
    ToolScaffold("New Send", onBack = { onDone(null) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.FilterChip(!isFile, { isFile = false }, label = { Text("Text") })
                androidx.compose.material3.FilterChip(isFile, { isFile = true }, label = { Text("File") })
            }
            OutlinedTextField(name, { name = it }, label = { Text(if (isFile) "Name (optional)" else "Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (isFile) {
                androidx.compose.material3.OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }, enabled = !reading, modifier = Modifier.fillMaxWidth()) {
                    Text(when { reading -> "Reading…"; file != null -> "${file!!.name} · ${file!!.sizeLabel}"; else -> "Choose a file" }, maxLines = 1)
                }
                Text("The person you share it with downloads it from your Vaultwarden's web vault. Up to ${sizeName(warden.maxFileBytes)}.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else OutlinedTextField(text, { text = it }, label = { Text("Text to share") }, minLines = 4, modifier = Modifier.fillMaxWidth())
            Text("Deletes after ${days.toInt()} day${if (days.toInt() == 1) "" else "s"}")
            Slider(days, { days = it }, valueRange = 1f..30f, steps = 28)
            ToggleRow("Limit views", limit) { limit = it }
            if (limit) { Text("Up to ${views.toInt()} view${if (views.toInt() == 1) "" else "s"}"); Slider(views, { views = it }, valueRange = 1f..20f, steps = 18) }
            if (!isFile) ToggleRow("Hide the text until it's revealed", hidden) { hidden = it }
            OutlinedTextField(password, { password = it }, label = { Text("Password (optional)") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(notes, { notes = it }, label = { Text("Private notes (only you see these)") }, modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(enabled = !busy && (if (isFile) file != null else text.isNotBlank()), onClick = {
                busy = true; error = null
                scope.launch {
                    try {
                        val max = if (limit) views.toInt() else null
                        onDone(if (isFile) file!!.let { f -> warden.createFileSend(name, f.name, f.bytes, notes, days.toInt(), max, password) }
                            else warden.createSend(name, text, notes, days.toInt(), max, hidden, password))
                    }
                    catch (e: Exception) { error = e.message; busy = false }
                }
            }, modifier = Modifier.fillMaxWidth()) { if (busy) CircularProgressIndicator(Modifier.padding(2.dp)) else Text("Create and share") }
        }
    }
}

@Composable
fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) { Text(label, Modifier.weight(1f)); Switch(checked, onChange) }
}

// ----- Password health -----

@Composable
fun HealthScreen(warden: Warden, vault: Vault, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val report = remember(vault) { Health.local(vault.items) }
    var exposed by remember { mutableStateOf<Map<String, Int>?>(null) }
    var checking by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val byId = vault.items.associateBy { it.id }
    ToolScaffold("Password health", onBack) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${Health.logins(vault.items).size} logins checked on this phone.", style = MaterialTheme.typography.bodyMedium)
                    if (exposed == null) {
                        Button(enabled = !checking, onClick = {
                            checking = true
                            scope.launch {
                                exposed = try {
                                    withContext(Dispatchers.IO) { Health.exposed(vault.items) { d, t -> progress = "$d of $t" } }
                                } catch (e: Exception) { Toast.makeText(context, "Couldn't reach Have I Been Pwned", Toast.LENGTH_LONG).show(); null }
                                checking = false
                            }
                        }) { Text(if (checking) "Checking… $progress" else "Check for exposed passwords") }
                        Text("Asks Have I Been Pwned whether your passwords appear in known data breaches. Only the first 5 characters of each password's SHA-1 hash are sent, never the password.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            exposed?.let { ex ->
                item { HealthHeader("Exposed (${ex.size})", "Found in data breaches. Change these first.") }
                items(ex.entries.toList(), key = { "x" + it.key }) { (id, n) -> byId[id]?.let { HealthRow(it.name, "Seen ${"%,d".format(n)} times", { onOpen(id) }) } }
            }
            item { HealthHeader("Reused (${report.reused.values.sumOf { it.size }})", "The same password on more than one login.") }
            report.reused.values.forEachIndexed { i, group ->
                items(group, key = { "r$i" + it.id }) { HealthRow(it.name, "Same password as ${group.size - 1} other${if (group.size > 2) "s" else ""}", { onOpen(it.id) }) }
            }
            item { HealthHeader("Weak (${report.weak.size})", "Short or easy to guess.") }
            items(report.weak, key = { "w" + it.id }) { HealthRow(it.name, it.login?.username.orEmpty(), { onOpen(it.id) }) }
        }
    }
}

@Composable
private fun HealthHeader(title: String, sub: String) {
    Column(Modifier.padding(16.dp, 16.dp, 16.dp, 4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun HealthRow(title: String, sub: String, onClick: () -> Unit) {
    ListItem(headlineContent = { Text(title) }, supportingContent = { Text(sub) }, modifier = Modifier.clickable(onClick = onClick))
}

// ----- Folders -----

@Composable
fun FoldersScreen(warden: Warden, vault: Vault, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<Pair<String?, String>?>(null) }
    var deleting by remember { mutableStateOf<com.williamsfyi.warden.vault.Folder?>(null) }
    fun run(block: suspend () -> Unit) { scope.launch { try { block() } catch (e: Exception) { Toast.makeText(context, e.message, Toast.LENGTH_LONG).show() } } }
    ToolScaffold("Folders", onBack, fab = {
        ExtendedFloatingActionButton(onClick = { editing = null to "" }, icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("New folder") })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(bottom = 96.dp)) {
            if (vault.folders.isEmpty()) item { Text("No folders yet.", modifier = Modifier.padding(16.dp)) }
            items(vault.folders, key = { it.id }) { f ->
                val count = vault.items.count { it.folderId == f.id && !it.deleted }
                ListItem(leadingContent = { Icon(Icons.Rounded.Folder, null) }, headlineContent = { Text(f.name) },
                    supportingContent = { Text("$count item${if (count == 1) "" else "s"}") },
                    trailingContent = {
                        Row {
                            IconButton(onClick = { editing = f.id to f.name }) { Icon(Icons.Rounded.Edit, "Rename") }
                            IconButton(onClick = { deleting = f }) { Icon(Icons.Rounded.Delete, "Delete") }
                        }
                    })
                HorizontalDivider()
            }
        }
    }
    editing?.let { (id, start) ->
        var name by remember(id) { mutableStateOf(start) }
        AlertDialog(onDismissRequest = { editing = null }, title = { Text(if (id == null) "New folder" else "Rename folder") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = {
                editing = null
                run { if (id == null) warden.createFolder(name) else warden.renameFolder(id, name) }
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } })
    }
    deleting?.let { f ->
        ConfirmDialog("Delete \"${f.name}\"?", "Its items stay in your vault, with no folder.", "Delete",
            onConfirm = { deleting = null; run { warden.deleteFolder(f.id) } }, onDismiss = { deleting = null })
    }
}
