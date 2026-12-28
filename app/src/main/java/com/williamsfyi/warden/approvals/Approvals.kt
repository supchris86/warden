/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.approvals

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.williamsfyi.warden.MainActivity
import com.williamsfyi.warden.R
import com.williamsfyi.warden.Warden
import com.williamsfyi.warden.WardenApp
import com.williamsfyi.warden.api.LiveUpdates
import com.williamsfyi.warden.ui.Words
import com.williamsfyi.warden.vault.AuthRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

/**
 * Sign-in approvals, Facebook style: when you choose "Log in with device" on a computer, Warden asks "Is this you?"
 * in a notification with the device, its IP address and the fingerprint phrase, and Approve / Deny buttons. The
 * Pebble app (and other watches) mirror the notification with its buttons, so you can answer from your wrist.
 *
 * A foreground service keeps Vaultwarden's live-updates socket open so requests show up straight away; it also
 * checks every few minutes in case the socket missed one.
 */
class ApprovalService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var live: LiveUpdates? = null
    private var loop: Job? = null
    private val warden: Warden get() = (application as WardenApp).warden

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notices.channels(this)
        val ongoing = NotificationCompat.Builder(this, Notices.CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_warden)
            .setContentTitle("Watching for sign-in requests")
            .setContentText("Warden asks you here when a device wants to sign in with \"Log in with device\".")
            .setOngoing(true).setSilent(true).setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(Notices.openApp(this))
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(Notices.ID_SERVICE, ongoing, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING)
        else startForeground(Notices.ID_SERVICE, ongoing)
        if (!warden.approvalsOn || !warden.signedIn) { stopSelf(); return START_NOT_STICKY }
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_STICKY
    }

    private suspend fun run() {
        var backoff = 5_000L
        scope.launch { while (true) { check(); delay(CHECK_EVERY_MS) } }
        while (warden.approvalsOn && warden.signedIn) {
            val closed = kotlinx.coroutines.CompletableDeferred<Unit>()
            runCatching {
                val url = warden.liveUpdatesUrl()
                live?.close()
                live = LiveUpdates(com.williamsfyi.warden.api.VaultwardenApi.defaultClient(), onUpdate = { type, _ ->
                    if (type == LiveUpdates.AUTH_REQUEST) scope.launch { check() }
                    if (type == LiveUpdates.LOG_OUT) scope.launch { stopSelf() }
                }, onClosed = { closed.complete(Unit) }).also { it.open(url) }
                backoff = 5_000L
            }.onFailure { closed.complete(Unit) }
            closed.await()
            // Reconnect (with a fresh token) after a pause that grows while the server can't be reached.
            delay(backoff); backoff = (backoff * 2).coerceAtMost(5 * 60_000L)
        }
        stopSelf()
    }

    private val shown = HashSet<String>()

    private suspend fun check() {
        val requests = runCatching { warden.authRequests() }.getOrNull() ?: return
        val words = Words.get(this)
        for (r in requests) if (shown.add(r.id)) Notices.request(this, r, warden.fingerprintOf(r, words), warden.canApprove)
        // Requests answered elsewhere or expired: take their notifications away.
        val live = requests.map { it.id }.toSet()
        shown.filter { it !in live }.forEach { Notices.cancel(this, it); shown.remove(it) }
    }

    override fun onDestroy() { live?.close(); scope.cancel(); super.onDestroy() }

    companion object {
        private const val CHECK_EVERY_MS = 3 * 60_000L

        /** Starts or stops the service to match the setting. */
        fun sync(context: Context) {
            val w = (context.applicationContext as WardenApp).warden
            val i = Intent(context, ApprovalService::class.java)
            if (w.approvalsOn && w.signedIn) runCatching { androidx.core.content.ContextCompat.startForegroundService(context, i) }
            else context.stopService(i)
        }
    }
}

