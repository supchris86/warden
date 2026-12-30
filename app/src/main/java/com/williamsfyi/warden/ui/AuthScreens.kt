/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.GppGood
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.williamsfyi.warden.Screen
import kotlinx.coroutines.launch
import com.williamsfyi.warden.Warden

@Composable
fun WardenRoot(warden: Warden, screen: Screen) {
    // A Surface (not a plain background) so text picks up the theme's on-surface colour: white in dark mode.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { Box(Modifier.fillMaxSize()) {
        when (screen) {
            Screen.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            is Screen.SignIn -> SignInScreen(warden, screen)
            is Screen.TwoFactor -> TwoFactorScreen(warden, screen)
            is Screen.Locked -> LockScreen(warden, screen)
            is Screen.Unlocked -> VaultScreens(warden, screen)
        }
    } }
}

@Composable
private fun AuthFrame(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().systemBarsPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { content() }
    }
}

@Composable
fun WardenMark(size: Int = 72) {
    // Warden's shield-and-padlock icon.
    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.williamsfyi.warden.R.drawable.warden_mark), null,
        modifier = Modifier.size(size.dp))
}

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, label: String, onDone: () -> Unit) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        trailingIcon = { IconButton(onClick = { show = !show }) { Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (show) "Hide" else "Show") } },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun BusyButton(text: String, busy: Boolean, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp)) {
        if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) else Text(text)
    }
}

@Composable
private fun ErrorText(error: String?) {
    if (error != null) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp).fillMaxWidth())
}

