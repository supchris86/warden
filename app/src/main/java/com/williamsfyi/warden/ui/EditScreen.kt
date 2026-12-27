/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.williamsfyi.warden.Warden
import com.williamsfyi.warden.vault.ItemDraft
import com.williamsfyi.warden.vault.ItemField
import com.williamsfyi.warden.vault.ItemType
import com.williamsfyi.warden.vault.Vault
import com.williamsfyi.warden.vault.VaultReader
import kotlinx.coroutines.launch

/** Adds an item (no [start].id) or edits one. [onDone] gets the saved item's id, or null after a delete or cancel. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditScreen(warden: Warden, vault: Vault, start: ItemDraft, onDone: (String?) -> Unit) {
    var d by remember { mutableStateOf(start) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var generator by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val isNew = start.id == null

    if (scanning) {
        QrScanner(onResult = { text -> d = d.copy(totp = text); scanning = false }, onCancel = { scanning = false })
        return
    }
    if (generator) {
        BackHandler { generator = false }
        GeneratorScreen(warden, onBack = { generator = false }, onUse = { d = d.copy(password = it); generator = false })
        return
    }
    BackHandler { if (d != start) confirmDiscard = true else onDone(start.id) }

    fun save() {
        if (d.name.isBlank()) { error = "Give it a name"; return }
        busy = true; error = null
        scope.launch {
            try { onDone(warden.saveItem(d)) } catch (e: Exception) { error = e.message ?: "Couldn't save"; busy = false }
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(if (isNew) "New ${d.type.label.lowercase()}" else "Edit") },
            navigationIcon = { IconButton(onClick = { if (d != start) confirmDiscard = true else onDone(start.id) }) { Icon(Icons.Rounded.Close, "Cancel") } },
            actions = {
                if (busy) CircularProgressIndicator(Modifier.size(24.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                else TextButton(onClick = ::save) { Text("Save") }
            },
        )
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (isNew) TypePicker(d.type) { d = d.copy(type = it) }
            Field("Name", d.name, capitalize = true) { d = d.copy(name = it) }
            FolderPicker(vault, d.folderId, onPick = { d = d.copy(folderId = it) }, onNew = { newFolder = true })

            when (d.type) {
                ItemType.LOGIN -> {
                    Field("Username", d.username) { d = d.copy(username = it) }
                    SecretField("Password", d.password, trailingExtra = {
                        IconButton(onClick = { generator = true }) { Icon(Icons.Rounded.Password, "Generate a password") }
                    }) { d = d.copy(password = it) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Field("Authenticator key (TOTP)", d.totp, mono = true) { d = d.copy(totp = it) } }
                        IconButton(onClick = { scanning = true }) { Icon(Icons.Rounded.QrCodeScanner, "Scan a QR code") }
                    }
                    d.uris.forEachIndexed { i, u ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(u, { v -> d = d.copy(uris = d.uris.toMutableList().also { it[i] = v }) },
                                label = { Text("Website") }, singleLine = true, placeholder = { Text("example.com") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                                modifier = Modifier.weight(1f))
                            if (d.uris.size > 1) IconButton(onClick = { d = d.copy(uris = d.uris.toMutableList().also { it.removeAt(i) }) }) { Icon(Icons.Rounded.Close, "Remove") }
                        }
                    }
                    TextButton(onClick = { d = d.copy(uris = d.uris + "") }) { Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(8.dp)); Text("Add website") }
                    val passkeys = start.id?.let { vault.item(it)?.passkeys?.size } ?: 0
                    if (passkeys > 0) Text("$passkeys passkey${if (passkeys == 1) "" else "s"} saved on this login (kept as they are).",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                ItemType.CARD -> {
                    Field("Cardholder name", d.cardholderName, capitalize = true) { d = d.copy(cardholderName = it) }
                    Field("Brand", d.brand, capitalize = true) { d = d.copy(brand = it) }
                    SecretField("Number", d.number, keyboard = KeyboardType.Number) { d = d.copy(number = it) }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.weight(1f)) { Field("Exp. month", d.expMonth, keyboard = KeyboardType.Number) { d = d.copy(expMonth = it.take(2)) } }
                        Box(Modifier.weight(1f)) { Field("Exp. year", d.expYear, keyboard = KeyboardType.Number) { d = d.copy(expYear = it.take(4)) } }
                    }
                    SecretField("Security code", d.code, keyboard = KeyboardType.Number) { d = d.copy(code = it.take(4)) }
                }
                ItemType.IDENTITY -> VaultReader.IDENTITY_FIELDS.forEach { (k, label) ->
                    val sensitive = k in setOf("ssn", "passportNumber", "licenseNumber")
                    if (sensitive) SecretField(label, d.identity[k].orEmpty()) { v -> d = d.copy(identity = d.identity + (k to v)) }
                    else Field(label, d.identity[k].orEmpty(), capitalize = k !in setOf("email", "username"),
                        keyboard = when (k) { "email" -> KeyboardType.Email; "phone" -> KeyboardType.Phone; else -> KeyboardType.Text }) { v ->
                        d = d.copy(identity = d.identity + (k to v))
                    }
                }
                ItemType.SSH_KEY -> {
                    SecretField("Private key", d.privateKey, singleLine = false) { d = d.copy(privateKey = it) }
                    Field("Public key", d.publicKey, mono = true, singleLine = false) { d = d.copy(publicKey = it) }
                    Field("Fingerprint", d.fingerprint, mono = true) { d = d.copy(fingerprint = it) }
                }
                ItemType.NOTE -> Unit
            }

            OutlinedTextField(d.notes, { d = d.copy(notes = it) }, label = { Text("Notes") }, minLines = if (d.type == ItemType.NOTE) 6 else 3,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), modifier = Modifier.fillMaxWidth())

            Text("Custom fields", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            d.fields.forEachIndexed { i, f -> FieldEditor(f, onChange = { nf -> d = d.copy(fields = d.fields.toMutableList().also { it[i] = nf }) },
                onRemove = { d = d.copy(fields = d.fields.toMutableList().also { it.removeAt(i) }) }) }
            AddFieldButton { type -> d = d.copy(fields = d.fields + ItemField("", if (type == 2) "false" else "", type)) }

            HorizontalDivider()
            Switch2("Favorite", d.favorite) { d = d.copy(favorite = it) }
            Switch2("Ask for master password", d.reprompt) { d = d.copy(reprompt = it) }
            if (!isNew) {
                Spacer(Modifier.padding(8.dp))
                OutlinedButton(onClick = { confirmDelete = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(8.dp))
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.padding(24.dp))
        }
    }

    if (confirmDelete) ConfirmDialog("Delete this item?", "It goes to the trash; you can restore it from your web vault for 30 days.", "Delete",
        onConfirm = {
            confirmDelete = false; busy = true
            scope.launch { try { warden.trashItem(start.id!!); onDone(null) } catch (e: Exception) { error = e.message; busy = false } }
        }, onDismiss = { confirmDelete = false })
    if (confirmDiscard) ConfirmDialog("Discard changes?", "What you've changed here won't be saved.", "Discard",
        onConfirm = { confirmDiscard = false; onDone(start.id) }, onDismiss = { confirmDiscard = false })
    if (newFolder) NewFolderDialog(onDismiss = { newFolder = false }, onCreate = { name ->
        scope.launch {
            try { val id = warden.createFolder(name); d = d.copy(folderId = id) } catch (e: Exception) { error = e.message }
            newFolder = false
        }
    })
}

@Composable
private fun Field(label: String, value: String, mono: Boolean = false, capitalize: Boolean = false, singleLine: Boolean = true,
                  keyboard: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = singleLine, minLines = if (singleLine) 1 else 3,
        textStyle = if (mono) MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace) else MaterialTheme.typography.bodyLarge,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false,
            capitalization = if (capitalize) KeyboardCapitalization.Words else KeyboardCapitalization.None),
        modifier = Modifier.fillMaxWidth())
}

@Composable
private fun SecretField(label: String, value: String, keyboard: KeyboardType = KeyboardType.Password, singleLine: Boolean = true,
                        trailingExtra: (@Composable () -> Unit)? = null, onChange: (String) -> Unit) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = singleLine, minLines = if (singleLine) 1 else 3,
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = if (keyboard == KeyboardType.Number) KeyboardType.NumberPassword else KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = {
            Row {
                trailingExtra?.invoke()
                IconButton(onClick = { show = !show }) { Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (show) "Hide" else "Show") }
            }
        },
        modifier = Modifier.fillMaxWidth())
}

@Composable
private fun Switch2(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f)); Switch(checked, onChange)
    }
}

@Composable
private fun TypePicker(type: ItemType, onPick: (ItemType) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text("Type: ${type.label}") }
        DropdownMenu(open, { open = false }) {
            ItemType.entries.forEach { t -> DropdownMenuItem(text = { Text(t.label) }, onClick = { onPick(t); open = false }) }
        }
    }
}

@Composable
private fun FolderPicker(vault: Vault, folderId: String?, onPick: (String?) -> Unit, onNew: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val name = vault.folders.firstOrNull { it.id == folderId }?.name ?: "No folder"
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text("Folder: $name") }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text("No folder") }, onClick = { onPick(null); open = false })
            vault.folders.forEach { f -> DropdownMenuItem(text = { Text(f.name) }, onClick = { onPick(f.id); open = false }) }
            HorizontalDivider()
            DropdownMenuItem(text = { Text("New folder…") }, leadingIcon = { Icon(Icons.Rounded.Add, null) }, onClick = { open = false; onNew() })
        }
    }
}

@Composable
private fun FieldEditor(f: ItemField, onChange: (ItemField) -> Unit, onRemove: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(f.name, { onChange(f.copy(name = it)) }, label = { Text("Field name") }, singleLine = true, modifier = Modifier.weight(1f))
            IconButton(onClick = onRemove) { Icon(Icons.Rounded.Close, "Remove field") }
        }
        when {
            f.linked -> Text("Linked field (edit it in the web vault)", style = MaterialTheme.typography.bodySmall)
            f.boolean -> Switch2("Value", f.value.equals("true", true)) { onChange(f.copy(value = it.toString())) }
            f.hidden -> SecretField("Value", f.value) { onChange(f.copy(value = it)) }
            else -> Field("Value", f.value) { onChange(f.copy(value = it)) }
        }
    }
}

@Composable
private fun AddFieldButton(onAdd: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(8.dp)); Text("Add field") }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text("Text") }, onClick = { onAdd(0); open = false })
            DropdownMenuItem(text = { Text("Hidden") }, onClick = { onAdd(1); open = false })
            DropdownMenuItem(text = { Text("Checkbox") }, onClick = { onAdd(2); open = false })
        }
    }
}

@Composable
private fun NewFolderDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("New folder") },
        text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onCreate(name) }) { Text("Create") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
