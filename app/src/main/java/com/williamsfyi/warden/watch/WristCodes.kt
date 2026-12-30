/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.watch

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import com.williamsfyi.warden.R
import com.williamsfyi.warden.Warden
import com.williamsfyi.warden.WardenApp
import com.williamsfyi.warden.crypto.Totp
import com.williamsfyi.warden.vault.VaultItem

/**
 * 2-step codes on your watch (Pebble, or any watch that shows the phone's notifications).
 *
 * Warden posts one notification with the code; the Pebble app mirrors it to the watch, so you can read the code off
 * your wrist while you type it on the computer. Each notification has the current code and the next one, with the
 * time the current one runs out, so a code never expires mid-typing. It removes itself when the next code ends.
 *
 * On the phone the notification is hidden from the lock screen. Pick which logins go to the watch with "On my watch"
 * on the item, then send them with the Codes on watch tile, or send a single one from its item.
 */
object WristCodes {
    const val CHANNEL = "wrist-codes"
    private const val BASE_ID = 5200

    fun chosen(w: Warden): Set<String> = w.settings.getStringSet(w.setting("wrist-codes"), emptySet()).orEmpty()
    fun isChosen(w: Warden, id: String) = id in chosen(w)
    fun setChosen(w: Warden, id: String, on: Boolean) {
        val s = chosen(w).toMutableSet(); if (on) s.add(id) else s.remove(id)
        w.settings.edit().putStringSet(w.setting("wrist-codes"), s).apply()
    }

    data class Line(val name: String, val code: String, val next: String, val secondsLeft: Int, val period: Int)

    /** The codes for these items at [now]: the current one, the next one, and how long the current one has left. */
    fun lines(items: List<VaultItem>, now: Long = System.currentTimeMillis()): List<Line> = items.mapNotNull { item ->
        val spec = item.login?.totp?.let { Totp.parse(it) } ?: return@mapNotNull null
        val cur = Totp.code(spec, now)
        val next = Totp.code(spec, now + cur.secondsLeft * 1000L + 500)
        Line(item.name, group(cur.code), group(next.code), cur.secondsLeft, cur.period)
    }

    /** "123456" → "123 456", easier to read at a glance. */
    internal fun group(code: String) = if (code.length == 6 && code.all { it.isDigit() }) code.substring(0, 3) + " " + code.substring(3) else code

    enum class Result { SENT, LOCKED, NONE, NO_PERMISSION }

    /** Sends the codes of the items chosen for the watch (or [only] these). */
    fun send(context: Context, w: Warden, only: List<String>? = null): Result {
        val vault = w.vault ?: return Result.LOCKED
        val ids = only ?: chosen(w).toList()
        val items = ids.mapNotNull { vault.item(it) }.filter { it.active && !it.login?.totp.isNullOrEmpty() }
        if (items.isEmpty()) return Result.NONE
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return Result.NO_PERMISSION
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Codes on your watch", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "2-step codes you send to your watch. Keep this on so the Pebble app mirrors them."
            setSound(null, null); enableVibration(false)
            lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
        })
        val now = System.currentTimeMillis()
        lines(items, now).forEachIndexed { i, l ->
            val until = java.text.DateFormat.getTimeInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(now + l.secondsLeft * 1000L))
            val body = "${l.code} until $until\nNext: ${l.next}"
            val done = PendingIntent.getBroadcast(context, BASE_ID + i, Intent(context, Dismiss::class.java).putExtra("id", BASE_ID + i),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_warden)
                .setContentTitle("${l.name}: ${l.code}")
                .setContentText("Next: ${l.next}").setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setCategory(NotificationCompat.CATEGORY_MESSAGE).setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setOnlyAlertOnce(true).setAutoCancel(true)
                // Gone once the next code has run out too.
                .setTimeoutAfter((l.secondsLeft + l.period) * 1000L)
                .addAction(0, "Done", done)
                .build()
            nm.notify(BASE_ID + i, n)
        }
        return Result.SENT
    }

    class Dismiss : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            context.getSystemService(NotificationManager::class.java).cancel(intent.getIntExtra("id", 0))
        }
    }

    /** Toast text for a [send] result. */
    fun message(r: Result): String = when (r) {
        Result.SENT -> "Sent to your watch"
        Result.LOCKED -> "Unlock Warden first"
        Result.NONE -> "Choose logins for your watch first: open one with a 2-step code and turn on On my watch"
        Result.NO_PERMISSION -> "Allow Warden's notifications so the codes can reach your watch"
    }

    fun warden(context: Context) = (context.applicationContext as WardenApp).warden
}
