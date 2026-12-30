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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.StickyNote2
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.CurrencyBitcoin
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.TouchApp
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pin
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Business
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.FileCopy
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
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

sealed class Page {
    data object List : Page()
    data class Item(val id: String) : Page()
    data object Settings : Page()
    data class Edit(val draft: ItemDraft, val back: String?) : Page()
    data object Generator : Page()
    data object Sends : Page()
    data object Health : Page()
    data object Folders : Page()
    data class Browse(val filter: String, val search: Boolean = false) : Page()
    data object Approvals : Page()
}

/** The unlocked vault: the list, an item, and Settings. */
@Composable
fun VaultScreens(warden: Warden, s: Screen.Unlocked, startPage: Page = Page.List) {
    var page by remember { mutableStateOf(startPage) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf((startPage as? Page.Browse)?.filter ?: "all") }
    // Where Back goes from an item or editor: the list it was opened from, else Home.
    var listPage by remember { mutableStateOf<Page>(Page.List) }
    BackHandler(enabled = page != Page.List) { page = if (page is Page.Item || page is Page.Edit) listPage else Page.List }
    fun open(id: String) { warden.markUsed(id); page = Page.Item(id) }
    // A sign-in notification was tapped: show the requests.
    val showApprovals by warden.showApprovals.collectAsState()
    LaunchedEffect(showApprovals) { if (showApprovals) { page = Page.Approvals; warden.showApprovals.value = false } }
    val showHealth by warden.showHealth.collectAsState()
    LaunchedEffect(showHealth) { if (showHealth) { page = Page.Health; warden.showHealth.value = false } }
    val quick by warden.quickTarget.collectAsState()
    LaunchedEffect(quick) {
        when (quick) {
            "search" -> { filter = "all"; query = ""; page = Page.Browse("all", search = true) }
            "new" -> page = Page.Edit(ItemDraft(type = ItemType.LOGIN), null)
            "generator" -> page = Page.Generator
        }
        if (quick != null) warden.quickTarget.value = null
    }
    when (val p = page) {
        Page.List -> { listPage = Page.List; HomeScreen(warden, s, onOpen = ::open, onBrowse = { f -> filter = f; query = ""; page = Page.Browse(f) },
            onPage = { page = it }, onSearch = { filter = "all"; query = ""; page = Page.Browse("all", true) },
            onNew = { d -> page = Page.Edit(d, null) }) }
        is Page.Browse -> { listPage = p; VaultList(warden, s, query, { query = it }, filter, { filter = it }, onOpen = ::open, onBack = { page = Page.List }, autoFocus = p.search,
            onSettings = { page = Page.Settings }, onGenerator = { page = Page.Generator }, onPage = { page = it },
            onNew = { d -> page = Page.Edit(d.copy(folderId = filter.removePrefix("folder:").takeIf { filter.startsWith("folder:") && it.isNotEmpty() },
                favorite = filter == "favorites"), null) }) }
        is Page.Item -> s.vault.item(p.id)?.let { ItemScreen(warden, s.vault, it, onEdit = { page = Page.Edit(ItemDraft.of(it), it.id) }) { page = listPage } } ?: run { page = listPage }
        Page.Settings -> SettingsScreen(warden, s, onApprovals = { page = Page.Approvals }) { page = Page.List }
        is Page.Edit -> EditScreen(warden, s.vault, p.draft) { id -> page = if (id != null) Page.Item(id) else Page.List }
        Page.Generator -> GeneratorScreen(warden, onBack = { page = Page.List })
        Page.Sends -> SendsScreen(warden, s.vault) { page = Page.List }
        Page.Health -> HealthScreen(warden, s.vault, onOpen = { page = Page.Item(it) }) { page = Page.List }
        Page.Folders -> FoldersScreen(warden, s.vault) { page = Page.List }
        Page.Approvals -> ApprovalsScreen(warden) { page = Page.List }
    }
}

/** The trash shows deleted items (archived or not), the archive shows archived ones, every other list active ones. */
private fun inView(item: VaultItem, filter: String): Boolean = when (filter) {
    "trash" -> item.deleted
    "archive" -> item.archived && !item.deleted
    else -> item.active
}

