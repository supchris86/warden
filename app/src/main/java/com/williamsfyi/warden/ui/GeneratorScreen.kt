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
    var value by remember { mutableStateOf("") }
    var bits by remember { mutableStateOf(0.0) }
    var bump by remember { mutableIntStateOf(0) }

    LaunchedEffect(mode, length, upper, lower, digits, symbols, avoid, words, separator, capitalize, number, bump) {
        prefs.edit().putInt("mode", mode).putInt("length", length).putBoolean("upper", upper).putBoolean("lower", lower)
            .putBoolean("digits", digits).putBoolean("symbols", symbols).putBoolean("avoid", avoid).putInt("words", words)
            .putString("sep", separator).putBoolean("cap", capitalize).putBoolean("num", number).apply()
        if (mode == 0) {
            val o = Generator.PasswordOptions(length, upper, lower, digits, symbols, avoid)
            value = Generator.password(o); bits = Generator.bits(o)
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
                    Text("$label, about ${bits.toInt()} bits", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { bump++ }) { Icon(Icons.Rounded.Refresh, null); Spacer(Modifier.width(8.dp)); Text("New") }
                OutlinedButton(onClick = {
                    SecretClipboard.copy(context, "Password", value, true, warden.clearClipboardSeconds)
                    android.widget.Toast.makeText(context, "Password copied", android.widget.Toast.LENGTH_SHORT).show()
                }) { Icon(Icons.Rounded.ContentCopy, null); Spacer(Modifier.width(8.dp)); Text("Copy") }
                if (onUse != null) Button(onClick = { onUse(value) }) { Text("Use") }
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(mode == 0, { mode = 0 }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Password") }
                SegmentedButton(mode == 1, { mode = 1 }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Passphrase") }
            }
            if (mode == 0) {
                Text("Length: $length", style = MaterialTheme.typography.titleSmall)
                Slider(value = length.toFloat(), onValueChange = { length = it.toInt() }, valueRange = 8f..64f)
                Toggle("A-Z", upper) { upper = it }
                Toggle("a-z", lower) { lower = it }
                Toggle("0-9", digits) { digits = it }
                Toggle("!@#$%^&*", symbols) { symbols = it }
                Toggle("Avoid look-alikes (I, l, 1, O, 0)", avoid) { avoid = it }
            } else {
                Text("Words: $words", style = MaterialTheme.typography.titleSmall)
                Slider(value = words.toFloat(), onValueChange = { words = it.toInt() }, valueRange = 3f..10f)
                OutlinedTextField(separator, { separator = it.take(3) }, label = { Text("Separator") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Toggle("Capitalize", capitalize) { capitalize = it }
                Toggle("Include a number", number) { number = it }
                Text("Words from the EFF's large wordlist (CC BY 3.0).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked, onChange)
    }
}
