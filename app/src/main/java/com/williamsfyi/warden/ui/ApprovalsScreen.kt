/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.williamsfyi.warden.Warden
import com.williamsfyi.warden.approvals.ApprovalService
import com.williamsfyi.warden.vault.AuthRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Sign-in approvals: the switches, and the requests waiting right now with their fingerprint phrase and
 * Approve / Deny, the same as the notification.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApprovalsScreen(warden: Warden, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(warden.approvalsOn) }
    var locked by remember { mutableStateOf(warden.approveWhileLocked) }
    var requests by remember { mutableStateOf<List<AuthRequest>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val words = remember { Words.get(context) }

    suspend fun load() {
        requests = runCatching { warden.authRequests() }.onFailure { error = it.message }.onSuccess { error = null }.getOrNull() ?: requests
    }
    // Check every few seconds while this page is open.
    LaunchedEffect(Unit) { while (true) { load(); delay(5_000) } }

    fun setOn(v: Boolean) { on = v; warden.approvalsOn = v; ApprovalService.sync(context) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) setOn(true) else message = "Warden needs to show notifications to ask you about sign-ins."
    }
    fun turnOn() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) else setOn(true)
    }

    fun answer(r: AuthRequest, approve: Boolean) {
        busy = r.id
        scope.launch {
            message = runCatching { warden.answerAuthRequest(r.id, approve) }.fold(
                { if (approve) "Approved. ${r.device} is signing in." else "Denied." }, { it.message ?: "That didn't work" })
            busy = null; load()
        }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Sign-in approvals") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("On a computer, choose \"Log in with device\" instead of typing your master password. Warden asks \"Are you trying to sign in?\" here and in a notification, and a watch that shows your notifications (like a Pebble) gets the Approve and Deny buttons too.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Section {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SettingRow("Ask me on this phone", if (on) "Watching for sign-in requests" else "Off", Icons.Rounded.NotificationsActive) { if (on) setOn(false) else turnOn() } }
                    Switch(on, { if (it) turnOn() else setOn(false) }, Modifier.padding(end = 16.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SettingRow("Approve while Warden is locked",
                        if (locked) "Approve from a notification or your watch without unlocking. A copy of your account key stays on this phone, sealed by Android's Keystore."
                        else "Off: unlock Warden to approve (denying always works)", Icons.Rounded.Watch) { locked = !locked; warden.approveWhileLocked = locked } }
                    Switch(locked, { locked = it; warden.approveWhileLocked = it }, Modifier.padding(end = 16.dp))
                }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
            Text("Waiting now", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            when {
                requests == null && error == null -> Text("Checking…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                error != null && requests == null -> Text(error!!, color = MaterialTheme.colorScheme.error)
                requests.isNullOrEmpty() -> EmptyState(EmptyArt.APPROVALS, "No sign-ins waiting", "When you choose Log in with device on a computer, the request shows up here (and on your watch) for 15 minutes.")
                else -> requests!!.forEach { r -> RequestCard(r, warden.fingerprintOf(r, words), busy == r.id, warden.isUnlocked || locked, ::answer) }
            }
        }
    }
}

@Composable
private fun RequestCard(r: AuthRequest, fingerprint: String?, busy: Boolean, canApprove: Boolean, answer: (AuthRequest, Boolean) -> Unit) {
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Devices, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                Spacer(Modifier.size(12.dp))
                Column {
                    Text("Are you trying to sign in?", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    Text(listOfNotNull(r.device, r.ip.takeIf { it.isNotBlank() }, DateUtils.getRelativeTimeSpanString(r.created.toEpochMilli()).toString()).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
            fingerprint?.let {
                Text("Fingerprint phrase", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                Text(it, style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSecondaryContainer)
                Text("Check it matches the words on the device you're signing in on.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 4.dp)) {
                Button(onClick = { answer(r, true) }, enabled = !busy && canApprove) { Icon(Icons.Rounded.LockOpen, null, Modifier.size(18.dp)); Spacer(Modifier.size(8.dp)); Text("Approve") }
                OutlinedButton(onClick = { answer(r, false) }, enabled = !busy) { Text("Deny") }
            }
        }
    }
}
