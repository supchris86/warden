/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.backup

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.williamsfyi.warden.MainActivity
import com.williamsfyi.warden.WardenApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Where Sign in with Mailflare sends the browser back to (com.williamsfyi.warden:/sso?code=…&state=…). */
class SsoActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        val code = uri?.getQueryParameter("code")
        val state = uri?.getQueryParameter("state").orEmpty()
        val warden = (application as WardenApp).warden
        val app = applicationContext
        if (code.isNullOrEmpty()) {
            Toast.makeText(app, uri?.getQueryParameter("error")?.let { "Mailflare didn't sign you in: $it" } ?: "Mailflare didn't sign you in", Toast.LENGTH_LONG).show()
        } else CoroutineScope(Dispatchers.Main).launch {
            runCatching { Backups.finishDriveSignIn(warden, code, state) }
                .onSuccess { Toast.makeText(app, "Mailflare Drive is set up for backups", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(app, it.message ?: "Couldn't sign in to Mailflare Drive", Toast.LENGTH_LONG).show() }
        }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
