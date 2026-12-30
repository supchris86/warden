/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.ui

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.williamsfyi.warden.Screen
import com.williamsfyi.warden.SecretClipboard
import com.williamsfyi.warden.Warden
import com.williamsfyi.warden.crypto.Totp
import com.williamsfyi.warden.vault.ItemType
import com.williamsfyi.warden.vault.VaultItem
import kotlinx.coroutines.delay

/**
 * Warden's home: quick cards to copy a password or a 2-step code in one tap, then folding sections for favorites,
 * recently used and recently changed items, and everything else (types, folders, tools) below.
 */
@Composable
fun HomeScreen(
    warden: Warden, s: Screen.Unlocked, onOpen: (String) -> Unit, onBrowse: (String) -> Unit, onPage: (Page) -> Unit,
    onSearch: () -> Unit, onNew: (com.williamsfyi.warden.vault.ItemDraft) -> Unit,
) {
    val vault = s.vault
    val live = remember(vault) { vault.items.filter { it.active } }
    val byId = remember(live) { live.associateBy { it.id } }
    val recent = remember(live, warden.recentIds) { warden.recentIds.mapNotNull { byId[it] } }
    val modified = remember(live) { live.sortedByDescending { it.revisionDate ?: "" }.take(5) }
    val favorites = remember(live) { live.filter { it.favorite } }
    // Quick cards: favorites and recent logins with something to copy.
    val quick = remember(live, recent) {
        (favorites + recent + modified).distinctBy { it.id }
            .filter { it.type == ItemType.LOGIN && !it.reprompt && (!it.login?.password.isNullOrEmpty() || it.login?.totp != null) }.take(8)
    }
    val iconServer = if (warden.showIcons) warden.serverUrl else null
    var menu by remember { mutableStateOf(false) }
    var newMenu by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            Box {
                ExtendedFloatingActionButton(onClick = { newMenu = true }, shape = RoundedCornerShape(28.dp),
                    containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                    icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("New item", fontWeight = FontWeight.SemiBold) })
                DropdownMenu(newMenu, { newMenu = false }) {
                    NewItemMenuItems { d -> newMenu = false; onNew(d) }
                }
            }
        },
    ) { pad ->
        PullToRefreshBox(isRefreshing = s.syncing, onRefresh = { warden.sync() }, modifier = Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding())) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 112.dp)) {
                // ----- header -----
                item {
                    Column(Modifier.statusBarsPadding().padding(start = 20.dp, end = 8.dp, top = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Avatar(vault.name ?: vault.email)
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = onSearch) { Icon(Icons.Rounded.Search, "Search") }
                            IconButton(onClick = { onPage(Page.Generator) }) { Icon(Icons.Rounded.Password, "Generator") }
                            Box {
                                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.Settings, "Settings and more") }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem(text = { Text("Lock") }, leadingIcon = { Icon(Icons.Rounded.Lock, null) }, onClick = { menu = false; warden.lock() })
                                    DropdownMenuItem(text = { Text("Settings") }, leadingIcon = { Icon(Icons.Rounded.Settings, null) }, onClick = { menu = false; onPage(Page.Settings) })
                                }
                            }
                        }
                        Text("Vault", style = MaterialTheme.typography.headlineLarge.copy(fontSize = 34.sp), modifier = Modifier.padding(top = 10.dp))
                        Text(vault.name ?: vault.email, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item { BrowserTip(warden) }
                if (s.pending > 0 && s.notice == null) item {
                    Text(if (s.pending == 1) "1 change is saved on this phone, waiting to sync" else "${s.pending} changes are saved on this phone, waiting to sync",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(16.dp, 12.dp, 16.dp, 0.dp).fillMaxWidth()
                            .background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(12.dp)).padding(12.dp))
                }
                s.notice?.let { n ->
                    item {
                        Text(n, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(16.dp, 12.dp, 16.dp, 0.dp).fillMaxWidth()
                                .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(12.dp)).padding(12.dp))
                    }
                }
                // ----- quick cards -----
                if (quick.isNotEmpty()) item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 18.dp)) {
                        items(quick, key = { it.id }) { QuickCard(warden, it, iconServer) }
                    }
                }
                // ----- sections -----
                if (favorites.isNotEmpty()) item {
                    Fold(Icons.Rounded.Star, TypeColors.note, "Favorites", favorites.size, startOpen = false, onSeeAll = { onBrowse("favorites") }) {
                        favorites.take(6).forEach { HomeRow(it, iconServer) { onOpen(it.id) } }
                    }
                }
                if (recent.isNotEmpty()) item {
                    Fold(Icons.Rounded.History, Color(0xFF26A69A), "Recently used", null, startOpen = true) {
                        recent.take(5).forEach { HomeRow(it, iconServer) { onOpen(it.id) } }
                    }
                }
                if (modified.isNotEmpty()) item {
                    Fold(Icons.Rounded.Update, Color(0xFF7E57C2), "Recently changed", null, startOpen = recent.isEmpty()) {
                        modified.forEach { HomeRow(it, iconServer) { onOpen(it.id) } }
                    }
                }
                item { GroupLabel("Categories") }
                item {
                    Card {
                        NavRow(Icons.Rounded.Search, MaterialTheme.colorScheme.primary, "All items", live.size) { onBrowse("all") }
                        ItemType.entries.forEach { t ->
                            val n = live.count { it.type == t }
                            if (n > 0) { RowDivider(); NavRow(typeIcon(t), typeColor(t), typeName(t), n) { onBrowse("type:${t.name}") } }
                        }
                        val codes = live.count { it.login?.totp != null }
                        if (codes > 0) { RowDivider(); NavRow(Icons.Rounded.Timer, Color(0xFFEF6C00), "Verification codes", codes) { onBrowse("codes") } }
                    }
                }
                if (vault.folders.isNotEmpty() || vault.collections.isNotEmpty()) {
                    item { GroupLabel("Folders") }
                    item {
                        Card {
                            vault.folders.forEachIndexed { i, f ->
                                if (i > 0) RowDivider()
                                NavRow(Icons.Rounded.Folder, MaterialTheme.colorScheme.onSurfaceVariant, f.name, live.count { it.folderId == f.id }) { onBrowse("folder:${f.id}") }
                            }
                            vault.collections.forEach { c ->
                                RowDivider()
                                NavRow(Icons.Rounded.FolderShared, MaterialTheme.colorScheme.onSurfaceVariant, c.name, live.count { c.id in it.collectionIds }) { onBrowse("col:${c.id}") }
                            }
                        }
                    }
                }
                item { GroupLabel("Tools") }
                item {
                    Card {
                        NavRow(Icons.AutoMirrored.Rounded.Send, Color(0xFF1E88E5), "Send", vault.sends.size) { onPage(Page.Sends) }
                        RowDivider(); NavRow(Icons.Rounded.HealthAndSafety, Color(0xFF43A047), "Watchtower", null) { onPage(Page.Health) }
                        RowDivider(); NavRow(Icons.Rounded.Password, MaterialTheme.colorScheme.primary, "Generator", null) { onPage(Page.Generator) }
                        RowDivider(); NavRow(Icons.Rounded.Folder, MaterialTheme.colorScheme.onSurfaceVariant, "Manage folders", null) { onPage(Page.Folders) }
                        val archived = vault.items.count { it.archived && !it.deleted }
                        if (archived > 0) { RowDivider(); NavRow(Icons.Rounded.Archive, MaterialTheme.colorScheme.onSurfaceVariant, "Archive", archived) { onBrowse("archive") } }
                        RowDivider(); NavRow(Icons.Rounded.Delete, MaterialTheme.colorScheme.error, "Trash", vault.items.count { it.deleted }) { onBrowse("trash") }
                    }
                }
                item {
                    Text(if (s.lastSync > 0) "Synced ${android.text.format.DateUtils.getRelativeTimeSpanString(s.lastSync)}" else "Not synced yet",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(20.dp).navigationBarsPadding())
                }
            }
        }
    }
}

