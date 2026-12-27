/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.ui

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.StickyNote2
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.williamsfyi.warden.Screen
import com.williamsfyi.warden.SecretClipboard
import com.williamsfyi.warden.Warden
import com.williamsfyi.warden.crypto.Totp
import com.williamsfyi.warden.vault.ItemDraft
import com.williamsfyi.warden.vault.ItemType
import com.williamsfyi.warden.vault.Vault
import com.williamsfyi.warden.vault.VaultItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private sealed class Page {
    data object List : Page()
    data class Item(val id: String) : Page()
    data object Settings : Page()
    data class Edit(val draft: ItemDraft, val back: String?) : Page()
    data object Generator : Page()
}

/** The unlocked vault: the list, an item, and Settings. */
@Composable
fun VaultScreens(warden: Warden, s: Screen.Unlocked) {
    var page by remember { mutableStateOf<Page>(Page.List) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("all") }
    BackHandler(enabled = page != Page.List) { page = Page.List }
    when (val p = page) {
        Page.List -> VaultList(warden, s, query, { query = it }, filter, { filter = it }, onOpen = { page = Page.Item(it) },
            onSettings = { page = Page.Settings }, onGenerator = { page = Page.Generator },
            onNew = { type -> page = Page.Edit(ItemDraft(type = type, folderId = filter.removePrefix("folder:").takeIf { filter.startsWith("folder:") && it.isNotEmpty() },
                favorite = filter == "favorites"), null) })
        is Page.Item -> s.vault.item(p.id)?.let { ItemScreen(warden, s.vault, it, onEdit = { page = Page.Edit(ItemDraft.of(it), it.id) }) { page = Page.List } } ?: run { page = Page.List }
        Page.Settings -> SettingsScreen(warden, s) { page = Page.List }
        is Page.Edit -> EditScreen(warden, s.vault, p.draft) { id -> page = if (id != null) Page.Item(id) else Page.List }
        Page.Generator -> GeneratorScreen(warden, onBack = { page = Page.List })
    }
}

private fun matches(item: VaultItem, filter: String): Boolean = when {
    filter == "all" -> true
    filter == "favorites" -> item.favorite
    filter.startsWith("type:") -> item.type.name == filter.removePrefix("type:")
    filter.startsWith("folder:") -> item.folderId == filter.removePrefix("folder:").ifEmpty { null }
    filter.startsWith("org:") -> item.organizationId == filter.removePrefix("org:")
    else -> true
}

