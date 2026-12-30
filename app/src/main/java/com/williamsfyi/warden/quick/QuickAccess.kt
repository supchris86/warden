/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.quick

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.Toast
import com.williamsfyi.warden.MainActivity
import com.williamsfyi.warden.R
import com.williamsfyi.warden.SecretClipboard
import com.williamsfyi.warden.WardenApp
import com.williamsfyi.warden.vault.Generator

/**
 * Quick Access (as in 1Password): get to a login in one step from the home screen.
 *  - The Warden search widget: tap the bar to open Warden straight on search (after unlocking), or the key to copy a
 *    new password.
 *  - App shortcuts (touch and hold Warden's icon): Search, New item, New password.
 * The widget shows nothing from the vault, so it's safe on the home screen.
 */
object QuickAccess {
    const val ACTION_SEARCH = "com.williamsfyi.warden.action.SEARCH"
    const val ACTION_NEW_ITEM = "com.williamsfyi.warden.action.NEW_ITEM"
    const val ACTION_GENERATOR = "com.williamsfyi.warden.action.GENERATOR"

    /** What the app should open, from an intent: "search", "new", "generator" or null. */
    fun target(intent: Intent?): String? = when (intent?.action) {
        ACTION_SEARCH -> "search"
        ACTION_NEW_ITEM -> "new"
        ACTION_GENERATOR -> "generator"
        else -> null
    }

    fun open(context: Context, action: String): PendingIntent = PendingIntent.getActivity(context, action.hashCode(),
        Intent(context, MainActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

class SearchWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val copy = PendingIntent.getBroadcast(context, 7, Intent(context, CopyPassword::class.java), PendingIntent.FLAG_IMMUTABLE)
        ids.forEach { id ->
            val v = RemoteViews(context.packageName, R.layout.widget_search)
            v.setOnClickPendingIntent(R.id.widget_search, QuickAccess.open(context, QuickAccess.ACTION_SEARCH))
            v.setOnClickPendingIntent(R.id.widget_logo, QuickAccess.open(context, QuickAccess.ACTION_SEARCH))
            v.setOnClickPendingIntent(R.id.widget_generate, copy)
            manager.updateAppWidget(id, v)
        }
    }
}

/** The widget's key button: a new password with the generator's last settings, copied (and cleared again later). */
class CopyPassword : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val p = context.getSharedPreferences("generator", Context.MODE_PRIVATE)
        val o = Generator.PasswordOptions(p.getInt("length", 20).coerceIn(8, 64), p.getBoolean("upper", true), p.getBoolean("lower", true),
            p.getBoolean("digits", true), p.getBoolean("symbols", true), p.getBoolean("avoid", true))
        val warden = (context.applicationContext as WardenApp).warden
        val value = Generator.password(o)
        SecretClipboard.copy(context, "Password", value, true, warden.clearClipboardSeconds)
        runCatching { warden.addToHistory(value) }
        Toast.makeText(context, "New password copied", Toast.LENGTH_SHORT).show()
    }
}
