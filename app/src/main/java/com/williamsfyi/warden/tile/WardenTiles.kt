/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.williamsfyi.warden.MainActivity
import com.williamsfyi.warden.Screen
import com.williamsfyi.warden.SecretClipboard
import com.williamsfyi.warden.WardenApp
import com.williamsfyi.warden.accessibility.WardenAccessibilityService
import com.williamsfyi.warden.vault.Generator

/** Opens an activity from a tile and closes Quick Settings (the API changed in Android 14). */
@SuppressLint("StartActivityAndCollapseDeprecated")
internal fun TileService.openAndCollapse(intent: Intent) {
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    else @Suppress("DEPRECATION") startActivityAndCollapse(intent)
}

/** Quick Settings: open Warden (to search the vault). */
class VaultTile : TileService() {
    override fun onStartListening() { qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() } }
    override fun onClick() { openAndCollapse(Intent(this, MainActivity::class.java)) }
}

/** Quick Settings: a new password with the generator's last settings, copied (and cleared again like other copies). */
class GenerateTile : TileService() {
    override fun onStartListening() { qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() } }
    override fun onClick() {
        val p = getSharedPreferences("generator", Context.MODE_PRIVATE)
        val o = Generator.PasswordOptions(p.getInt("length", 20).coerceIn(8, 64), p.getBoolean("upper", true), p.getBoolean("lower", true),
            p.getBoolean("digits", true), p.getBoolean("symbols", true), p.getBoolean("avoid", true))
        val warden = (application as WardenApp).warden
        val value = Generator.password(o)
        SecretClipboard.copy(this, "Password", value, true, warden.clearClipboardSeconds)
        runCatching { warden.addToHistory(value) }
        Toast.makeText(this, "New password copied", Toast.LENGTH_SHORT).show()
    }
}

/** Quick Settings: lock Warden now. Shown as on while the vault is open. */
class LockTile : TileService() {
    override fun onStartListening() = refresh()
    private fun refresh() {
        val open = (application as WardenApp).warden.screen.value is Screen.Unlocked
        qsTile?.apply { state = if (open) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE; if (Build.VERSION.SDK_INT >= 29) subtitle = if (open) "Open" else "Locked"; updateTile() }
    }
    override fun onClick() {
        val warden = (application as WardenApp).warden
        if (warden.screen.value is Screen.Unlocked) { warden.lock(); Toast.makeText(this, "Warden locked", Toast.LENGTH_SHORT).show() }
        refresh()
    }
}

/** Quick Settings: fill the app underneath with Warden's accessibility autofill (for apps without autofill support). */
class FillTile : TileService() {
    override fun onStartListening() {
        val on = WardenAccessibilityService.instance != null
        qsTile?.apply { state = Tile.STATE_INACTIVE; if (Build.VERSION.SDK_INT >= 29) subtitle = if (on) null else "Off"; updateTile() }
    }
    override fun onClick() {
        val service = WardenAccessibilityService.instance
        if (service != null) service.requestFill()
        else {
            // Off: Android's accessibility settings, where "Warden autofill (fallback)" is turned on (it explains itself there).
            Toast.makeText(this, "Turn on Warden autofill (fallback) in Accessibility, then try again", Toast.LENGTH_LONG).show()
            openAndCollapse(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }
}

/** Quick Settings: send the 2-step codes chosen for the watch (see WristCodes). */
class CodesTile : TileService() {
    override fun onStartListening() { qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() } }
    override fun onClick() {
        val warden = (application as WardenApp).warden
        if (warden.vault == null) {
            Toast.makeText(this, "Unlock Warden, then tap Codes on watch again", Toast.LENGTH_SHORT).show()
            openAndCollapse(Intent(this, MainActivity::class.java)); return
        }
        val r = com.williamsfyi.warden.watch.WristCodes.send(this, warden)
        Toast.makeText(this, com.williamsfyi.warden.watch.WristCodes.message(r), Toast.LENGTH_SHORT).show()
    }
}