// ----- pieces -----

@Composable
private fun Avatar(name: String) {
    Box(Modifier.size(36.dp).background(WardenCyan.copy(alpha = 0.22f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase(), color = WardenCyan, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { Column(Modifier.padding(vertical = 4.dp)) { content() } }
}

@Composable
private fun RowDivider() = HorizontalDivider(Modifier.padding(start = 64.dp), color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun GroupLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 22.dp, top = 22.dp, bottom = 8.dp))
}

@Composable
private fun Badge(icon: ImageVector, color: Color, size: Int = 34) {
    Box(Modifier.size(size.dp).background(color.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = color, modifier = Modifier.size((size * 0.55).dp))
    }
}

/** A rounded section with a coloured badge that folds open and closed. */
@Composable
private fun Fold(icon: ImageVector, color: Color, title: String, count: Int?, startOpen: Boolean, onSeeAll: (() -> Unit)? = null, content: @Composable () -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(startOpen) }
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(14.dp)) {
                Badge(icon, color)
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 14.dp).weight(1f))
                if (count != null) Text("$count", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 6.dp))
                Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (open) "Fold" else "Open", tint = MaterialTheme.colorScheme.primary)
            }
            AnimatedVisibility(open) {
                Column(Modifier.padding(bottom = 8.dp)) {
                    content()
                    if (onSeeAll != null) Text("See all", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable(onClick = onSeeAll).padding(start = 62.dp, top = 6.dp, bottom = 6.dp, end = 16.dp))
                }
            }
        }
    }
}