private fun search(item: VaultItem, q: String): Boolean {
    if (q.isBlank()) return true
    val t = q.trim().lowercase()
    return item.name.lowercase().contains(t) ||
        item.login?.username?.lowercase()?.contains(t) == true ||
        item.login?.uris?.any { it.uri.lowercase().contains(t) } == true ||
        item.notes?.lowercase()?.contains(t) == true ||
        item.card?.cardholderName?.lowercase()?.contains(t) == true ||
        item.identity?.values?.any { it.second.lowercase().contains(t) } == true
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VaultList(
    warden: Warden, s: Screen.Unlocked, query: String, onQuery: (String) -> Unit, filter: String, onFilter: (String) -> Unit,
    onOpen: (String) -> Unit, onSettings: () -> Unit, onGenerator: () -> Unit, onNew: (ItemType) -> Unit,
) {
    val vault = s.vault
    val shown = remember(vault, query, filter) { vault.items.filter { !it.deleted && matches(it, filter) && search(it, query) } }
    var folderMenu by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            Column(Modifier.background(MaterialTheme.colorScheme.surface).padding(top = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 28.dp)) {
                    TextField(
                        value = query, onValueChange = onQuery, singleLine = true,
                        placeholder = { Text("Search your vault") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Rounded.Clear, "Clear") } },
                        shape = RoundedCornerShape(28.dp),
                        colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onGenerator) { Icon(Icons.Rounded.Password, "Generator") }
                    IconButton(onClick = { warden.lock() }) { Icon(Icons.Rounded.Lock, "Lock") }
                    IconButton(onClick = onSettings) { Icon(Icons.Rounded.Settings, "Settings") }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(filter == "all", { onFilter("all") }, label = { Text("All") })
                    FilterChip(filter == "favorites", { onFilter("favorites") }, label = { Text("Favorites") }, leadingIcon = { Icon(Icons.Rounded.Star, null, Modifier.size(18.dp)) })
                    ItemType.entries.filter { t -> vault.items.any { it.type == t && !it.deleted } }.forEach { t ->
                        FilterChip(filter == "type:${t.name}", { onFilter("type:${t.name}") }, label = { Text(plural(t)) })
                    }
                    if (vault.folders.isNotEmpty() || vault.organizations.isNotEmpty()) Box {
                        val f = vault.folders.firstOrNull { "folder:${it.id}" == filter }?.name ?: vault.organizations.firstOrNull { "org:${it.id}" == filter }?.name
                        FilterChip(f != null, { folderMenu = true }, label = { Text(f ?: "Folders") }, leadingIcon = { Icon(Icons.Rounded.Folder, null, Modifier.size(18.dp)) })
                        DropdownMenu(folderMenu, { folderMenu = false }) {
                            vault.folders.forEach { fo -> DropdownMenuItem(text = { Text(fo.name) }, onClick = { onFilter("folder:${fo.id}"); folderMenu = false }) }
                            DropdownMenuItem(text = { Text("No folder") }, onClick = { onFilter("folder:"); folderMenu = false })
                            vault.organizations.forEach { o -> DropdownMenuItem(text = { Text(o.name) }, onClick = { onFilter("org:${o.id}"); folderMenu = false }) }
                        }
                    }
                }
                s.notice?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 16.dp, vertical = 8.dp))
                }
            }
        },
        floatingActionButton = {
            var menu by remember { mutableStateOf(false) }
            Box {
                ExtendedFloatingActionButton(onClick = { menu = true }, icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("New item") })
                DropdownMenu(menu, { menu = false }) {
                    ItemType.entries.forEach { t ->
                        DropdownMenuItem(text = { Text(t.label) }, leadingIcon = { Icon(typeStyle(t).first, null) }, onClick = { menu = false; onNew(t) })
                    }
                }
            }
        },
    ) { pad ->
        PullToRefreshBox(isRefreshing = s.syncing, onRefresh = { warden.sync() }, modifier = Modifier.fillMaxSize().padding(pad)) {
            if (shown.isEmpty()) {
                Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(if (vault.items.isEmpty()) "Your vault is empty" else "Nothing matches", style = MaterialTheme.typography.titleLarge)
                    if (vault.items.isEmpty()) Text("Add items in your Vaultwarden web vault; they'll show up here after a sync.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                }
            } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(shown, key = { it.id }) { item -> ItemRow(item) { onOpen(item.id) } }
                item(key = "count") {
                    Text("${shown.size} item${if (shown.size == 1) "" else "s"}" + (if (s.lastSync > 0) " · synced ${DateUtils.getRelativeTimeSpanString(s.lastSync)}" else ""),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(16.dp))
                }
            }
        }
    }
}

private fun plural(t: ItemType) = when (t) {
    ItemType.LOGIN -> "Logins"; ItemType.NOTE -> "Notes"; ItemType.CARD -> "Cards"; ItemType.IDENTITY -> "Identities"; ItemType.SSH_KEY -> "SSH keys"
}

private fun typeStyle(t: ItemType): Pair<ImageVector, Color> = when (t) {
    ItemType.LOGIN -> Icons.Rounded.Language to TypeColors.login
    ItemType.CARD -> Icons.Rounded.CreditCard to TypeColors.card
    ItemType.IDENTITY -> Icons.Rounded.Badge to TypeColors.identity
    ItemType.NOTE -> Icons.AutoMirrored.Rounded.StickyNote2 to TypeColors.note
    ItemType.SSH_KEY -> Icons.Rounded.Terminal to TypeColors.ssh
}

@Composable
private fun TypeIcon(t: ItemType, size: Int = 40) {
    val (icon, color) = typeStyle(t)
    Box(Modifier.size(size.dp).background(color.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = color, modifier = Modifier.size((size * 0.5).dp))
    }
}