@Composable
private fun SignInScreen(warden: Warden, s: Screen.SignIn) {
    var server by rememberSaveable(s.server) { mutableStateOf(s.server) }
    var email by rememberSaveable(s.email) { mutableStateOf(s.email) }
    var password by remember { mutableStateOf("") }
    var ip by rememberSaveable { mutableStateOf(warden.serverIp) }
    var advanced by rememberSaveable { mutableStateOf(warden.serverIp.isNotEmpty()) }
    var testing by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val go = { warden.serverIp = ip; warden.signIn(server, email, password) }
    AuthFrame {
        Spacer(Modifier.height(32.dp))
        WardenMark()
        Text("Warden", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(top = 16.dp))
        Text(if (s.cancelTo != null) "Add another account" else "Sign in to your Vaultwarden server", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (s.cancelTo != null) BackHandler { warden.cancelAddAccount() }
        Spacer(Modifier.height(28.dp))
        OutlinedTextField(server, { server = it }, label = { Text("Server address") }, placeholder = { Text("https://vault.example.com") },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false),
            supportingText = { Text("Your Vaultwarden's https:// address") }, modifier = Modifier.fillMaxWidth())
        // Shown when a certificate is set, or the server just asked for one; otherwise it's under Advanced.
        ClientCertLink(server, show = s.error == com.williamsfyi.warden.api.VaultwardenApi.CERT_NEEDED)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        PasswordField(password, { password = it }, "Master password", go)
        Spacer(Modifier.height(20.dp))
        BusyButton("Sign in", s.busy, go)
        ErrorText(s.error)
        if (s.cancelTo != null) TextButton(onClick = { warden.cancelAddAccount() }, enabled = !s.busy) { Text("Cancel") }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Hide advanced" else "Advanced") }
        if (advanced) {
            if (com.williamsfyi.warden.api.ClientCerts.forServer(server) == null) ClientCertLink(server, show = server.isNotBlank())
            OutlinedTextField(ip, { ip = it.trim() }, label = { Text("Server's Tailscale IP (optional)") }, placeholder = { Text("100.x.y.z") },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                supportingText = { Text("Only if the phone can't find the address. It's in the Tailscale app under Machines.") },
                modifier = Modifier.fillMaxWidth())
            androidx.compose.material3.OutlinedButton(enabled = !testing, onClick = {
                warden.serverIp = ip; testing = true
                scope.launch {
                    report = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { com.williamsfyi.warden.api.Diagnostics.run(server, warden.appVersion) }.getOrElse { "Test failed: ${it.message}" }
                    }
                    testing = false
                }
            }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(if (testing) "Testing…" else "Test connection") }
        }
        report?.let { r ->
            val clip = androidx.compose.ui.platform.LocalClipboardManager.current
            androidx.compose.material3.AlertDialog(onDismissRequest = { report = null }, title = { Text("Connection test") },
                text = { Text(r, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)) },
                confirmButton = { TextButton(onClick = { clip.setText(androidx.compose.ui.text.AnnotatedString(r)) }) { Text("Copy") } },
                dismissButton = { TextButton(onClick = { report = null }) { Text("Close") } })
        }
        Spacer(Modifier.height(16.dp))
        Text("Your master password never leaves this phone: Warden derives your keys here and sends the server only a hash of it.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}


@Composable
private fun TwoFactorScreen(warden: Warden, s: Screen.TwoFactor) {
    BackHandler { warden.cancelSignIn() }
    val supported = listOf(0, 1).filter { it in s.providers }
    var provider by rememberSaveable { mutableIntStateOf(supported.firstOrNull() ?: -1) }
    var code by remember { mutableStateOf("") }
    var remember by rememberSaveable { mutableStateOf(true) }
    val go = { warden.submitTwoFactor(provider, code, remember) }
    AuthFrame {
        Spacer(Modifier.height(32.dp))
        WardenMark()
        Text("2-step verification", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 16.dp))
        Spacer(Modifier.height(16.dp))
        if (supported.isEmpty()) {
            Text("Your account uses a 2-step method Warden doesn't support yet (like a security key or Duo). Add an authenticator app or email to your account in the web vault, then sign in again.",
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            OutlinedButton(onClick = { warden.cancelSignIn() }) { Text("Back") }
            return@AuthFrame
        }
        if (supported.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(provider == 0, { provider = 0; code = "" }, label = { Text("Authenticator app") })
            FilterChip(provider == 1, { provider = 1; code = "" }, label = { Text("Email") })
        }
        Spacer(Modifier.height(12.dp))
        Text(
            if (provider == 0) "Enter the 6-digit code from your authenticator app."
            else if (s.codeSent) "We sent a code to ${s.emailHint ?: "your email"}."
            else "Get a code by email${s.emailHint?.let { " at $it" } ?: ""}.",
            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (provider == 1) TextButton(onClick = { warden.sendEmailCode() }, enabled = !s.busy) { Text(if (s.codeSent) "Send again" else "Send code") }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(code, { code = it.filter { c -> c.isLetterOrDigit() }.take(10) }, label = { Text("Code") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = if (provider == 0) KeyboardType.Number else KeyboardType.Ascii, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { go() }), modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Checkbox(remember, { remember = it })
            Text("Remember this phone")
        }
        Spacer(Modifier.height(12.dp))
        BusyButton("Continue", s.busy, go)
        ErrorText(s.error)
        TextButton(onClick = { warden.cancelSignIn() }, modifier = Modifier.padding(top = 8.dp)) { Text("Cancel") }
    }
}

@Composable
private fun LockScreen(warden: Warden, s: Screen.Locked) {
    var password by remember { mutableStateOf("") }
    var confirmSignOut by remember { mutableStateOf(false) }
    val go = { warden.unlock(password); Unit }
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = context as? androidx.fragment.app.FragmentActivity
    // Keyed by the account: switching accounts starts this screen over with that account's unlock methods.
    var bio by remember(s.email, s.server) { mutableStateOf(warden.biometricEnabled) }
    var usePin by remember(s.email, s.server) { mutableStateOf(warden.pinEnabled && warden.lastUnlockMethod != "password") }
    var pinCode by remember(s.email, s.server) { mutableStateOf("") }
    var switching by remember { mutableStateOf(false) }
    val many = warden.accounts().size > 1
    // Fingerprint (or face) last time: ask for it straight away, each time Warden comes back to the screen, not only
    // when the lock screen first appears (Warden often locks while it's in the background, when no prompt can show).
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    var due by remember(s.email, s.server) { mutableStateOf(true) }
    androidx.compose.runtime.DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) due = true }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val life by owner.lifecycle.currentStateFlow.collectAsState()
    // While the fingerprint or face prompt is up (or about to be), the screen just says so: no fields or buttons.
    // Cancelling it, or a failed check, brings the password (or PIN) back.
    var waiting by remember(s.email, s.server) { mutableStateOf(bio && activity != null && s.error == null && warden.opensWithBiometric) }
    androidx.compose.runtime.LaunchedEffect(s.error) { if (s.error != null) waiting = false }
    // Not keyed on `due`: clearing it must not restart (and so cancel) this before the prompt opens.
    androidx.compose.runtime.LaunchedEffect(life, s.email, s.server) {
        if (life == androidx.lifecycle.Lifecycle.State.RESUMED && due && bio && activity != null && s.error == null && warden.opensWithBiometric) {
            due = false
            waiting = true
            // Posted to the window, so nothing in Compose can cancel it once it's on its way.
            activity.window.decorView.post {
                bio = BiometricPrompts.unlock(activity, warden, onFail = { waiting = false })
                if (!bio) waiting = false
            }
        }
    }
    AuthFrame {
        Spacer(Modifier.height(56.dp))
        WardenMark(88)
        Text("Warden is locked", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 20.dp))
        Text(s.email, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
        Text(s.server.removePrefix("https://"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(28.dp))
        if (waiting) {
            BiometricWaiting()
            TextButton(onClick = { waiting = false }, modifier = Modifier.padding(top = 20.dp)) { Text(if (usePin) "Use PIN" else "Use master password") }
        } else if (usePin) {
            OutlinedTextField(pinCode, { if (it.all(Char::isDigit) && it.length <= 12) pinCode = it }, label = { Text("PIN") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { warden.unlockWithPin(pinCode); pinCode = "" }), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(16.dp))
            BusyButton("Unlock", s.busy) { warden.unlockWithPin(pinCode); pinCode = "" }
            TextButton(onClick = { usePin = false }) { Text("Use master password") }
        } else {
            PasswordField(password, { password = it }, "Master password", go)
            Spacer(Modifier.height(16.dp))
            BusyButton("Unlock", s.busy, go)
            if (warden.pinEnabled) TextButton(onClick = { usePin = true }) { Text("Use PIN") }
        }
        if (bio && activity != null && !waiting) {
            Spacer(Modifier.height(8.dp))
            androidx.compose.material3.OutlinedButton(onClick = { waiting = true; bio = BiometricPrompts.unlock(activity, warden, onFail = { waiting = false }); if (!bio) waiting = false },
                modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Icon(Icons.Rounded.Fingerprint, null); Spacer(Modifier.size(8.dp)); Text("Unlock with biometrics")
            }
        }
        ErrorText(s.error)
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { if (many) switching = true else warden.addAccount() }) { Text(if (many) "Switch account" else "Add account") }
            TextButton(onClick = { confirmSignOut = true }) { Text("Sign out") }
        }
    }
    if (switching) AccountsDialog(warden, onDismiss = { switching = false })
    if (confirmSignOut) ConfirmDialog("Sign out of ${s.email}?", "Your vault stays on your server. Warden removes this account's copy from this phone." +
        (if (many) " Your other accounts stay." else ""), "Sign out",
        onConfirm = { confirmSignOut = false; warden.signOut() }, onDismiss = { confirmSignOut = false })
}