@Composable
private fun HomeRow(item: VaultItem, iconServer: String?, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp)) {
        WebIcon(iconServer, item.host.takeIf { item.type == ItemType.LOGIN }, 34) { itemStyleOf(item).let { (i, c) -> Badge(i, c) } }
        Column(Modifier.padding(start = 14.dp).weight(1f)) {
            Text(item.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            item.subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun NavRow(icon: ImageVector, color: Color, title: String, count: Int?, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp)) {
        Badge(icon, color)
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 14.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (count != null) Text("$count", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
    }
}

/** A small card: the site, and its password (dots) or live code; a tap copies it. */
@Composable
private fun QuickCard(warden: Warden, item: VaultItem, iconServer: String?) {
    val context = LocalContext.current
    val spec = remember(item.id) { item.login?.totp?.let { Totp.parse(it) } }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    if (spec != null) LaunchedEffect(spec) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val code = spec?.let { Totp.code(it, now) }
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.width(168.dp).clickable {
        warden.markUsed(item.id)
        if (code != null) {
            SecretClipboard.copy(context, "Verification code", code.code, true, warden.clearClipboardSeconds)
            Toast.makeText(context, "Code copied", Toast.LENGTH_SHORT).show()
        } else item.login?.password?.let {
            SecretClipboard.copy(context, "Password", it, true, warden.clearClipboardSeconds)
            Toast.makeText(context, "Password copied", Toast.LENGTH_SHORT).show()
        }
    }) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WebIcon(iconServer, item.host, 18) { itemStyleOf(item).let { (i, c) -> Icon(i, null, tint = c, modifier = Modifier.size(18.dp)) } }
                Text(item.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp))
            }
            Spacer(Modifier.height(12.dp))
            Text(if (code != null) "one-time code" else "password", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            if (code != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (code.code.length == 6) code.code.chunked(3).joinToString(" ") else code.code, fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(24.dp)) {
                    CircularProgressIndicator(progress = { code.secondsLeft / code.period.toFloat() }, modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                    Text("${code.secondsLeft}", fontSize = 9.sp)
                }
            } else Text("••••••••••", style = MaterialTheme.typography.titleMedium, letterSpacing = 2.sp)
        }
    }
}

fun typeIcon(t: ItemType): ImageVector = typeStyleOf(t).first
fun typeColor(t: ItemType): Color = typeStyleOf(t).second
fun typeName(t: ItemType) = when (t) {
    ItemType.LOGIN -> "Logins"; ItemType.NOTE -> "Secure notes"; ItemType.CARD -> "Cards"; ItemType.IDENTITY -> "Identities"; ItemType.SSH_KEY -> "SSH keys"
}