@Composable
private fun ItemRow(item: VaultItem, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { TypeIcon(item.type) },
        headlineContent = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = item.subtitle?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        trailingContent = if (item.favorite || item.problems > 0) ({
            Row {
                if (item.problems > 0) Icon(Icons.Rounded.Warning, "Couldn't decrypt part of this item", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                if (item.favorite) Icon(Icons.Rounded.Star, "Favorite", tint = TypeColors.note, modifier = Modifier.size(18.dp))
            }
        }) else null,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

// ----- one item -----

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ItemScreen(warden: Warden, vault: Vault, item: VaultItem, onEdit: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var unlocked by remember(item.id) { mutableStateOf(!item.reprompt) }
    var askPassword by remember { mutableStateOf(false) }
    fun copy(label: String, value: String, sensitive: Boolean) {
        if (sensitive && !unlocked) { askPassword = true; return }
        SecretClipboard.copy(context, label, value, sensitive, warden.clearClipboardSeconds)
        android.widget.Toast.makeText(context, "$label copied", android.widget.Toast.LENGTH_SHORT).show()
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            actions = { if (item.canEdit && item.problems == 0) IconButton(onClick = { if (unlocked) onEdit() else askPassword = true }) { Icon(Icons.Rounded.Edit, "Edit") } })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TypeIcon(item.type, 56)
                    Column(Modifier.padding(start = 16.dp).weight(1f)) {
                        Text(item.name, style = MaterialTheme.typography.titleLarge)
                        val where = listOfNotNull(item.type.label, vault.folders.firstOrNull { it.id == item.folderId }?.name,
                            vault.organizations.firstOrNull { it.id == item.organizationId }?.name).joinToString(" · ")
                        Text(where, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (item.favorite) Icon(Icons.Rounded.Star, "Favorite", tint = TypeColors.note)
                }
            }
            if (item.problems > 0) item {
                Text("Part of this item couldn't be decrypted on this phone.", color = MaterialTheme.colorScheme.error)
            }
            item.login?.let { l ->
                item {
                    Section {
                        l.username?.takeIf { it.isNotEmpty() }?.let { FieldRow("Username", it, onCopy = { copy("Username", it, false) }) }
                        l.password?.takeIf { it.isNotEmpty() }?.let { SecretRow("Password", it, unlocked, onReveal = { askPassword = true }, onCopy = { copy("Password", it, true) }) }
                        l.totp?.let { Totp.parse(it) }?.let { spec -> TotpRow(spec) { code -> copy("Verification code", code, true) } }
                        if (l.passkeys > 0) FieldRow("Passkey", if (l.passkeys == 1) "Saved" else "${l.passkeys} saved")
                    }
                }
                if (l.uris.isNotEmpty()) item {
                    Section {
                        l.uris.forEach { u ->
                            FieldRow("Website", u.uri, onCopy = { copy("Website", u.uri, false) }, extra = {
                                IconButton(onClick = {
                                    val target = if ("://" in u.uri) u.uri else "https://${u.uri}"
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
                                }) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open") }
                            })
                        }
                    }
                }
            }
            item.card?.let { c ->
                item {
                    Section {
                        c.cardholderName?.let { FieldRow("Cardholder name", it, onCopy = { copy("Cardholder name", it, false) }) }
                        c.brand?.let { FieldRow("Brand", it) }
                        c.number?.let { SecretRow("Number", it, unlocked, onReveal = { askPassword = true }, onCopy = { copy("Card number", it, true) }) }
                        if (c.expMonth != null || c.expYear != null) FieldRow("Expiration", listOfNotNull(c.expMonth?.padStart(2, '0'), c.expYear).joinToString(" / "))
                        c.code?.let { SecretRow("Security code", it, unlocked, onReveal = { askPassword = true }, onCopy = { copy("Security code", it, true) }) }
                    }
                }
            }
            item.identity?.let { id ->
                if (id.values.isNotEmpty()) item {
                    Section { id.values.forEach { (k, v) -> FieldRow(k, v, onCopy = { copy(k, v, false) }) } }
                }
            }
            item.sshKey?.let { k ->
                item {
                    Section {
                        k.publicKey?.let { FieldRow("Public key", it, mono = true, onCopy = { copy("Public key", it, false) }) }
                        k.fingerprint?.let { FieldRow("Fingerprint", it, mono = true, onCopy = { copy("Fingerprint", it, false) }) }
                        k.privateKey?.let { SecretRow("Private key", it, unlocked, onReveal = { askPassword = true }, onCopy = { copy("Private key", it, true) }, mono = true) }
                    }
                }
            }
            if (item.fields.isNotEmpty()) item {
                Section(title = "Custom fields") {
                    item.fields.forEach { f ->
                        when {
                            f.boolean -> FieldRow(f.name, if (f.value.equals("true", true)) "Yes" else "No")
                            f.hidden -> SecretRow(f.name, f.value, unlocked, onReveal = { askPassword = true }, onCopy = { copy(f.name, f.value, true) })
                            f.linked -> FieldRow(f.name, "Linked field")
                            else -> FieldRow(f.name, f.value, onCopy = { copy(f.name, f.value, false) })
                        }
                    }
                }
            }
            item.notes?.takeIf { it.isNotBlank() }?.let { n ->
                item { Section(title = "Notes") { FieldRow(null, n, onCopy = { copy("Notes", n, item.type == ItemType.NOTE && item.reprompt) }) } }
            }
            if (item.passwordHistory.isNotEmpty()) item {
                var open by remember { mutableStateOf(false) }
                Section(title = "Password history (${item.passwordHistory.size})") {
                    if (!open) TextButton(onClick = { if (unlocked) open = true else askPassword = true }) { Text("Show") }
                    else item.passwordHistory.forEach { h -> FieldRow(h.lastUsedDate?.take(10) ?: "Earlier", h.password, mono = true, onCopy = { copy("Password", h.password, true) }) }
                }
            }
            item {
                Text(listOfNotNull(item.revisionDate?.let { "Updated ${it.take(10)}" }, item.creationDate?.let { "created ${it.take(10)}" },
                    if (item.attachments > 0) "${item.attachments} attachment${if (item.attachments == 1) "" else "s"} (open them in the web vault)" else null).joinToString(", "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (askPassword) RepromptDialog(warden, onDone = { ok -> askPassword = false; if (ok) unlocked = true })
}

@Composable
private fun Section(title: String? = null, content: @Composable () -> Unit) {
    Column {
        if (title != null) Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(vertical = 4.dp)) { content() }
        }
    }
}

@Composable
private fun FieldRow(label: String?, value: String, mono: Boolean = false, onCopy: (() -> Unit)? = null, extra: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)) {
        Column(Modifier.weight(1f)) {
            if (label != null) Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyLarge.let { if (mono) it.copy(fontFamily = FontFamily.Monospace, fontSize = 14.sp) else it })
        }
        extra?.invoke()
        if (onCopy != null) IconButton(onClick = onCopy) { Icon(Icons.Rounded.ContentCopy, "Copy") }
    }
}

