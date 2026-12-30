/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden

import android.os.Bundle
import android.view.WindowManager
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.williamsfyi.warden.ui.WardenRoot
import com.williamsfyi.warden.ui.WardenTheme

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySecure(this)
        enableEdgeToEdge()
        val warden = (application as WardenApp).warden
        if (intent?.getBooleanExtra("approvals", false) == true) warden.showApprovals.value = true
        if (intent?.getStringExtra(com.williamsfyi.warden.vault.BreachWatch.EXTRA_OPEN) == "health") warden.showHealth.value = true
        com.williamsfyi.warden.quick.QuickAccess.target(intent)?.let { warden.quickTarget.value = it }
        com.williamsfyi.warden.approvals.ApprovalService.sync(this)
        setContent {
            WardenTheme {
                val screen by warden.screen.collectAsState()
                WardenRoot(warden, screen)
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra("approvals", false)) (application as WardenApp).warden.showApprovals.value = true
        if (intent.getStringExtra(com.williamsfyi.warden.vault.BreachWatch.EXTRA_OPEN) == "health") (application as WardenApp).warden.showHealth.value = true
        com.williamsfyi.warden.quick.QuickAccess.target(intent)?.let { (application as WardenApp).warden.quickTarget.value = it }
    }

    companion object {
        /** No screenshots, screen recordings or previews in Recents, unless allowed in Settings. */
        fun applySecure(activity: android.app.Activity) {
            val allow = (activity.application as WardenApp).warden.allowScreenshots
            if (allow) activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else activity.window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
