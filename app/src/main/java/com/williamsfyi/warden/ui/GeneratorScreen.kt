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
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.text.withStyle
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.foundation.clickable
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
    var minDigits by rememberSaveable { mutableIntStateOf(prefs.getInt("minDigits", 1)) }
    var minSymbols by rememberSaveable { mutableIntStateOf(prefs.getInt("minSymbols", 1)) }
    fun remember(v: String) { if (mode != 2) { warden.addToHistory(v); history = warden.generatorHistory() } }

    LaunchedEffect(mode, length, upper, lower, digits, symbols, avoid, words, separator, capitalize, number, bump, userKind, email, domain, aliasValue, pinLength, minDigits, minSymbols) {
        prefs.edit().putInt("pinLength", pinLength).putInt("minDigits", minDigits).putInt("minSymbols", minSymbols).apply()
        prefs.edit().putInt("userKind", userKind).putString("email", email).putString("domain", domain).apply()
        prefs.edit().putInt("mode", mode).putInt("length", length).putBoolean("upper", upper).putBoolean("lower", lower)
            .putBoolean("digits", digits).putBoolean("symbols", symbols).putBoolean("avoid", avoid).putInt("words", words)
            .putString("sep", separator).putBoolean("cap", capitalize).putBoolean("num", number).apply()
        if (mode == 3) {
            value = Generator.pin(pinLength); bits = Generator.bitsOfPin(pinLength)
        } else if (mode == 0) {
            val o = Generator.PasswordOptions(length, upper, lower, digits, symbols, avoid, minDigits, minSymbols)
            value = Generator.password(o); bits = Generator.bits(o)
        } else if (mode == 2) {
            val list = Words.get(context)
            value = when (userKind) {
                3 -> aliasValue ?: "Tap ↻ to make an alias"
                1 -> if (email.contains('@')) com.williamsfyi.warden.vault.Usernames.plus(email) else "Enter your email below"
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

    if (showHistory) { HistoryScreen(history, warden, onClear = { warden.clearHistory(); history = emptyList() }, onBack = { showHistory = false }); return }

    // The same options, labels and order as Warden for Brave's generator: Password, Passphrase, PIN, Username.
    Scaffold(topBar = {
        TopAppBar(title = { Text("Generator") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(0 to "Password", 1 to "Passphrase", 3 to "PIN", 2 to "Username").forEachIndexed { i, (m, label) ->
                    SegmentedButton(mode == m, { mode = m }, SegmentedButtonDefaults.itemShape(i, 4), icon = {}) { Text(label, maxLines = 1, softWrap = false, fontSize = 13.sp) } // no tick: it would cut Passphrase short
                }
            }
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(colored(value), fontFamily = FontFamily.Monospace, fontSize = 19.sp, lineHeight = 27.sp, modifier = Modifier.weight(1f))
                        IconButton(enabled = !aliasBusy, onClick = { if (mode == 2 && userKind == 3) makeAlias() else bump++ }) {
                            if (aliasBusy) androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.Refresh, "Make another")
                        }
                        IconButton(enabled = !(mode == 2 && (value.endsWith(" below") || value.startsWith("Tap "))), onClick = {
                            SecretClipboard.copy(context, if (mode == 2) "Username" else "Password", value, mode != 2, warden.clearClipboardSeconds)
                            remember(value)
                            android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
                        }) { Icon(Icons.Rounded.ContentCopy, "Copy") }
                    }
                    if (mode != 2) {
                        Spacer(Modifier.padding(4.dp))
                        androidx.compose.material3.LinearProgressIndicator(progress = { (bits / 120.0).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(end = 12.dp))
                        val label = when { bits >= 100 -> "Very strong"; bits >= 75 -> "Strong"; bits >= 50 -> "Fair"; else -> "Weak" }
                        Text("$label · about ${bits.toInt()} bits", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                    }
                    aliasError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            }
            if (onUse != null && mode != 2) Button(onClick = { remember(value); onUse(value) }, modifier = Modifier.fillMaxWidth()) { Text("Use this password") }
            Text("Options", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
            when (mode) {
                0 -> {
                    OptionCard { NumberField("Length", length, 5, 128, "Between 5 and 128. Use 14 characters or more for a strong password.") { length = it } }
                    OptionCard {
                        Text("Include", style = MaterialTheme.typography.titleSmall)
                        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Check("A-Z", upper) { upper = it }; Check("a-z", lower) { lower = it }
                            Check("0-9", digits) { digits = it }; Check("!@#$%^&*", symbols) { symbols = it }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.weight(1f)) { NumberField("Minimum numbers", minDigits, 0, 9) { minDigits = it } }
                            Box(Modifier.weight(1f)) { NumberField("Minimum special", minSymbols, 0, 9) { minSymbols = it } }
                        }
                        Check("Avoid ambiguous characters", avoid) { avoid = it }
                    }
                }
                1 -> OptionCard {
                    NumberField("Number of words", words, 3, 20, "Between 3 and 20. Real words from the EFF's large wordlist (CC BY 3.0).") { words = it }
                    OutlinedTextField(separator, { separator = it.take(3) }, label = { Text("Word separator") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Check("Capitalize", capitalize) { capitalize = it }
                    Check("Include number", number) { number = it }
                }
                3 -> OptionCard { NumberField("Digits", pinLength, 4, 12, "Never an obvious one like 1234, 9876 or 0000.") { pinLength = it } }
                else -> OptionCard {
                    UsernameType(userKind) { userKind = it }
                    when (userKind) {
                        3 -> AliasSettings(alias, website, null, onChange = { alias = it; warden.aliasSettings = it }, onWebsite = { website = it })
                        0 -> { Check("Capitalize", capitalize) { capitalize = it }; Check("Include number", number) { number = it } }
                        1 -> OutlinedTextField(email, { email = it.trim() }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            supportingText = { Text("Makes you+something@example.com, so you can tell who shared your address.") })
                        else -> OutlinedTextField(domain, { domain = it.trim() }, label = { Text("Domain name") }, placeholder = { Text("example.com") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth(), supportingText = { Text("For a domain that delivers every address to you (a catch-all).") })
                    }
                }
            }
            Surface(onClick = { showHistory = true }, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Refresh, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Text("Generator history", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    if (history.isNotEmpty()) Text("${history.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Digits in Warden's cyan and symbols in amber, as on the Brave extension. */
@Composable
private fun colored(v: String): androidx.compose.ui.text.AnnotatedString {
    val digit = MaterialTheme.colorScheme.primary
    val symbol = androidx.compose.ui.graphics.Color(0xFFF9AB00)
    return androidx.compose.ui.text.buildAnnotatedString {
        v.forEach { c ->
            when {
                c.isDigit() -> withStyle(androidx.compose.ui.text.SpanStyle(color = digit)) { append(c) }
                !c.isLetterOrDigit() && c != ' ' -> withStyle(androidx.compose.ui.text.SpanStyle(color = symbol)) { append(c) }
                else -> append(c)
            }
        }
    }
}

@Composable
private fun OptionCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

/** A number box that keeps what you type and only takes it once it's in [min]..[max]. */
@Composable
private fun NumberField(label: String, value: Int, min: Int, max: Int, hint: String? = null, onChange: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(text, { t -> text = t.filter { it.isDigit() }.take(3); text.toIntOrNull()?.takeIf { it in min..max }?.let(onChange) },
        label = { Text(label) }, singleLine = true, isError = text.toIntOrNull()?.let { it !in min..max } ?: true,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
        supportingText = hint?.let { { Text(it) } }, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun Check(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 4.dp)) {
        androidx.compose.material3.Checkbox(checked, onChange)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun UsernameType(kind: Int, onChange: (Int) -> Unit) {
    val kinds = listOf(0 to "Random word", 1 to "Plus addressed email", 2 to "Catch-all email", 3 to "Forwarded email alias")
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedTextField(kinds.first { it.first == kind }.second, {}, readOnly = true, label = { Text("Type") },
            trailingIcon = { Icon(Icons.Rounded.ArrowDropDown, null) }, modifier = Modifier.fillMaxWidth())
        // the field itself doesn't take taps while read-only: a clear layer over it opens the menu
        Box(Modifier.matchParentSize().clickable { open = true })
        androidx.compose.material3.DropdownMenu(open, { open = false }) {
            kinds.forEach { (k, l) -> androidx.compose.material3.DropdownMenuItem(text = { Text(l) }, onClick = { onChange(k); open = false }) }
        }
    }
}

/** Generator history, with a picture while there's nothing in it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryScreen(history: List<Pair<String, Long>>, warden: Warden, onClear: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    androidx.activity.compose.BackHandler(onBack = onBack)
    Scaffold(topBar = {
        TopAppBar(title = { Text("Generator history") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            actions = { if (history.isNotEmpty()) androidx.compose.material3.TextButton(onClick = onClear) { Text("Clear") } })
    }) { pad ->
        if (history.isEmpty()) {
            EmptyState(EmptyArt.HISTORY, "Nothing in your history yet", "Passwords and usernames you copy from the generator show up here, so you can find one again.", Modifier.padding(pad))
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            history.forEach { (v, t) ->
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(colored(v), fontFamily = FontFamily.Monospace)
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
