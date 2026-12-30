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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.ui.graphics.asImageBitmap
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

/**
 * Large Type (as in 1Password): the password in big letters, one character per box with its position underneath, to
 * read across a room or type into a TV. Digits and symbols get their own colours, so 0/O and 1/l are easy to tell.
 */
@Composable
fun LargeTypeDialog(value: String, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(28.dp),
            onClick = onDismiss) {
            Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    value.forEachIndexed { i, c ->
                        val color = when {
                            c.isDigit() -> androidx.compose.ui.graphics.Color(0xFF42A5F5)
                            c.isLetter() -> MaterialTheme.colorScheme.onSurface
                            else -> androidx.compose.ui.graphics.Color(0xFFFFA726)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.size(width = 44.dp, height = 70.dp)
                                .then(Modifier.padding(0.dp))) {
                            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(10.dp), modifier = Modifier.size(44.dp, 52.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(if (c == ' ') "␣" else c.toString(), color = color, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        style = MaterialTheme.typography.headlineMedium)
                                }
                            }
                            Text("${i + 1}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Text("Tap to close", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
            }
        }
    }
}

/** What a shared item says: the parts someone needs, in plain words. */
internal fun shareText(item: VaultItem, includeNotes: Boolean, includeTotp: Boolean): String = buildString {
    appendLine(item.name)
    item.login?.let { l ->
        l.uris.forEach { u -> if (!u.uri.startsWith("androidapp://")) appendLine("Website: ${u.uri}") }
        l.username?.takeIf { it.isNotEmpty() }?.let { appendLine("Username: $it") }
        l.password?.takeIf { it.isNotEmpty() }?.let { appendLine("Password: $it") }
        if (includeTotp) l.totp?.takeIf { it.isNotEmpty() }?.let { appendLine("2-step key: $it") }
    }
    item.card?.let { c ->
        c.cardholderName?.let { appendLine("Name on card: $it") }; c.number?.let { appendLine("Number: $it") }
        if (c.expMonth != null || c.expYear != null) appendLine("Expires: ${c.expMonth.orEmpty()}/${c.expYear.orEmpty()}")
        c.code?.let { appendLine("Security code: $it") }
    }
    item.identity?.values?.forEach { (k, v) -> appendLine("$k: $v") }
    item.fields.filter { it.type != 3 && it.value.isNotEmpty() }.forEach { appendLine("${it.name}: ${it.value}") }
    if (includeNotes) item.notes?.takeIf { it.isNotBlank() }?.let { appendLine(); appendLine(it) }
}.trimEnd()

/**
 * Share an item by link (as in 1Password): a copy of its details goes into a Send, encrypted on the phone with a key
 * that's only in the link. It deletes itself after the time or number of views you pick. Changing the item later
 * doesn't change what was shared.
 */
@Composable
fun ShareItemDialog(warden: Warden, item: VaultItem, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var days by remember { mutableIntStateOf(1) }
    var views by remember { mutableIntStateOf(1) }
    var notes by remember { mutableStateOf(false) }
    var totp by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf<String?>(null) }
    val l = link
    if (l != null) {
        AlertDialog(onDismissRequest = onDismiss, title = { Text("Link ready") },
            text = {
                Column {
                    Text("Anyone with this link can open it ${if (views == 1) "once" else "$views times"} in the next ${if (days == 1) "day" else "$days days"}." +
                        if (password.isNotEmpty()) " They'll need the password too." else "", style = MaterialTheme.typography.bodyMedium)
                    Text(l, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 12.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, l), "Share link"))
                }) { Text("Share") }
            },
            dismissButton = {
                TextButton(onClick = { SecretClipboard.copy(context, "Link", l, false, warden.clearClipboardSeconds); Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show() }) { Text("Copy") }
            })
        return
    }
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text("Share “${item.name}”") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                Text("Makes a link to a copy of this item, encrypted on your phone. The key is only in the link.", style = MaterialTheme.typography.bodyMedium)
                Text("Link works for", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1 to "1 day", 7 to "7 days", 30 to "30 days").forEach { (d, t) ->
                        androidx.compose.material3.FilterChip(days == d, { days = d }, { Text(t) })
                    }
                }
                Text("Can be opened", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1 to "Once", 5 to "5 times", 0 to "Any number").forEach { (v, t) ->
                        androidx.compose.material3.FilterChip(views == v, { views = v }, { Text(t) })
                    }
                }
                if (!item.notes.isNullOrBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(notes, { notes = it }); Text("Include the notes")
                }
                if (!item.login?.totp.isNullOrEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(totp, { totp = it }); Text("Include the 2-step key")
                }
                androidx.compose.material3.OutlinedTextField(password, { password = it }, label = { Text("Password for the link (optional)") }, singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    runCatching { warden.createSend(item.name, shareText(item, notes, totp), "Shared from Warden", days, views.takeIf { it > 0 }, true, password.ifEmpty { null }) }
                        .onSuccess { link = it }
                        .onFailure { Toast.makeText(context, it.message ?: "Couldn't make the link", Toast.LENGTH_LONG).show() }
                    busy = false
                }
            }) { Text(if (busy) "Making link…" else "Make link") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } })
}

