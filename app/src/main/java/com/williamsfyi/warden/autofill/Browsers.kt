/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.autofill

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Chrome (since 135) and Brave (since 1.81) only pass web pages to an autofill service like Warden once you choose
 * Settings → Autofill services → Autofill using another service in the browser; until then they use their own password
 * manager. Each tells other apps whether that's on (a content provider), and opens that settings page for us.
 */
object Browsers {
    data class Browser(val name: String, val pkg: String)

    val SUPPORTED = listOf(
        Browser("Chrome", "com.android.chrome"),
        Browser("Chrome Beta", "com.chrome.beta"),
        Browser("Chrome Dev", "com.chrome.dev"),
        Browser("Chrome Canary", "com.chrome.canary"),
        Browser("Brave", "com.brave.browser"),
        Browser("Brave Beta", "com.brave.browser_beta"),
        Browser("Brave Nightly", "com.brave.browser_nightly"),
    )

    enum class State { ON, OFF, UNKNOWN }

    fun installed(context: Context): List<Browser> = SUPPORTED.filter { b ->
        runCatching { context.packageManager.getPackageInfo(b.pkg, 0); true }.getOrDefault(false)
    }

    /** Whether [b] passes pages to autofill services; UNKNOWN when the browser is too old to say. */
    fun state(context: Context, b: Browser): State = runCatching {
        val uri = Uri.Builder().scheme(ContentResolver.SCHEME_CONTENT).authority(b.pkg + ".AutofillThirdPartyModeContentProvider")
            .path("autofill_third_party_mode").build()
        context.contentResolver.query(uri, arrayOf("autofill_third_party_state"), null, null, null)?.use { c ->
            if (c.moveToFirst()) (if (c.getInt(0) == 1) State.ON else State.OFF) else State.UNKNOWN
        } ?: State.UNKNOWN
    }.getOrDefault(State.UNKNOWN)

    /** Opens the browser's Autofill services page, where "Autofill using another service" is. */
    fun openSettings(context: Context, b: Browser): Boolean {
        val i = Intent(Intent.ACTION_APPLICATION_PREFERENCES).addCategory(Intent.CATEGORY_DEFAULT)
            .addCategory(Intent.CATEGORY_APP_BROWSER).addCategory(Intent.CATEGORY_PREFERENCE)
            .setPackage(b.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(i) }.isSuccess ||
            runCatching { context.startActivity(context.packageManager.getLaunchIntentForPackage(b.pkg)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    /** Installed browsers that still use their own password manager. */
    fun needingSetup(context: Context): List<Browser> = installed(context).filter { state(context, it) == State.OFF }
}
