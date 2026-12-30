/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.sp
import com.williamsfyi.warden.SecretClipboard
import com.williamsfyi.warden.Warden
import com.williamsfyi.warden.vault.Generator

/** The EFF large wordlist (7,776 words) for passphrases, read once. */
object Words {
    @Volatile private var cache: List<String>? = null
    fun get(context: Context): List<String> = cache ?: context.assets.open("eff_large_wordlist.txt").bufferedReader().readLines()
        .map { it.trim() }.filter { it.isNotEmpty() }.also { cache = it }
}

/**
 * The password generator. With [onUse] (from the editor) it has a "Use password" button; on its own it copies.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GeneratorScreen(warden: Warden, onBack: () -> Unit, onUse: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("generator", Context.MODE_PRIVATE) }
    var mode by rememberSaveable { mutableIntStateOf(prefs.getInt("mode", 0)) }
    var length by rememberSaveable { mutableIntStateOf(prefs.getInt("length", 20)) }
    var upper by rememberSaveable { mutableStateOf(prefs.getBoolean("upper", true)) }
    var lower by rememberSaveable { mutableStateOf(prefs.getBoolean("lower", true)) }
    var digits by rememberSaveable { mutableStateOf(prefs.getBoolean("digits", true)) }
    var symbols by rememberSaveable { mutableStateOf(prefs.getBoolean("symbols", true)) }
    var avoid by rememberSaveable { mutableStateOf(prefs.getBoolean("avoid", true)) }
    var words by rememberSaveable { mutableIntStateOf(prefs.getInt("words", 5)) }
    var separator by rememberSaveable { mutableStateOf(prefs.getString("sep", "-") ?: "-") }
    var capitalize by rememberSaveable { mutableStateOf(prefs.getBoolean("cap", true)) }
    var number by rememberSaveable { mutableStateOf(prefs.getBoolean("num", true)) }
    var pinLength by rememberSaveable { mutableIntStateOf(prefs.getInt("pinLength", 6)) }
    var value by remember { mutableStateOf("") }
    var bits by remember { mutableStateOf(0.0) }
    var bump by remember { mutableIntStateOf(0) }
    var userKind by rememberSaveable { mutableIntStateOf(prefs.getInt("userKind", 0)) }
    var email by rememberSaveable { mutableStateOf(prefs.getString("email", warden.account?.first ?: "") ?: "") }
    var domain by rememberSaveable { mutableStateOf(prefs.getString("domain", "") ?: "") }
    var history by remember { mutableStateOf(warden.generatorHistory()) }
    var alias by remember { mutableStateOf(warden.aliasSettings) }
    var aliasValue by remember { mutableStateOf<String?>(null) }
    var aliasBusy by remember { mutableStateOf(false) }
    var aliasError by remember { mutableStateOf<String?>(null) }
    var website by rememberSaveable { mutableStateOf("") }
    val aliasScope = androidx.compose.runtime.rememberCoroutineScope()
    fun makeAlias() {
        warden.aliasSettings = alias
        aliasBusy = true; aliasError = null
        aliasScope.launch {
            try { aliasValue = warden.createAlias(website.trim().ifEmpty { null }) } catch (e: Exception) { aliasError = e.message }
            finally { aliasBusy = false }
        }
    }
    var showHistory by remember { mutableStateOf(false) }
    fun remember(v: String) { if (mode != 2) { warden.addToHistory(v); history = warden.generatorHistory() } }

    LaunchedEffect(mode, length, upper, lower, digits, symbols, avoid, words, separator, capitalize, number, bump, userKind, email, domain, aliasValue, pinLength) {
        prefs.edit().putInt("pinLength", pinLength).apply()
        prefs.edit().putInt("userKind", userKind).putString("email", email).putString("domain", domain).apply()
        prefs.edit().putInt("mode", mode).putInt("length", length).putBoolean("upper", upper).putBoolean("lower", lower)
            .putBoolean("digits", digits).putBoolean("symbols", symbols).putBoolean("avoid", avoid).putInt("words", words)
            .putString("sep", separator).putBoolean("cap", capitalize).putBoolean("num", number).apply()
        if (mode == 3) {
            value = Generator.pin(pinLength); bits = Generator.bitsOfPin(pinLength)
        } else if (mode == 0) {
            val o = Generator.PasswordOptions(length, upper, lower, digits, symbols, avoid)
            value = Generator.password(o); bits = Generator.bits(o)
        } else if (mode == 2) {
            val list = Words.get(context)
            value = when (userKind) {
                3 -> aliasValue ?: "Tap Create alias"
                1 -> com.williamsfyi.warden.vault.Usernames.plus(email)
                2 -> if (domain.isBlank()) "Enter your domain below" else com.williamsfyi.warden.vault.Usernames.catchAll(domain)
                else -> com.williamsfyi.warden.vault.Usernames.word(list, capitalize, number)
            }
            bits = 0.0
        } else {
            val list = Words.get(context)
            val o = Generator.PassphraseOptions(words, separator, capitalize, number)
            value = Generator.passphrase(o, list); bits = Generator.bits(o, list.size)
        }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Generator") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp)) {
                    Text(value, fontFamily = FontFamily.Monospace, fontSize = 20.sp, lineHeight = 28.sp)
                    Spacer(Modifier.padding(4.dp))
                    val label = when { bits >= 100 -> "Very strong"; bits >= 75 -> "Strong"; bits >= 50 -> "Fair"; else -> "Weak" }
                    if (mode != 2) Text("$label, about ${bits.toInt()} bits", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (mode == 2 && userKind == 3) Button(onClick = { makeAlias() }, enabled = !aliasBusy) {
                    if (aliasBusy) androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.Refresh, null)
                    Spacer(Modifier.width(8.dp)); Text(if (aliasValue == null) "Create alias" else "Another")
                }
                else OutlinedButton(onClick = { bump++ }) { Icon(Icons.Rounded.Refresh, null); Spacer(Modifier.width(8.dp)); Text("New") }
                OutlinedButton(enabled = !(mode == 2 && userKind == 3 && aliasValue == null), onClick = {
                    SecretClipboard.copy(context, if (mode == 2) "Username" else "Password", value, mode != 2, warden.clearClipboardSeconds)
                    remember(value)
                    android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
                }) { Icon(Icons.Rounded.ContentCopy, null); Spacer(Modifier.width(8.dp)); Text("Copy") }
                if (onUse != null && mode != 2) Button(onClick = { remember(value); onUse(value) }) { Text("Use") }
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(mode == 0, { mode = 0 }, SegmentedButtonDefaults.itemShape(0, 4)) { Text("Password") }
                SegmentedButton(mode == 1, { mode = 1 }, SegmentedButtonDefaults.itemShape(1, 4)) { Text("Memorable", maxLines = 1) }
                SegmentedButton(mode == 3, { mode = 3 }, SegmentedButtonDefaults.itemShape(2, 4)) { Text("PIN") }
                SegmentedButton(mode == 2, { mode = 2 }, SegmentedButtonDefaults.itemShape(3, 4)) { Text("Username", maxLines = 1) }
            }
            if (mode == 3) {
                Text("Digits: $pinLength", style = MaterialTheme.typography.titleSmall)
                Slider(value = pinLength.toFloat(), onValueChange = { pinLength = it.toInt() }, valueRange = 4f..12f, steps = 7)
                Text("For phones, cards, alarms and door codes. Ones anyone would try first, like 1234 or 0000, are never made.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (mode == 0) {
                Text("Length: $length", style = MaterialTheme.typography.titleSmall)
                Slider(value = length.toFloat(), onValueChange = { length = it.toInt() }, valueRange = 8f..64f)
                Toggle("A-Z", upper) { upper = it }
                Toggle("a-z", lower) { lower = it }
                Toggle("0-9", digits) { digits = it }
                Toggle("!@#$%^&*", symbols) { symbols = it }
                Toggle("Avoid look-alikes (I, l, 1, O, 0)", avoid) { avoid = it }
            } else if (mode == 2) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(userKind == 0, { userKind = 0 }, SegmentedButtonDefaults.itemShape(0, 4)) { Text("Word") }
                    SegmentedButton(userKind == 1, { userKind = 1 }, SegmentedButtonDefaults.itemShape(1, 4)) { Text("Plus") }
                    SegmentedButton(userKind == 2, { userKind = 2 }, SegmentedButtonDefaults.itemShape(2, 4)) { Text("Catch-all") }
                    SegmentedButton(userKind == 3, { userKind = 3 }, SegmentedButtonDefaults.itemShape(3, 4)) { Text("Alias") }
                }
                when (userKind) {
                    3 -> AliasSettings(alias, website, aliasError, onChange = { alias = it; warden.aliasSettings = it }, onWebsite = { website = it })
                    0 -> { Toggle("Capitalize", capitalize) { capitalize = it }; Toggle("Include a number", number) { number = it } }
                    1 -> {
                        OutlinedTextField(email, { email = it.trim() }, label = { Text("Your email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Text("Makes you+something@example.com. Most email services deliver it to you, and you can tell who shared your address.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    else -> {
                        OutlinedTextField(domain, { domain = it.trim() }, label = { Text("Your domain") }, placeholder = { Text("example.com") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Text("For a domain that delivers every address to you (a catch-all).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                Text("Words: $words", style = MaterialTheme.typography.titleSmall)
                Slider(value = words.toFloat(), onValueChange = { words = it.toInt() }, valueRange = 3f..10f)
                OutlinedTextField(separator, { separator = it.take(3) }, label = { Text("Separator") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Toggle("Capitalize", capitalize) { capitalize = it }
                Toggle("Include a number", number) { number = it }
                Text("Real words you can say and remember, from the EFF's large wordlist (CC BY 3.0). Four or more make a strong password.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (history.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("History (${history.size})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    androidx.compose.material3.TextButton(onClick = { showHistory = !showHistory }) { Text(if (showHistory) "Hide" else "Show") }
                    if (showHistory) androidx.compose.material3.TextButton(onClick = { warden.clearHistory(); history = emptyList() }) { Text("Clear") }
                }
                if (showHistory) history.forEach { (v, t) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(v, fontFamily = FontFamily.Monospace)
                            Text(android.text.format.DateUtils.getRelativeTimeSpanString(t).toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { SecretClipboard.copy(context, "Password", v, true, warden.clearClipboardSeconds) }) { Icon(Icons.Rounded.ContentCopy, "Copy") }
                    }
                }
            }
        }
    }
}

/** The alias service, its key and (for some) a domain or your own server. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AliasSettings(s: com.williamsfyi.warden.vault.EmailAliases.Settings, website: String, error: String?,
                          onChange: (com.williamsfyi.warden.vault.EmailAliases.Settings) -> Unit, onWebsite: (String) -> Unit) {
    var showKey by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.williamsfyi.warden.vault.EmailAliases.Service.entries.forEach { svc ->
            androidx.compose.material3.FilterChip(s.service == svc, { if (s.service != svc) onChange(s.copy(service = svc, apiKey = "", domain = "", server = "")) }, label = { Text(svc.label) })
        }
    }
    OutlinedTextField(s.apiKey, { onChange(s.copy(apiKey = it.trim())) }, label = { Text(s.service.keyLabel) }, singleLine = true,
        visualTransformation = if (showKey) androidx.compose.ui.text.input.VisualTransformation.None else androidx.compose.ui.text.input.PasswordVisualTransformation(),
        trailingIcon = { androidx.compose.material3.TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Hide" else "Show") } },
        supportingText = { Text(s.service.keyHelp) }, modifier = Modifier.fillMaxWidth())
    if (s.service.needsDomain) OutlinedTextField(s.domain, { onChange(s.copy(domain = it.trim())) }, label = { Text("Alias domain") },
        placeholder = { Text(if (s.service == com.williamsfyi.warden.vault.EmailAliases.Service.ADDY) "anonaddy.me or your own" else "example.com") },
        singleLine = true, modifier = Modifier.fillMaxWidth())
    s.service.customServer?.let { def ->
        OutlinedTextField(s.server, { onChange(s.copy(server = it.trim())) }, label = { Text("Server (if you host your own)") }, placeholder = { Text(def) },
            singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    OutlinedTextField(website, onWebsite, label = { Text("Website it's for (optional)") }, placeholder = { Text("example.com") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Text("Each tap makes a real address at ${s.service.label} that forwards to you. Your key goes only to ${s.service.label}, and is kept sealed on this phone.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked, onChange)
    }
}
