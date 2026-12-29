/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.accessibility

import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import com.williamsfyi.warden.Screen
import com.williamsfyi.warden.SecretClipboard
import com.williamsfyi.warden.WardenApp
import com.williamsfyi.warden.autofill.FillTarget
import com.williamsfyi.warden.autofill.Picker
import com.williamsfyi.warden.crypto.Totp
import com.williamsfyi.warden.ui.WardenRoot
import com.williamsfyi.warden.ui.WardenTheme
import com.williamsfyi.warden.vault.VaultItem

/** The fallback autofill's picker: unlock Warden if needed, choose a login, and the accessibility service types it in. */
class AccessibilityFillActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        val warden = (application as WardenApp).warden
        val target = FillTarget(intent.getStringExtra(EXTRA_PACKAGE) ?: "", intent.getStringExtra(EXTRA_DOMAIN), emptyList(), emptyList(), null, null)
        setContent {
            WardenTheme {
                val screen by warden.screen.collectAsState()
                val s = screen
                if (s !is Screen.Unlocked) WardenRoot(warden, s)
                else Surface(Modifier.fillMaxSize()) { Picker(target, s.vault.items) { pick(it) } }
            }
        }
    }

    private fun pick(item: VaultItem) {
        val login = item.login
        val service = WardenAccessibilityService.instance
        if (login == null || service == null) { Toast.makeText(this, "Warden's accessibility autofill is off", Toast.LENGTH_SHORT).show(); finish(); return }
        login.totp?.let { Totp.parse(it) }?.let { spec ->
            val warden = (application as WardenApp).warden
            SecretClipboard.copy(this, "Verification code", Totp.code(spec, System.currentTimeMillis()).code, true, warden.clearClipboardSeconds)
        }
        service.fill(login.username, login.password)
        finish()
    }

    companion object {
        const val EXTRA_PACKAGE = "pkg"
        const val EXTRA_DOMAIN = "domain"
    }
}
