/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.williamsfyi.warden.api.ClientCerts
import kotlinx.coroutines.launch

/** The Settings row for the open account's server. */
@Composable
fun ClientCertSettingRow(server: String) {
    var open by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    val current = remember(server, version) { ClientCerts.forServer(server) }
    SettingRow("Client certificate", current?.label ?: "None. Only for servers that ask for one (mutual TLS)", Icons.Rounded.VerifiedUser) { open = true }
    if (open) ClientCertDialog(server, onChanged = { version++ }, onDismiss = { open = false })
}

/** The line under the server address on the sign-in screen. */
@Composable
fun ClientCertLink(server: String, show: Boolean) {
    var open by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    val current = remember(server, version) { ClientCerts.forServer(server) }
    if (current == null && !show) return
    TextButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Rounded.VerifiedUser, null, modifier = Modifier.padding(end = 8.dp))
        Text(current?.let { "Client certificate: ${it.subject}" } ?: "Server needs a client certificate?")
    }
    if (open) ClientCertDialog(server, onChanged = { version++ }, onDismiss = { open = false })
}

@Composable
fun ClientCertDialog(server: String, onChanged: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    val current = remember(server, version) { ClientCerts.forServer(server) }
    val host = remember(server) { ClientCerts.hostOf(server) }
    var file by remember { mutableStateOf<PickedFile?>(null) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun changed() { version++; onChanged() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            error = null
            file = runCatching { readPicked(context, uri, 1024L * 1024) }.getOrElse { error = it.message; null }
        }
    }

    val f = file
    if (f != null) {
        // Step two of an import: the file's password.
        AlertDialog(onDismissRequest = { if (!busy) { file = null; password = "" } }, title = { Text("Certificate password") },
            text = {
                Column {
                    Text("The password ${f.name} was exported with. Warden keeps the file sealed on this phone and offers it only to $host.",
                        style = MaterialTheme.typography.bodyMedium)
                    OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        isError = error != null, supportingText = error?.let { { Text(it) } },
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true; error = null
                    scope.launch {
                        val chars = password.toCharArray()
                        try {
                            ClientCerts.importFile(server, f.bytes, chars)
                            file = null; password = ""; changed()
                            android.widget.Toast.makeText(context, "Certificate added for $host", android.widget.Toast.LENGTH_SHORT).show()
                        } catch (e: Exception) { error = e.message ?: "Couldn't read that certificate" } finally { chars.fill(' '); busy = false }
                    }
                }) { Text(if (busy) "Checking…" else "Add") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { file = null; password = "" }) { Text("Cancel") } })
        return
    }

    AlertDialog(onDismissRequest = onDismiss, title = { Text("Client certificate") },
        text = {
            Column {
                if (host == null) {
                    Text("Enter your server's address first.", color = MaterialTheme.colorScheme.error)
                    return@Column
                }
                Text("Some self-hosted servers only let in devices that show a certificate of their own (mutual TLS). " +
                    "Warden offers this one to $host and nowhere else.", style = MaterialTheme.typography.bodyMedium)
                current?.let { c ->
                    ListItem(leadingContent = { Icon(Icons.Rounded.Badge, null, tint = MaterialTheme.colorScheme.primary) },
                        headlineContent = { Text(c.subject) },
                        supportingContent = { Text(c.where + (c.expires?.let { e -> if (e < System.currentTimeMillis()) " · expired" else "" } ?: "")) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent), modifier = Modifier.padding(top = 8.dp))
                }
                Choice(Icons.Rounded.UploadFile, "Import a certificate file", ".p12 or .pfx, with its password") { error = null; pick.launch(arrayOf("application/x-pkcs12", "application/pkcs12", "application/octet-stream", "*/*")) }
                Choice(Icons.Rounded.PhoneAndroid, "Use one installed on this phone", "From Android's certificate store") {
                    val activity = context as? Activity ?: return@Choice
                    error = null
                    scope.launch {
                        runCatching { ClientCerts.chooseInstalled(activity, server) }
                            .onSuccess { if (it != null) changed() }.onFailure { error = it.message }
                    }
                }
                if (current != null) Choice(Icons.Rounded.Delete, "Remove", "Stop offering a certificate to $host") { ClientCerts.remove(server); changed() }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } })
}

@Composable
private fun Choice(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    ListItem(modifier = Modifier.clickable(onClick = onClick), leadingContent = { Icon(icon, null) },
        headlineContent = { Text(title) }, supportingContent = { Text(subtitle) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent))
}
