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
import com.williamsfyi.warden.vault.Watchtower
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.size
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
            if (vault.sends.isEmpty()) item { EmptyState(EmptyArt.SEND, "Send sensitive information safely", "Share text or a file with anyone, on any device. It stays end-to-end encrypted, and the link stops working when it expires.") }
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
    var exposed by remember { mutableStateOf<Map<String, Int>?>(null) }
    var sites by remember { mutableStateOf<Set<String>>(emptySet()) }
    var checking by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var breaches by remember { mutableStateOf<List<Watchtower.Breach>>(emptyList()) }
    var passkeySites by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(Unit) { sites = withContext(Dispatchers.IO) { Watchtower.twoFactorSites(context) } }
    LaunchedEffect(Unit) { breaches = withContext(Dispatchers.IO) { Watchtower.breaches(context) } }
    LaunchedEffect(Unit) { passkeySites = withContext(Dispatchers.IO) { Watchtower.passkeySites(context) } }
    val r = remember(vault, exposed, sites, breaches, passkeySites) {
        Watchtower.report(vault.items, exposed.orEmpty(), sites, breaches = breaches, passkeySites = passkeySites)
    }
    val byId = vault.items.associateBy { it.id }
    ToolScaffold("Watchtower", onBack) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(bottom = 32.dp)) {
            item { ScoreCard(r, exposed != null) }
            item {
                Column(Modifier.padding(16.dp, 0.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                item { HealthHeader("Exposed passwords (${ex.size})", "Found in data breaches. Change these first.") }
                items(ex.entries.toList(), key = { "x" + it.key }) { (id, n) -> byId[id]?.let { HealthRow(it.name, "Seen ${"%,d".format(n)} times", { onOpen(id) }) } }
            }
            item { HealthHeader("Compromised websites (${r.compromised.size})", if (breaches.isEmpty()) "Loading the list of breached sites…" else "These sites had a data breach after you last changed the password. Change it there.") }
            items(r.compromised, key = { "c" + it.first.id }) { (it, b) -> HealthRow(it.name, "${b.name} breach, ${java.time.format.DateTimeFormatter.ofPattern("MMM yyyy").withZone(java.time.ZoneId.systemDefault()).format(b.added)}", { onOpen(it.id) }) }
            item { HealthHeader("Reused passwords (${r.reused.values.sumOf { it.size }})", "The same password on more than one login.") }
            r.reused.values.forEachIndexed { i, group ->
                items(group, key = { "r$i" + it.id }) { HealthRow(it.name, "Same password as ${group.size - 1} other${if (group.size > 2) "s" else ""}", { onOpen(it.id) }) }
            }
            item { HealthHeader("Weak passwords (${r.weak.size})", "Short or easy to guess.") }
            items(r.weak, key = { "w" + it.id }) { HealthRow(it.name, it.login?.username.orEmpty(), { onOpen(it.id) }) }
            item { HealthHeader("2-step login available (${r.inactive2fa.size})", if (sites.isEmpty()) "Loading the list of sites that offer it…" else "These sites offer authenticator codes. Turn them on there, then add the key to the item.") }
            items(r.inactive2fa, key = { "t" + it.id }) { HealthRow(it.name, it.host.orEmpty(), { onOpen(it.id) }) }
            item { HealthHeader("Passkeys available (${r.passkeysAvailable.size})", if (passkeySites.isEmpty()) "Loading the list of sites that take passkeys…" else "These sites take passkeys. Add one there and Warden saves it: no password to steal.") }
            items(r.passkeysAvailable, key = { "p" + it.id }) { HealthRow(it.name, it.host.orEmpty(), { onOpen(it.id) }) }
            item { HealthHeader("Unsecured websites (${r.unsecured.size})", "Saved with http://, so the password travels unencrypted. Use https:// if the site has it.") }
            items(r.unsecured, key = { "u" + it.id }) { HealthRow(it.name, it.login?.uris?.firstOrNull { u -> Watchtower.isInsecure(u.uri) }?.uri.orEmpty(), { onOpen(it.id) }) }
            item { HealthHeader("Expiring (${r.expiring.size})", "Cards that have expired or will within two months.") }
            items(r.expiring, key = { "e" + it.first.id }) { (c, why) -> HealthRow(c.name, why, { onOpen(c.id) }) }
            item { HealthHeader("Duplicates (${r.duplicates.sumOf { it.size }})", "More than one login for the same site and username. Keep one, archive or delete the rest.") }
            r.duplicates.forEachIndexed { i, group ->
                items(group, key = { "d$i" + it.id }) { HealthRow(it.name, "${it.login?.username.orEmpty()} · ${it.host.orEmpty()}", { onOpen(it.id) }) }
            }
        }
    }
}

@Composable
private fun ScoreCard(r: Watchtower.Report, checkedBreaches: Boolean) {
    val color = when {
        r.score >= 90 -> androidx.compose.ui.graphics.Color(0xFF43A047)
        r.score >= 75 -> androidx.compose.ui.graphics.Color(0xFF7CB342)
        r.score >= 50 -> androidx.compose.ui.graphics.Color(0xFFFFA000)
        else -> MaterialTheme.colorScheme.error
    }
    androidx.compose.material3.Card(Modifier.fillMaxWidth().padding(16.dp)) {
        androidx.compose.foundation.layout.Row(Modifier.padding(20.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            androidx.compose.foundation.layout.Box(contentAlignment = androidx.compose.ui.Alignment.Center, modifier = Modifier.size(88.dp)) {
                androidx.compose.material3.CircularProgressIndicator(progress = { r.score / 100f }, modifier = Modifier.size(88.dp), strokeWidth = 8.dp,
                    color = color, trackColor = MaterialTheme.colorScheme.surfaceVariant)
                Text("${r.score}", style = MaterialTheme.typography.headlineMedium, color = color)
            }
            Column(Modifier.padding(start = 20.dp)) {
                Text(r.label, style = MaterialTheme.typography.titleLarge)
                Text("${r.logins} logins checked on this phone" + if (checkedBreaches) ", breaches included." else ". Check for exposed passwords to include breaches.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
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
            if (vault.folders.isEmpty()) item { EmptyState(EmptyArt.FOLDER, "No folders yet", "Folders keep your items in groups, like Work or Family. Make one with New folder.") }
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