@Composable
private fun SecretRow(label: String, value: String, unlocked: Boolean, onReveal: () -> Unit, onCopy: () -> Unit, mono: Boolean = true) {
    var show by remember { mutableStateOf(false) }
    FieldRow(label, if (show && unlocked) value else "••••••••", mono = mono && show, onCopy = onCopy, extra = {
        IconButton(onClick = { if (!unlocked) onReveal() else show = !show }) {
            Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (show) "Hide" else "Show")
        }
    })
}

@Composable
private fun TotpRow(spec: Totp.Spec, onCopy: (String) -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(spec) { while (true) { now = System.currentTimeMillis(); delay(500) } }
    val code = Totp.code(spec, now)
    val shown = if (spec.steam || code.code.length < 6) code.code else code.code.chunked(3).joinToString(" ")
    FieldRow("Verification code", shown, mono = true, onCopy = { onCopy(code.code) }, extra = {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(40.dp)) {
            CircularProgressIndicator(progress = { code.secondsLeft / code.period.toFloat() }, modifier = Modifier.size(28.dp), strokeWidth = 3.dp,
                color = if (code.secondsLeft <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            Text("${code.secondsLeft}", style = MaterialTheme.typography.labelSmall)
        }
    })
}

@Composable
private fun RepromptDialog(warden: Warden, onDone: (Boolean) -> Unit) {
    var pw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { onDone(false) },
        icon = { Icon(Icons.Rounded.Key, null) },
        title = { Text("Master password") },
        text = {
            Column {
                Text("This item asks for your master password before showing or copying it.")
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(pw, { pw = it }, singleLine = true, label = { Text("Master password") }, isError = error != null,
                    supportingText = error?.let { { Text(it) } }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch { val ok = warden.checkPassword(pw); busy = false; if (ok) onDone(true) else error = "Wrong master password" }
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = { onDone(false) }) { Text("Cancel") } },
    )
}

// ----- settings -----

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(warden: Warden, s: Screen.Unlocked, onBack: () -> Unit) {
    var lock by remember { mutableStateOf(warden.lockMinutes) }
    var clip by remember { mutableStateOf(warden.clearClipboardSeconds) }
    var lockPicker by remember { mutableStateOf(false) }
    var clipPicker by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val account = warden.account
    val bioAvailable = remember { com.williamsfyi.warden.Biometric.available(context) }
    var bio by remember { mutableStateOf(warden.biometricEnabled) }
    var autofillOn by remember { mutableStateOf(Integrations.autofillEnabled(context)) }
    LifecycleResumeEffect(Unit) { autofillOn = Integrations.autofillEnabled(context); onPauseOrDispose { } }
    val activity = context as? androidx.fragment.app.FragmentActivity
    fun enableBio() { if (activity != null) BiometricPrompts.enable(activity, warden) { bio = it } }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Section(title = "Account") {
                FieldRow("Signed in as", account?.first ?: "")
                FieldRow("Server", account?.second ?: "")
                SettingRow("Sync now", if (s.syncing) "Syncing…" else if (s.lastSync > 0) "Last synced ${DateUtils.getRelativeTimeSpanString(s.lastSync)}" else "Not synced yet", Icons.Rounded.Sync) { warden.sync() }
            }
            Section(title = "Security") {
                SettingRow("Lock after", lockLabel(lock), Icons.Rounded.Lock) { lockPicker = true }
                SettingRow("Clear copied passwords after", clipLabel(clip), Icons.Rounded.ContentCopy) { clipPicker = true }
                if (bioAvailable) Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SettingRow("Unlock with biometrics", if (bio) "Fingerprint or face, instead of your master password" else "Off", Icons.Rounded.Fingerprint) {
                        if (bio) { warden.disableBiometric(); bio = false } else enableBio()
                    } }
                    Switch(bio, { on -> if (on) enableBio() else { warden.disableBiometric(); bio = false } }, Modifier.padding(end = 16.dp))
                }
                SettingRow("Lock now", "Wipes your keys from memory", Icons.Rounded.Lock) { warden.lock() }
            }
            Section(title = "Filling in") {
                SettingRow("Autofill", if (autofillOn) "Warden fills in passwords in apps and browsers" else "Off. Tap to choose Warden as your autofill service",
                    Icons.Rounded.AutoAwesome) { Integrations.openAutofillSettings(context) }
                if (android.os.Build.VERSION.SDK_INT >= 34) SettingRow("Passkeys and passwords",
                    "Turn Warden on under Passwords, passkeys & accounts", Icons.Rounded.Key) { Integrations.openCredentialSettings(context) }
            }
            Section(title = "About") {
                FieldRow("Warden", "Version ${warden.appVersion}")
                SettingRow("Source code", "github.com/supchris86/warden (GPL-3.0)", Icons.AutoMirrored.Rounded.OpenInNew) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/supchris86/warden"))) }
                }
                Text("Warden is an independent app for Vaultwarden servers. It isn't made by or affiliated with Bitwarden or the Vaultwarden project.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            }
            TextButton(onClick = { confirmSignOut = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Sign out", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (lockPicker) Picker("Lock after", listOf(0, 1, 5, 15, 60, -1), lock, ::lockLabel, onPick = { lock = it; warden.lockMinutes = it; lockPicker = false }, onDismiss = { lockPicker = false })
    if (clipPicker) Picker("Clear copied passwords after", listOf(30, 60, 120, 0), clip, ::clipLabel, onPick = { clip = it; warden.clearClipboardSeconds = it; clipPicker = false }, onDismiss = { clipPicker = false })
    if (confirmSignOut) ConfirmDialog("Sign out of Warden?", "Your vault stays on your server. Warden removes its copy from this phone.", "Sign out",
        onConfirm = { confirmSignOut = false; warden.signOut() }, onDismiss = { confirmSignOut = false })
}

private fun lockLabel(m: Int) = when (m) { 0 -> "Immediately"; -1 -> "When Warden closes"; 1 -> "1 minute"; 60 -> "1 hour"; else -> "$m minutes" }
private fun clipLabel(s: Int) = when (s) { 0 -> "Never"; 60 -> "1 minute"; 120 -> "2 minutes"; else -> "$s seconds" }

@Composable
private fun SettingRow(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { Icon(icon, null) },
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun Picker(title: String, options: List<Int>, current: Int, label: (Int) -> String, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            Column {
                options.forEach { o ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { onPick(o) }.padding(vertical = 4.dp)) {
                        RadioButton(o == current, { onPick(o) })
                        Spacer(Modifier.width(8.dp))
                        Text(label(o))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Suppress("unused")
private val divider: @Composable () -> Unit = { HorizontalDivider() }

/** "Enter your master password" for items that ask for it (also used by autofill). */
@Composable
fun MasterPasswordDialog(onDone: (Boolean) -> Unit) {
    val warden = (LocalContext.current.applicationContext as com.williamsfyi.warden.WardenApp).warden
    RepromptDialog(warden, onDone)
}
