/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.williamsfyi.warden.Warden
import com.williamsfyi.warden.vault.ImportPlan
import com.williamsfyi.warden.vault.ImportSource
import com.williamsfyi.warden.vault.ItemType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Exports bigger than this aren't password vaults (and would be read into memory whole). */
private const val MAX_IMPORT_BYTES = 64L * 1024 * 1024

private sealed interface ImportStep {
    data object Pick : ImportStep
    data class HowTo(val source: ImportSource) : ImportStep
    data object Reading : ImportStep
    data class Review(val label: String, val plan: ImportPlan, val fromFile: Boolean = true) : ImportStep
    data object Exchanging : ImportStep
    data class Importing(val count: Int) : ImportStep
    data class Failed(val message: String) : ImportStep
}

/**
 * Import from 1Password, LastPass or Keeper: pick the app, see how to export from it, choose the file, check what
 * was found, then everything goes into the vault in one go. The file never leaves the phone except as encrypted items.
 */
@Composable
fun ImportFlow(warden: Warden, onClose: () -> Unit) {
    var step by remember { mutableStateOf<ImportStep>(ImportStep.Pick) }
    var source by remember { mutableStateOf(ImportSource.ONE_PASSWORD) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) { step = ImportStep.HowTo(source); return@rememberLauncherForActivityResult }
        step = ImportStep.Reading
        scope.launch {
            step = try {
                val plan = withContext(Dispatchers.IO) {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(64 * 1024); var total = 0L
                        while (true) { val n = input.read(buf); if (n < 0) break; total += n
                            if (total > MAX_IMPORT_BYTES) throw IllegalArgumentException("That file is too big to be a password export."); out.write(buf, 0, n) }
                        out.toByteArray()
                    } ?: throw IllegalArgumentException("Couldn't open that file.")
                    try { source.read(bytes) } finally { bytes.fill(0) }
                }
                if (plan.items.isEmpty()) ImportStep.Failed("No items found in that file. Is it a ${source.label} export?") else ImportStep.Review(source.label, plan)
            } catch (e: Exception) {
                ImportStep.Failed(e.message ?: "Couldn't read that file.")
            }
        }
    }

    when (val s = step) {
        ImportStep.Pick -> AlertDialog(
            onDismissRequest = onClose, title = { Text("Import from") },
            text = {
                Column {
                    // Credential Exchange: Android asks which password manager on the phone to bring things over from.
                    Text("Another app on this phone", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.fillMaxWidth().clickable {
                            val activity = context as? android.app.Activity ?: return@clickable
                            step = ImportStep.Exchanging
                            scope.launch {
                                step = try {
                                    val (from, plan) = com.williamsfyi.warden.exchange.Exchange.importFromAnotherApp(activity)
                                    if (plan.items.isEmpty()) ImportStep.Failed("$from didn't send any items Warden can keep.") else ImportStep.Review(from, plan, fromFile = false)
                                } catch (e: androidx.credentials.providerevents.exception.ImportCredentialsCancellationException) { ImportStep.Pick
                                } catch (e: androidx.credentials.providerevents.exception.ImportCredentialsNoExportOptionException) {
                                    ImportStep.Failed("No other password manager on this phone offers to share. It needs to support Credential Exchange (Android 14 or later, with an up-to-date Google Play services).")
                                } catch (e: Exception) { ImportStep.Failed(e.message ?: "The import didn't go through.") }
                            }
                        }.padding(vertical = 14.dp))
                    Text("Passwords, passkeys, cards and addresses, straight from another password manager (Credential Exchange).",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ImportSource.entries.forEach { src ->
                        Text(src.label, style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.fillMaxWidth().clickable { source = src; step = ImportStep.HowTo(src) }.padding(vertical = 14.dp))
                    }
                }
            },
            confirmButton = {}, dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
        )
        is ImportStep.HowTo -> AlertDialog(
            onDismissRequest = onClose, title = { Text("Import from ${s.source.label}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(s.source.howTo)
                    Text("Then get the file onto this phone and choose it here. Delete the export afterwards: it holds your passwords unencrypted.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(onClick = { open.launch(arrayOf("*/*")) }) { Text("Choose file") } },
            dismissButton = { TextButton(onClick = { step = ImportStep.Pick }) { Text("Back") } },
        )
        ImportStep.Reading -> Busy("Reading the export…")
        ImportStep.Exchanging -> Busy("Waiting for the other app…")
        is ImportStep.Review -> AlertDialog(
            onDismissRequest = onClose, title = { Text("Import ${s.plan.items.size} items?") },
            text = { Text(summary(s.label, s.plan, s.fromFile)) },
            confirmButton = {
                TextButton(onClick = {
                    val plan = s.plan
                    step = ImportStep.Importing(plan.items.size)
                    scope.launch {
                        step = try {
                            val n = warden.importItems(plan.items)
                            android.widget.Toast.makeText(context, "Imported $n items from ${s.label}." + (if (s.fromFile) " You can delete the export file now." else ""), android.widget.Toast.LENGTH_LONG).show()
                            onClose(); return@launch
                        } catch (e: Exception) { ImportStep.Failed(e.message ?: "The import didn't go through.") }
                    }
                }) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
        )
        is ImportStep.Importing -> Busy("Encrypting and saving ${s.count} items…")
        is ImportStep.Failed -> AlertDialog(
            onDismissRequest = onClose, title = { Text("Couldn't import") }, text = { Text(s.message) },
            confirmButton = { TextButton(onClick = { step = ImportStep.HowTo(source) }) { Text("Try another file") } },
            dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
        )
    }
}

@Composable
private fun Busy(text: String) {
    AlertDialog(onDismissRequest = {}, confirmButton = {}, text = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CircularProgressIndicator(Modifier.size(28.dp)); Text(text)
        }
    })
}

private fun summary(label: String, plan: ImportPlan, fromFile: Boolean): String {
    val names = mapOf(ItemType.LOGIN to "logins", ItemType.CARD to "cards", ItemType.IDENTITY to "identities", ItemType.NOTE to "secure notes", ItemType.SSH_KEY to "SSH keys")
    val parts = plan.counts.entries.sortedByDescending { it.value }.map { "${it.value} ${names[it.key]}" }
    val folders = plan.items.mapNotNull { it.folder }.distinct().size
    return buildString {
        append("From $label (${plan.format}): ").append(parts.joinToString(", ")).append('.')
        val passkeys = plan.items.sumOf { it.passkeys.size }
        if (passkeys > 0) append(" With $passkeys passkey${if (passkeys == 1) "" else "s"}.")
        if (folders > 0) append(" They go into $folders folder${if (folders == 1) "" else "s"}.")
        if (plan.skippedDocuments > 0) append("\n\n${plan.skippedDocuments} document${if (plan.skippedDocuments == 1) "" else "s"} (files) can't be brought over; save them from $label first.")
        if (plan.skippedTrashed > 0) append("\n\n${plan.skippedTrashed} item${if (plan.skippedTrashed == 1) " is" else "s are"} in the trash and won't be imported.")
        append("\n\nItems that are already in your vault will be added again.")
    }
}
