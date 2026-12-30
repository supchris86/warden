/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.vault

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import com.williamsfyi.warden.MainActivity
import com.williamsfyi.warden.R
import com.williamsfyi.warden.Warden
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Breach alerts: Warden checks your passwords against Have I Been Pwned on its own, at most once a day, whenever the
 * vault is open and synced, and tells you when one shows up in a breach it wasn't in before.
 *
 * The check is the same one as Password health's: only the first five characters of each password's SHA-1 hash leave
 * the phone (k-anonymity). Nothing about your passwords is stored for it: only which items were exposed last time
 * (their ids and when each was last changed), so a new breach or a newly saved exposed password stands out.
 * It runs while the vault is open because that's the only time Warden can read your passwords.
 */
object BreachWatch {
    const val CHANNEL = "breaches"
    private const val INTERVAL = 20L * 60 * 60 * 1000
    const val EXTRA_OPEN = "warden.open"

    fun isOn(w: Warden) = w.settings.getBoolean(w.setting("breach-alerts"), true)
    fun setOn(w: Warden, on: Boolean) = w.settings.edit().putBoolean(w.setting("breach-alerts"), on).apply()
    fun lastCheck(w: Warden) = w.settings.getLong(w.setting("breach-last"), 0)

    suspend fun maybeCheck(w: Warden, force: Boolean = false): Int? {
        if (!isOn(w) && !force) return null
        if (!force && System.currentTimeMillis() - lastCheck(w) < INTERVAL) return null
        val vault = w.vault ?: return null
        val items = vault.items.filter { !it.deleted }
        val exposed = withContext(Dispatchers.IO) { Health.exposed(items) }
        val stamp = items.associate { it.id to stampOf(it) }
        val known = runCatching { JSONObject(w.settings.getString(w.setting("breach-known"), "{}") ?: "{}") }.getOrDefault(JSONObject())
        val fresh = exposed.keys.filter { id -> known.optString(id, "") != stamp[id] }
        val now = JSONObject().also { o -> exposed.keys.forEach { id -> o.put(id, stamp[id] ?: "") } }
        w.settings.edit().putString(w.setting("breach-known"), now.toString()).putLong(w.setting("breach-last"), System.currentTimeMillis()).apply()
        val first = !w.settings.getBoolean(w.setting("breach-ran"), false)
        w.settings.edit().putBoolean(w.setting("breach-ran"), true).apply()
        if (fresh.isNotEmpty()) notify(w.appContext, fresh.mapNotNull { id -> items.firstOrNull { it.id == id }?.name }, first)
        return fresh.size
    }

    /** Changes when the password does (or, for items without a password date, when the item does). */
    private fun stampOf(i: VaultItem) = i.login?.passwordRevisionDate ?: i.revisionDate ?: ""

    fun channel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Breach alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "A password in your vault showed up in a data breach."
            })
    }

    private fun notify(context: Context, names: List<String>, first: Boolean) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        channel(context)
        val open = PendingIntent.getActivity(context, 41, Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_OPEN, "health"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = names.size
        val title = when {
            first -> if (n == 1) "1 password is in a known data breach" else "$n passwords are in known data breaches"
            n == 1 -> "A password showed up in a data breach"
            else -> "$n passwords showed up in data breaches"
        }
        // Item names stay off the lock screen; the full text shows once the phone is unlocked.
        val text = "Change ${if (n == 1) "it" else "them"} soon: " + names.take(4).joinToString(", ") + if (n > 4) " and ${n - 4} more" else ""
        val public = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_warden)
            .setContentTitle(title).setContentText("Open Warden to see which.").build()
        val note = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_warden)
            .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(public)
            .setContentIntent(open).setAutoCancel(true).build()
        context.getSystemService(NotificationManager::class.java).notify(4101, note)
    }
}