/** Approve / Deny from the notification (or the watch mirroring it). */
class ApprovalReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(Notices.EXTRA_ID) ?: return
        val approve = intent.action == Notices.ACTION_APPROVE
        val pending = goAsync()
        val warden = (context.applicationContext as WardenApp).warden
        CoroutineScope(Dispatchers.Main).launch {
            try {
                warden.answerAuthRequest(id, approve)
                Notices.answered(context, id, if (approve) "Sign-in approved" else "Sign-in denied",
                    if (approve) "The device is signing in now." else "The device wasn't let in. If that wasn't you, change your master password.")
            } catch (e: Exception) {
                Notices.answered(context, id, if (approve) "Couldn't approve" else "Couldn't deny", e.message ?: "Try again in Warden.", openApp = true)
            } finally { pending.finish() }
        }
    }
}

/** Restarts the service after the phone restarts or Warden updates. */
class ApprovalBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) ApprovalService.sync(context)
    }
}

object Notices {
    const val CHANNEL_SERVICE = "approvals-service"
    const val CHANNEL_REQUESTS = "signin-requests"
    const val ID_SERVICE = 4100
    const val ACTION_APPROVE = "com.williamsfyi.warden.APPROVE_SIGNIN"
    const val ACTION_DENY = "com.williamsfyi.warden.DENY_SIGNIN"
    const val EXTRA_ID = "requestId"

    fun channels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL_SERVICE, "Watching for sign-ins", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Shown while Warden watches for sign-in requests. You can hide it here." })
        nm.createNotificationChannel(NotificationChannel(CHANNEL_REQUESTS, "Sign-in requests", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "A device asks to sign in to your vault with \"Log in with device\"."; enableVibration(true) })
    }

    fun openApp(c: Context, approvals: Boolean = false): PendingIntent = PendingIntent.getActivity(c, if (approvals) 2 else 1,
        Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("approvals", approvals),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun action(c: Context, action: String, id: String) = PendingIntent.getBroadcast(c, (action + id).hashCode(),
        Intent(c, ApprovalReceiver::class.java).setAction(action).putExtra(EXTRA_ID, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun nid(id: String) = 5000 + (id.hashCode() and 0xFFFF)

    fun request(c: Context, r: AuthRequest, fingerprint: String?, canApprove: Boolean) {
        if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val where = listOf(r.device, r.ip.takeIf { it.isNotBlank() }).filterNotNull().joinToString(" · ")
        val body = buildString {
            append("$where wants to sign in to your vault.")
            fingerprint?.let { append("\nFingerprint: $it") }
            if (!canApprove) append("\nUnlock Warden to approve.")
        }
        val approve = NotificationCompat.Action.Builder(R.drawable.ic_stat_warden, "Approve", action(c, ACTION_APPROVE, r.id)).build()
        val deny = NotificationCompat.Action.Builder(R.drawable.ic_stat_warden, "Deny", action(c, ACTION_DENY, r.id)).build()
        val left = Duration.between(Instant.now(), r.created.plus(AuthRequest.LIFETIME)).toMillis().coerceAtLeast(10_000)
        val n = NotificationCompat.Builder(c, CHANNEL_REQUESTS)
            .setSmallIcon(R.drawable.ic_stat_warden)
            .setContentTitle("Are you trying to sign in?")
            .setContentText(where)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(openApp(c, approvals = true))
            .setTimeoutAfter(left)
            .setAutoCancel(true)
            .apply { if (canApprove) addAction(approve) }
            .addAction(deny)
            // Watches (Pebble, Wear OS) get the same two buttons.
            .extend(NotificationCompat.WearableExtender().apply { if (canApprove) addAction(approve); addAction(deny) })
            .build()
        NotificationManagerCompat.from(c).notify(nid(r.id), n)
    }

    fun answered(c: Context, id: String, title: String, text: String, openApp: Boolean = false) {
        if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val n = NotificationCompat.Builder(c, CHANNEL_REQUESTS)
            .setSmallIcon(R.drawable.ic_stat_warden).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSilent(true).setAutoCancel(true).setTimeoutAfter(60_000)
            .apply { if (openApp) setContentIntent(openApp(c, approvals = true)) }
            .build()
        NotificationManagerCompat.from(c).notify(nid(id), n)
    }

    fun cancel(c: Context, id: String) = NotificationManagerCompat.from(c).cancel(nid(id))
}
