/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden

import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner

class WardenApp : Application() {
    lateinit var warden: Warden
        private set

    override fun onCreate() {
        super.onCreate()
        com.williamsfyi.warden.api.ClientCerts.init(this)
        warden = Warden(this)
        // The auto-lock timer runs while Warden is in the background.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = warden.onForeground()
            override fun onStop(owner: LifecycleOwner) = warden.onBackground()
        })
    }
}

/** Copies a value, marked sensitive (kept out of the clipboard preview), and clears it again after a while. */
object SecretClipboard {
    private val main = Handler(Looper.getMainLooper())
    private var clear: Runnable? = null

    fun copy(context: Context, label: String, value: String, sensitive: Boolean, clearAfterSeconds: Int) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(label, value)
        if (sensitive) clip.description.extras = PersistableBundle().apply {
            if (Build.VERSION.SDK_INT >= 33) putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            else putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
        cm.setPrimaryClip(clip)
        clear?.let(main::removeCallbacks)
        if (sensitive && clearAfterSeconds > 0) {
            val r = Runnable {
                val now = runCatching { cm.primaryClip?.getItemAt(0)?.text?.toString() }.getOrNull()
                if (now == value) {
                    if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip() else cm.setPrimaryClip(ClipData.newPlainText("", ""))
                }
            }
            clear = r
            main.postDelayed(r, clearAfterSeconds * 1000L)
        }
    }
}