/** The accounts on this phone: tap one to open it (locked), or add another. */
@Composable
fun AccountsDialog(warden: Warden, onDismiss: () -> Unit) {
    val list = remember { warden.accounts() }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Accounts") },
        text = {
            Column {
                list.forEach { a ->
                    androidx.compose.material3.ListItem(
                        modifier = Modifier.clickable { onDismiss(); warden.switchAccount(a.id) },
                        leadingContent = { AccountBadge(a.email) },
                        headlineContent = { Text(a.email) },
                        supportingContent = { Text(a.server.removePrefix("https://") + if (a.active) " · open" else "") },
                        trailingContent = { if (a.active) Icon(Icons.Rounded.Check, "Open") },
                        colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                    )
                }
                androidx.compose.material3.ListItem(
                    modifier = Modifier.clickable { onDismiss(); warden.addAccount() },
                    leadingContent = { Icon(Icons.Rounded.PersonAdd, null) },
                    headlineContent = { Text("Add account") },
                    supportingContent = { Text("Another Vaultwarden account, on this server or another") },
                    colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** A round badge with the account's first letter. */
@Composable
fun AccountBadge(email: String) {
    Box(Modifier.size(40.dp).clip(androidx.compose.foundation.shape.CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Text(email.firstOrNull()?.uppercase() ?: "?", color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** "Looking for you": a softly pulsing fingerprint while the system's fingerprint or face check runs. */
@Composable
private fun BiometricWaiting() {
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "bio")
    val scale by pulse.animateFloat(0.92f, 1.06f, androidx.compose.animation.core.infiniteRepeatable(
        androidx.compose.animation.core.tween<Float>(900), androidx.compose.animation.core.RepeatMode.Reverse), label = "scale")
    androidx.compose.foundation.layout.Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
        androidx.compose.foundation.layout.Box(
            Modifier.size(96.dp).graphicsLayer { scaleX = scale; scaleY = scale }
                .background(MaterialTheme.colorScheme.primaryContainer, androidx.compose.foundation.shape.CircleShape),
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) { Icon(Icons.Rounded.Fingerprint, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(52.dp)) }
        Text("Looking for your face or fingerprint…", style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp))
    }
}