/** The text guests' phones read from a Wi-Fi QR code: WIFI:T:WPA;S:name;P:password;; with special characters escaped. */
internal fun wifiQrText(item: VaultItem): String? {
    fun f(n: String) = item.fields.firstOrNull { it.name.equals(n, true) }?.value?.trim().orEmpty()
    val ssid = f("Network name").ifEmpty { return null }
    val pw = f("Password")
    val sec = f("Security").uppercase()
    val type = when { pw.isEmpty() -> "nopass"; "WEP" in sec -> "WEP"; else -> "WPA" }
    fun esc(s: String) = s.replace(Regex("""([\\;,:"])"""), "\\\\$1")
    return "WIFI:T:$type;S:${esc(ssid)};" + (if (pw.isNotEmpty()) "P:${esc(pw)};" else "") + ";"
}

/** On a Wi-Fi item: a QR code guests can scan with their camera to join the network. */
@Composable
fun WifiQrSection(item: VaultItem) {
    val text = remember(item) { wifiQrText(item) } ?: return
    var show by remember { mutableStateOf(false) }
    Section { SettingRow("Show Wi-Fi QR code", "Guests scan it with their camera to join, no typing", Icons.Rounded.QrCode2) { show = true } }
    if (show) {
        val bmp = remember(text) { com.williamsfyi.warden.vault.EmergencyKit.qr(text, 720).asImageBitmap() }
        androidx.compose.ui.window.Dialog(onDismissRequest = { show = false }) {
            Surface(shape = RoundedCornerShape(28.dp), color = androidx.compose.ui.graphics.Color.White, onClick = { show = false }) {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    androidx.compose.foundation.Image(bmp, "Wi-Fi QR code", modifier = Modifier.size(260.dp))
                    Text(item.fields.firstOrNull { it.name.equals("Network name", true) }?.value.orEmpty(),
                        color = androidx.compose.ui.graphics.Color.Black, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                    Text("Point a phone's camera at the code", color = androidx.compose.ui.graphics.Color.DarkGray, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** Settings → Filling in: one row per installed Chrome or Brave, saying whether it lets Warden fill in. */
@Composable
fun BrowserRows() {
    val context = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    // Back from the browser's settings: look again.
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) version++ }
        owner.lifecycle.addObserver(obs); onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val list = remember(version) { com.williamsfyi.warden.autofill.Browsers.installed(context).map { it to com.williamsfyi.warden.autofill.Browsers.state(context, it) } }
    list.forEach { (b, st) ->
        SettingRow("Fill in ${b.name}", when (st) {
            com.williamsfyi.warden.autofill.Browsers.State.ON -> "On: ${b.name} lets Warden fill in websites"
            com.williamsfyi.warden.autofill.Browsers.State.OFF -> "Off: tap, then choose Autofill using another service"
            else -> "In ${b.name}: Settings → Autofill services → Autofill using another service"
        }, Icons.Rounded.Language) { com.williamsfyi.warden.autofill.Browsers.openSettings(context, b) }
    }
}

/** On the Vault screen, once: a browser on this phone still keeps Warden out. */
@Composable
fun BrowserTip(warden: Warden) {
    val context = LocalContext.current
    var dismissed by remember { mutableStateOf(warden.browserTipDismissed) }
    if (dismissed || !Integrations.autofillEnabled(context)) return
    val needing = remember { com.williamsfyi.warden.autofill.Browsers.needingSetup(context) }
    val b = needing.firstOrNull() ?: return
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(16.dp), modifier = Modifier.padding(16.dp, 12.dp, 16.dp, 0.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Let Warden fill in ${b.name}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
            Text("${b.name} uses its own password manager until you choose Autofill using another service in its settings.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.padding(top = 4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                Button(onClick = { com.williamsfyi.warden.autofill.Browsers.openSettings(context, b) }) { Text("Open ${b.name} settings") }
                TextButton(onClick = { dismissed = true; warden.browserTipDismissed = true }) { Text("Not now") }
            }
        }
    }
}