private fun matches(item: VaultItem, filter: String): Boolean = when {
    filter == "all" -> true
    filter == "favorites" -> item.favorite
    filter.startsWith("type:") -> item.type.name == filter.removePrefix("type:")
    filter.startsWith("folder:") -> item.folderId == filter.removePrefix("folder:").ifEmpty { null }
    filter.startsWith("org:") -> item.organizationId == filter.removePrefix("org:")
    filter.startsWith("col:") -> filter.removePrefix("col:") in item.collectionIds
    filter == "codes" -> item.login?.totp?.let { Totp.parse(it) } != null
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
    onOpen: (String) -> Unit, onSettings: () -> Unit, onGenerator: () -> Unit, onNew: (ItemDraft) -> Unit, onPage: (Page) -> Unit,
    onBack: () -> Unit, autoFocus: Boolean = false,
) {
    val vault = s.vault
    val shown = remember(vault, query, filter) { vault.items.filter { inView(it, filter) && matches(it, filter) && search(it, query) } }
    var folderMenu by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            Column(Modifier.background(MaterialTheme.colorScheme.surface).statusBarsPadding()) {
                // A slim search pill with the generator and a menu beside it.
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, end = 0.dp, top = 6.dp)) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back to Vault") }
                    SearchPill(query, onQuery, when (filter) { "trash" -> "Search the trash"; "archive" -> "Search the archive"; else -> "Search ${vault.items.count { it.active }} items" }, Modifier.weight(1f), autoFocus)
                    IconButton(onClick = onGenerator) { Icon(Icons.Rounded.Password, "Generator") }
                    Box {
                        IconButton(onClick = { more = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                        DropdownMenu(more, { more = false }) {
                            DropdownMenuItem(text = { Text("Verification codes") }, leadingIcon = { Icon(Icons.Rounded.Timer, null) }, onClick = { more = false; onFilter("codes") })
                            DropdownMenuItem(text = { Text("Send") }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Send, null) }, onClick = { more = false; onPage(Page.Sends) })
                            DropdownMenuItem(text = { Text("Watchtower") }, leadingIcon = { Icon(Icons.Rounded.HealthAndSafety, null) }, onClick = { more = false; onPage(Page.Health) })
                            DropdownMenuItem(text = { Text("Folders") }, leadingIcon = { Icon(Icons.Rounded.Folder, null) }, onClick = { more = false; onPage(Page.Folders) })
                            DropdownMenuItem(text = { Text("Archive") }, leadingIcon = { Icon(Icons.Rounded.Archive, null) }, onClick = { more = false; onFilter("archive") })
                            DropdownMenuItem(text = { Text("Trash") }, leadingIcon = { Icon(Icons.Rounded.Delete, null) }, onClick = { more = false; onFilter("trash") })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Lock") }, leadingIcon = { Icon(Icons.Rounded.Lock, null) }, onClick = { more = false; warden.lock() })
                            DropdownMenuItem(text = { Text("Settings") }, leadingIcon = { Icon(Icons.Rounded.Settings, null) }, onClick = { more = false; onSettings() })
                        }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallChip("All", filter == "all") { onFilter("all") }
                    if (filter == "codes") SmallChip("Verification codes", true) { onFilter("all") }
                    if (filter == "trash") SmallChip("Trash", true) { onFilter("all") }
                    if (filter == "archive") SmallChip("Archive", true) { onFilter("all") }
                    SmallChip("Favorites", filter == "favorites") { onFilter("favorites") }
                    ItemType.entries.filter { t -> vault.items.any { it.type == t && it.active } }.forEach { t ->
                        SmallChip(plural(t), filter == "type:${t.name}") { onFilter("type:${t.name}") }
                    }
                    if (vault.folders.isNotEmpty() || vault.organizations.isNotEmpty() || vault.collections.isNotEmpty()) Box {
                        val f = vault.folders.firstOrNull { "folder:${it.id}" == filter }?.name ?: vault.organizations.firstOrNull { "org:${it.id}" == filter }?.name
                            ?: vault.collections.firstOrNull { "col:${it.id}" == filter }?.name
                        SmallChip(f ?: "Folders", f != null) { folderMenu = true }
                        DropdownMenu(folderMenu, { folderMenu = false }) {
                            vault.folders.forEach { fo -> DropdownMenuItem(text = { Text(fo.name) }, leadingIcon = { Icon(Icons.Rounded.Folder, null) }, onClick = { onFilter("folder:${fo.id}"); folderMenu = false }) }
                            DropdownMenuItem(text = { Text("No folder") }, onClick = { onFilter("folder:"); folderMenu = false })
                            vault.organizations.forEach { o -> DropdownMenuItem(text = { Text(o.name) }, leadingIcon = { Icon(Icons.Rounded.Business, null) }, onClick = { onFilter("org:${o.id}"); folderMenu = false }) }
                            vault.collections.forEach { c -> DropdownMenuItem(text = { Text(c.name) }, leadingIcon = { Icon(Icons.Rounded.FolderShared, null) }, onClick = { onFilter("col:${c.id}"); folderMenu = false }) }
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
                ExtendedFloatingActionButton(onClick = { menu = true }, shape = RoundedCornerShape(28.dp),
                    containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                    icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("New item", fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) })
                DropdownMenu(menu, { menu = false }) {
                    NewItemMenuItems { d -> menu = false; onNew(d) }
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
                if (filter == "archive") item(key = "archivenote") {
                    Text("Archived items stay in your vault and in Watchtower, but don't show up in lists, search or autofill. Open one to put it back.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp, 8.dp))
                }
                if (filter == "trash") item(key = "trashnote") {
                    Text("Items in the trash are deleted for good after 30 days. Open one to restore it.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp, 8.dp))
                }
                itemsIndexed(shown, key = { _, it -> it.id }) { i, item ->
                    val top = if (i == 0) 20.dp else 0.dp; val bottom = if (i == shown.lastIndex) 20.dp else 0.dp
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(top, top, bottom, bottom),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = if (i == 0) 8.dp else 0.dp)) {
                        Column {
                            if (filter == "codes") CodeRow(warden, item) { onOpen(item.id) }
                            else ItemRow(item, if (warden.showIcons) warden.serverUrl else null) { onOpen(item.id) }
                            if (i != shown.lastIndex) HorizontalDivider(Modifier.padding(start = 72.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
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

fun typeStyleOf(t: ItemType): Pair<ImageVector, Color> = typeStyle(t)

/** An item's icon and colour: its template's (Wi-Fi, bank account…) when it has one, else its type's. */
fun itemStyleOf(item: VaultItem): Pair<ImageVector, Color> = com.williamsfyi.warden.vault.Templates.of(item)?.let { templateStyle(it.id) } ?: typeStyle(item.type)

fun templateStyle(id: String): Pair<ImageVector, Color> = when (id) {
    "wifi" -> Icons.Rounded.Wifi to Color(0xFF1E88E5)
    "bank" -> Icons.Rounded.AccountBalance to Color(0xFF2E7D32)
    "passport" -> Icons.Rounded.Public to Color(0xFF6A1B9A)
    "license" -> Icons.Rounded.DirectionsCar to Color(0xFFC62828)
    "software" -> Icons.Rounded.VpnKey to Color(0xFF00838F)
    "server" -> Icons.Rounded.Dns to Color(0xFF455A64)
    "crypto" -> Icons.Rounded.CurrencyBitcoin to Color(0xFFF9A825)
    else -> Icons.Rounded.Description to Color(0xFF757575)
}

/** The New item menu: the five basic types, then the ready-made ones. */
@Composable
fun NewItemMenuItems(onPick: (ItemDraft) -> Unit) {
    ItemType.entries.forEach { t -> DropdownMenuItem(text = { Text(t.label) }, leadingIcon = { Icon(typeStyle(t).first, null) }, onClick = { onPick(ItemDraft(type = t)) }) }
    androidx.compose.material3.HorizontalDivider()
    com.williamsfyi.warden.vault.Templates.all.forEach { t ->
        DropdownMenuItem(text = { Text(t.label) }, leadingIcon = { Icon(templateStyle(t.id).first, null) }, onClick = { onPick(t.draft()) })
    }
}

private fun typeStyle(t: ItemType): Pair<ImageVector, Color> = when (t) {
    ItemType.LOGIN -> Icons.Rounded.Language to TypeColors.login
    ItemType.CARD -> Icons.Rounded.CreditCard to TypeColors.card
    ItemType.IDENTITY -> Icons.Rounded.Badge to TypeColors.identity
    ItemType.NOTE -> Icons.AutoMirrored.Rounded.StickyNote2 to TypeColors.note
    ItemType.SSH_KEY -> Icons.Rounded.Terminal to TypeColors.ssh
}

@Composable
private fun TypeIcon(t: ItemType, size: Int = 40, item: VaultItem? = null) {
    val (icon, color) = item?.let(::itemStyleOf) ?: typeStyle(t)
    Box(Modifier.size(size.dp).background(color.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = color, modifier = Modifier.size((size * 0.5).dp))
    }
}

@Composable
private fun ItemRow(item: VaultItem, iconServer: String?, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { WebIcon(iconServer, item.host.takeIf { item.type == ItemType.LOGIN }, 40) { TypeIcon(item.type, item = item) } },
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
    var confirmForever by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var large by remember { mutableStateOf<String?>(null) }
    var sharing by remember { mutableStateOf(false) }
    large?.let { v -> LargeTypeDialog(v) { large = null } }
    if (sharing) ShareItemDialog(warden, item) { sharing = false }
    fun toast(t: String) = android.widget.Toast.makeText(context, t, android.widget.Toast.LENGTH_SHORT).show()
    fun act(block: suspend () -> Unit) { scope.launch { try { block() } catch (e: Exception) { toast(e.message ?: "Something went wrong") } } }
    fun copy(label: String, value: String, sensitive: Boolean) {
        if (sensitive && !unlocked) { askPassword = true; return }
        SecretClipboard.copy(context, label, value, sensitive, warden.clearClipboardSeconds)
        android.widget.Toast.makeText(context, "$label copied", android.widget.Toast.LENGTH_SHORT).show()
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            actions = {
                if (item.deleted) {
                    IconButton(onClick = { act { warden.restoreItem(item.id); toast("Restored") } }) { Icon(Icons.Rounded.Restore, "Restore") }
                    IconButton(onClick = { confirmForever = true }) { Icon(Icons.Rounded.DeleteForever, "Delete for good") }
                } else {
                    if (item.canEdit && item.problems == 0) IconButton(onClick = { if (unlocked) onEdit() else askPassword = true }) { Icon(Icons.Rounded.Edit, "Edit") }
                    IconButton(onClick = { if (unlocked) sharing = true else askPassword = true }) { Icon(Icons.Rounded.Share, "Share by link") }
                    // Archiving is per user, so it works on organization items you may only view, too.
                    IconButton(onClick = { act { warden.setArchived(item.id, !item.archived); toast(if (item.archived) "Back in your vault" else "Archived") } }) {
                        if (item.archived) Icon(Icons.Rounded.Unarchive, "Take out of the archive") else Icon(Icons.Rounded.Archive, "Archive")
                    }
                    if (item.problems == 0) IconButton(onClick = { if (unlocked) act { warden.cloneItem(item); toast("Copy saved as \"${item.name} - Clone\"") } else askPassword = true }) {
                        Icon(Icons.Rounded.FileCopy, "Clone")
                    }
                }
            })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WebIcon(if (warden.showIcons) warden.serverUrl else null, item.host.takeIf { item.type == ItemType.LOGIN }, 56) { TypeIcon(item.type, 56, item) }
                    Column(Modifier.padding(start = 16.dp).weight(1f)) {
                        Text(item.name, style = MaterialTheme.typography.titleLarge)
                        val where = listOfNotNull(item.type.label, vault.folders.firstOrNull { it.id == item.folderId }?.name,
                            vault.organizations.firstOrNull { it.id == item.organizationId }?.name).joinToString(" · ")
                        Text(where, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (item.favorite) Icon(Icons.Rounded.Star, "Favorite", tint = TypeColors.note)
                }
            }
            if (item.pending) item { PendingBanner() }
            if (item.archived && !item.deleted) item {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(16.dp)) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Archive, null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(20.dp))
                        Text("Archived. It won't show up in search or autofill.", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.padding(start = 12.dp).weight(1f))
                        TextButton(onClick = { act { warden.setArchived(item.id, false); toast("Back in your vault") } }) { Text("Unarchive") }
                    }
                }
            }
            if (item.problems > 0) item {
                Text("Part of this item couldn't be decrypted on this phone.", color = MaterialTheme.colorScheme.error)
            }
            item.login?.let { l ->
                item {
                    Section {
                        l.username?.takeIf { it.isNotEmpty() }?.let { FieldRow("Username", it, onCopy = { copy("Username", it, false) }) }
                        l.password?.takeIf { it.isNotEmpty() }?.let { SecretRow("Password", it, unlocked, onReveal = { askPassword = true }, onCopy = { copy("Password", it, true) }, onLarge = { large = it }) }
                        l.totp?.let { Totp.parse(it) }?.let { spec -> TotpRow(spec) { code -> copy("Verification code", code, true) } }
                        if (l.passkeys > 0) FieldRow("Passkey", if (l.passkeys == 1) "Saved" else "${l.passkeys} saved")
                    }
                }
                if (!l.totp.isNullOrEmpty() && !item.deleted) item { WatchCodeSection(warden, item) }
                if (item.canEdit && !item.deleted && l.uris.isNotEmpty()) item { ChangePasswordSection(warden, item) }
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
            if (!item.deleted && com.williamsfyi.warden.vault.Templates.of(item)?.id == "wifi") item { WifiQrSection(item) }
            item.notes?.takeIf { it.isNotBlank() }?.let { n ->
                item {
                    Section(title = "Notes") {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
                            MarkdownText(n, Modifier.weight(1f))
                            IconButton(onClick = { copy("Notes", n, item.type == ItemType.NOTE && item.reprompt) }) { Icon(Icons.Rounded.ContentCopy, "Copy") }
                        }
                    }
                }
            }
            if (item.attachmentList.isNotEmpty() || (item.canEdit && !item.deleted && item.problems == 0)) item {
                var opening by remember { mutableStateOf<String?>(null) }
                var uploading by remember { mutableStateOf(false) }
                var removing by remember { mutableStateOf<com.williamsfyi.warden.vault.Attachment?>(null) }
                val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) { uploading = true; act { try { val f = readPicked(context, uri, warden.maxFileBytes); warden.addAttachment(item.id, f.name, f.bytes); toast("${f.name} attached") } finally { uploading = false } } }
                }
                Section(title = "Attachments") {
                    item.attachmentList.forEach { att ->
                        FieldRow(att.sizeName ?: "", att.fileName, extra = {
                            if (opening == att.id) CircularProgressIndicator(Modifier.size(24.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                            else IconButton(onClick = {
                                if (item.reprompt && !unlocked) { askPassword = true; return@IconButton }
                                opening = att.id
                                act {
                                    try {
                                        val f = warden.openAttachment(item, att)
                                        val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", f)
                                        val type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"
                                        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        context.startActivity(Intent.createChooser(view, att.fileName))
                                    } finally { opening = null }
                                }
                            }) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open") }
                            if (item.canEdit && !item.deleted) IconButton(onClick = { removing = att }) { Icon(Icons.Rounded.Delete, "Delete attachment") }
                        })
                    }
                    if (item.canEdit && !item.deleted && item.problems == 0) TextButton(enabled = !uploading, onClick = {
                        if (item.reprompt && !unlocked) askPassword = true else pick.launch(arrayOf("*/*"))
                    }, modifier = Modifier.padding(horizontal = 8.dp)) {
                        if (uploading) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.size(8.dp)); Text("Encrypting and uploading…") }
                        else { Icon(Icons.Rounded.AttachFile, null); Spacer(Modifier.size(8.dp)); Text("Add attachment") }
                    }
                }
                removing?.let { att ->
                    ConfirmDialog("Delete ${att.fileName}?", "It's removed from this item on your server. This can't be undone.", "Delete",
                        onConfirm = { removing = null; act { warden.deleteAttachment(item.id, att.id); toast("Attachment deleted") } }, onDismiss = { removing = null })
                }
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
                    null).joinToString(", "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (askPassword) RepromptDialog(warden, onDone = { ok -> askPassword = false; if (ok) unlocked = true })
    if (confirmForever) ConfirmDialog("Delete for good?", "This can't be undone.", "Delete",
        onConfirm = { confirmForever = false; act { warden.deleteForever(item.id); onBack() } }, onDismiss = { confirmForever = false })
}

@Composable
internal fun Section(title: String? = null, content: @Composable () -> Unit) {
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
private fun SecretRow(label: String, value: String, unlocked: Boolean, onReveal: () -> Unit, onCopy: () -> Unit, mono: Boolean = true,
                      onLarge: (() -> Unit)? = null) {
    var show by remember { mutableStateOf(false) }
    FieldRow(label, if (show && unlocked) value else "••••••••", mono = mono && show, onCopy = onCopy, extra = {
        if (onLarge != null) IconButton(onClick = { if (!unlocked) onReveal() else onLarge() }) { Icon(Icons.Rounded.FormatSize, "Large type") }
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
private fun SettingsScreen(warden: Warden, s: Screen.Unlocked, onApprovals: () -> Unit, onBack: () -> Unit) {
    var lock by remember { mutableStateOf(warden.lockMinutes) }
    var clip by remember { mutableStateOf(warden.clearClipboardSeconds) }
    var lockPicker by remember { mutableStateOf(false) }
    var clipPicker by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val account = warden.account
    val bioAvailable = remember { com.williamsfyi.warden.Biometric.available(context) }
    var icons by remember { mutableStateOf(warden.showIcons) }
    var pinOn by remember { mutableStateOf(warden.pinEnabled) }
    var pinDialog by remember { mutableStateOf(false) }
    var exportConfirm by remember { mutableStateOf(false) }
    var exportReady by remember { mutableStateOf(false) }
    var exportFormat by remember { mutableStateOf<ExportFormat?>(null) }
    var exportPassword by remember { mutableStateOf<String?>(null) }
    var askExportPassword by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    val settingsScope = rememberCoroutineScope()
    val saveExport = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val format = exportFormat ?: return@rememberLauncherForActivityResult
        val password = exportPassword
        exportPassword = null
        if (uri != null) settingsScope.launch {
            val result = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val text = when (format) {
                    ExportFormat.JSON -> com.williamsfyi.warden.vault.Export.json(s.vault)
                    ExportFormat.CSV -> com.williamsfyi.warden.vault.Export.csv(s.vault)
                    ExportFormat.ACCOUNT -> warden.exportAccountEncrypted()
                    ExportFormat.PASSWORD -> com.williamsfyi.warden.vault.Export.passwordProtected(com.williamsfyi.warden.vault.Export.json(s.vault), password ?: error("No password"))
                }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } }
            } }
            android.widget.Toast.makeText(context, if (result.isSuccess) format.done else "Couldn't save the file: ${result.exceptionOrNull()?.message}", android.widget.Toast.LENGTH_LONG).show()
        }
    }
    fun startExport(f: ExportFormat) {
        exportFormat = f
        saveExport.launch("warden-export-${java.time.LocalDate.now()}${if (f == ExportFormat.CSV) ".csv" else ".json"}")
    }
    var shots by remember { mutableStateOf(warden.allowScreenshots) }
    val fingerprint = remember(s.vault) {
        val id = s.vault.userId; val pk = s.vault.publicKey
        if (id != null && pk != null) runCatching { com.williamsfyi.warden.vault.Fingerprint.phrase(id, pk, Words.get(context)) }.getOrNull() else null
    }
    var bio by remember { mutableStateOf(warden.biometricEnabled) }
    var autofillOn by remember { mutableStateOf(Integrations.autofillEnabled(context)) }
    var a11yOn by remember { mutableStateOf(com.williamsfyi.warden.accessibility.WardenAccessibilityService.isEnabled(context)) }
    var a11yDisclosure by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { autofillOn = Integrations.autofillEnabled(context); a11yOn = com.williamsfyi.warden.accessibility.WardenAccessibilityService.isEnabled(context); onPauseOrDispose { } }
    val activity = context as? androidx.fragment.app.FragmentActivity
    fun enableBio() { if (activity != null) BiometricPrompts.enable(activity, warden) { bio = it } }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Section(title = "Account") {
                FieldRow("Signed in as", account?.first ?: "")
                FieldRow("Server", account?.second ?: "")
                ClientCertSettingRow(account?.second ?: warden.serverUrl ?: "")
                val others = remember { warden.accounts().filter { !it.active } }
                others.forEach { a ->
                    ListItem(modifier = Modifier.clickable { warden.switchAccount(a.id) }, leadingContent = { AccountBadge(a.email) },
                        headlineContent = { Text(a.email) }, supportingContent = { Text("Switch to this account · ${a.server.removePrefix("https://")}") })
                }
                SettingRow("Add account", "Another Vaultwarden account, on this server or another", Icons.Rounded.PersonAdd) { warden.addAccount() }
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
                if (bio) {
                    var auto by remember { mutableStateOf(warden.autoBiometric) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { SettingRow("Ask for fingerprint right away",
                            if (auto) "When you used it last time, Warden opens straight to the fingerprint or face prompt" else "Off: tap Unlock with biometrics on the lock screen",
                            Icons.Rounded.TouchApp) { auto = !auto; warden.autoBiometric = auto } }
                        Switch(auto, { auto = it; warden.autoBiometric = it }, Modifier.padding(end = 16.dp))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SettingRow("Unlock with PIN", if (pinOn) "On" else "Off", Icons.Rounded.Pin) { if (pinOn) { warden.disablePin(); pinOn = false } else pinDialog = true } }
                    Switch(pinOn, { on -> if (on) pinDialog = true else { warden.disablePin(); pinOn = false } }, Modifier.padding(end = 16.dp))
                }
                SettingRow("Sign-in approvals", if (warden.approvalsOn) "On: approve \"Log in with device\" from a notification or your watch" else "Approve \"Log in with device\" from a notification or your watch",
                    Icons.Rounded.Devices) { onApprovals() }
                SettingRow("Lock now", "Wipes your keys from memory", Icons.Rounded.Lock) { warden.lock() }
            }
            ProtectionSection(warden, s)
            Section(title = "Appearance and privacy") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SettingRow("Website icons", "From your server's icon service", Icons.Rounded.Language) { icons = !icons; warden.showIcons = icons } }
                    Switch(icons, { icons = it; warden.showIcons = it }, Modifier.padding(end = 16.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SettingRow("Allow screenshots", "Off keeps your vault out of screenshots and Recents", Icons.Rounded.Screenshot) {
                        shots = !shots; warden.allowScreenshots = shots; (context as? android.app.Activity)?.let(com.williamsfyi.warden.MainActivity::applySecure)
                    } }
                    Switch(shots, { shots = it; warden.allowScreenshots = it; (context as? android.app.Activity)?.let(com.williamsfyi.warden.MainActivity::applySecure) }, Modifier.padding(end = 16.dp))
                }
            }
            Section(title = "Filling in") {
                SettingRow("Autofill", if (autofillOn) "Warden fills in passwords in apps and browsers" else "Off. Tap to choose Warden as your autofill service",
                    Icons.Rounded.AutoAwesome) { Integrations.openAutofillSettings(context) }
                SettingRow("Fallback autofill", if (a11yOn) "On: tap Fill with Warden in Quick Settings or the accessibility button in apps without autofill"
                    else "For apps that don't support autofill (uses Accessibility)", Icons.Rounded.AutoAwesome) { if (a11yOn) com.williamsfyi.warden.accessibility.WardenAccessibilityService.openSettings(context) else a11yDisclosure = true }
                if (android.os.Build.VERSION.SDK_INT >= 34) SettingRow("Passkeys and passwords",
                    "Turn Warden on under Passwords, passkeys & accounts", Icons.Rounded.Key) { Integrations.openCredentialSettings(context) }
                BrowserRows()
                var copyCode by remember { mutableStateOf(warden.copyCodeAfterFill) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SettingRow("Copy 2-step codes after autofill",
                        if (copyCode) "The code is on the clipboard, ready for the next screen" else "Off", Icons.Rounded.ContentCopy) { copyCode = !copyCode; warden.copyCodeAfterFill = copyCode } }
                    Switch(copyCode, { copyCode = it; warden.copyCodeAfterFill = it }, Modifier.padding(end = 16.dp))
                }
            }
            fingerprint?.let { fp ->
                Section(title = "Fingerprint phrase") {
                    FieldRow(null, fp, mono = true)
                    Text("Matches the phrase in your web vault (Settings, My account) if this is really your account.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp, 0.dp, 16.dp, 12.dp))
                }
            }
            Section(title = "Your data") {
                SettingRow("Import from another app", "1Password, LastPass or Keeper", Icons.Rounded.Upload) { importing = true }
                SettingRow("Export vault", "JSON, CSV, or an encrypted file for Bitwarden or Vaultwarden", Icons.Rounded.Download) { exportConfirm = true }
                EmergencyKitRow(warden, account?.first ?: s.vault.email, account?.second ?: warden.serverUrl.orEmpty(), s.vault.name)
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
    if (pinDialog) PinDialog(onDismiss = { pinDialog = false }, onSet = { code ->
        pinDialog = false
        settingsScope.launch { runCatching { warden.enablePin(code) }.onSuccess { pinOn = true } }
    })
    if (importing) ImportFlow(warden, onClose = { importing = false })
    // Google Play asks apps that use Accessibility to say plainly what they do with it before it's turned on.
    if (a11yDisclosure) ConfirmDialog("Fallback autofill uses Accessibility",
        "Some apps don't work with Android's autofill. For those, Warden can use Android's Accessibility service.\n\n" +
        "What it does: only when you tap Fill with Warden in Quick Settings or the accessibility button, Warden reads the screen of the app in front to find its username and password boxes, then types the login you pick into them.\n\n" +
        "What it doesn't do: it doesn't read anything at any other time, doesn't keep what it read, and doesn't send it anywhere.\n\n" +
        "Next, find \"Warden autofill (fallback)\" in Accessibility and turn it on.", "Turn on",
        onConfirm = { a11yDisclosure = false; com.williamsfyi.warden.accessibility.WardenAccessibilityService.openSettings(context) }, onDismiss = { a11yDisclosure = false })
    if (exportConfirm) RepromptDialog(warden, onDone = { ok -> exportConfirm = false; if (ok) exportReady = true })
    if (exportReady) ExportFormatDialog(onPick = { f ->
        exportReady = false
        if (f == ExportFormat.PASSWORD) askExportPassword = true else startExport(f)
    }, onDismiss = { exportReady = false })
    if (askExportPassword) ExportPasswordDialog(onDone = { pw ->
        askExportPassword = false
        if (pw != null) { exportPassword = pw; startExport(ExportFormat.PASSWORD) }
    })
    if (confirmSignOut) ConfirmDialog("Sign out of ${account?.first ?: "Warden"}?", "Your vault stays on your server. Warden removes this account's copy from this phone." +
        (if (warden.accounts().size > 1) " Your other accounts stay." else ""), "Sign out",
        onConfirm = { confirmSignOut = false; warden.signOut() }, onDismiss = { confirmSignOut = false })
}

/** The kinds of export (Settings, Export vault). */
enum class ExportFormat(val title: String, val about: String, val done: String) {
    ACCOUNT("Encrypted, this account", "Stays encrypted with your account's keys. Only this account can import it again.", "Vault exported, encrypted for this account."),
    PASSWORD("Encrypted, with a password", "Encrypted with a password you choose. Any Bitwarden-compatible app can import it with that password.", "Vault exported, encrypted with your password."),
    JSON("JSON (not encrypted)", "Every item, readable by anyone who has the file.", "Vault exported. Keep the file safe; it isn't encrypted."),
    CSV("CSV (not encrypted)", "Logins and secure notes only, readable by anyone who has the file. For spreadsheets and other apps.", "Vault exported as CSV. Keep the file safe; it isn't encrypted."),
}

@Composable
private fun ExportFormatDialog(onPick: (ExportFormat) -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(onDismissRequest = onDismiss, title = { Text("Export as") },
        text = {
            Column {
                ExportFormat.entries.forEach { f ->
                    ListItem(modifier = Modifier.clickable { onPick(f) }, headlineContent = { Text(f.title) }, supportingContent = { Text(f.about) },
                        leadingContent = { Icon(if (f == ExportFormat.ACCOUNT || f == ExportFormat.PASSWORD) Icons.Rounded.Lock else Icons.Rounded.Download, null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent))
                }
                Text("Personal items only; items in organizations aren't included.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun ExportPasswordDialog(onDone: (String?) -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    val problem = when { a.isEmpty() -> null; a.length < 8 -> "Use at least 8 characters"; b.isNotEmpty() && a != b -> "The passwords don't match"; else -> null }
    androidx.compose.material3.AlertDialog(onDismissRequest = { onDone(null) }, title = { Text("Password for the file") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("You'll need it to import the file. It isn't your master password, and Warden can't recover it.", style = MaterialTheme.typography.bodyMedium)
                androidx.compose.material3.OutlinedTextField(a, { a = it }, label = { Text("Password") }, singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                androidx.compose.material3.OutlinedTextField(b, { b = it }, label = { Text("Again") }, singleLine = true, isError = problem != null,
                    supportingText = problem?.let { { Text(it) } },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(enabled = a.length >= 8 && a == b, onClick = { onDone(a) }) { Text("Export") } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Cancel") } })
}

private fun lockLabel(m: Int) = when (m) { 0 -> "Immediately"; -1 -> "When Warden closes"; 1 -> "1 minute"; 60 -> "1 hour"; else -> "$m minutes" }
private fun clipLabel(s: Int) = when (s) { 0 -> "Never"; 60 -> "1 minute"; 120 -> "2 minutes"; else -> "$s seconds" }

@Composable
internal fun SettingRow(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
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


@Composable
private fun SearchPill(query: String, onQuery: (String) -> Unit, hint: String, modifier: Modifier = Modifier, autoFocus: Boolean = false) {
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    if (autoFocus) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = modifier.height(44.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 14.dp, end = 4.dp)) {
            Icon(Icons.Rounded.Search, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.weight(1f).padding(start = 10.dp)) {
                if (query.isEmpty()) Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                androidx.compose.foundation.text.BasicTextField(query, onQuery, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth().focusRequester(focus))
            }
            if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Clear, "Clear", Modifier.size(18.dp)) }
        }
    }
}

@Composable
private fun SmallChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected, onClick, label = { Text(label, style = MaterialTheme.typography.labelMedium) }, modifier = Modifier.height(30.dp))
}

/** A login's live 2FA code in the "Verification codes" list; tap the code to copy it. */
@Composable
private fun CodeRow(warden: Warden, item: VaultItem, onOpen: () -> Unit) {
    val context = LocalContext.current
    val spec = remember(item.id) { item.login?.totp?.let { Totp.parse(it) } } ?: return
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(spec) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val code = Totp.code(spec, now)
    ListItem(
        modifier = Modifier.clickable(onClick = onOpen),
        headlineContent = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(if (code.code.length == 6) code.code.chunked(3).joinToString(" ") else code.code, fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(36.dp)) {
                    CircularProgressIndicator(progress = { code.secondsLeft / code.period.toFloat() }, modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                    Text("${code.secondsLeft}", style = MaterialTheme.typography.labelSmall)
                }
                IconButton(onClick = {
                    if (item.reprompt) { android.widget.Toast.makeText(context, "Open the item to copy (it asks for your master password)", android.widget.Toast.LENGTH_SHORT).show(); return@IconButton }
                    SecretClipboard.copy(context, "Verification code", code.code, true, warden.clearClipboardSeconds)
                    android.widget.Toast.makeText(context, "Code copied", android.widget.Toast.LENGTH_SHORT).show()
                }) { Icon(Icons.Rounded.ContentCopy, "Copy") }
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}


@Composable
private fun PinDialog(onDismiss: () -> Unit, onSet: (String) -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    val ok = a.length >= 4 && a == b
    AlertDialog(onDismissRequest = onDismiss, icon = { Icon(Icons.Rounded.Pin, null) }, title = { Text("Set a PIN") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("4 to 12 digits. Five wrong tries and Warden asks for your master password instead.")
                OutlinedTextField(a, { if (it.all(Char::isDigit) && it.length <= 12) a = it }, label = { Text("PIN") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                OutlinedTextField(b, { if (it.all(Char::isDigit) && it.length <= 12) b = it }, label = { Text("PIN again") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    isError = b.isNotEmpty() && a != b)
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onSet(a) }) { Text("Set PIN") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
