/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.accessibility

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast

/**
 * Warden's fallback autofill, for apps that don't support Android's autofill. It does nothing until asked: tap
 * "Fill with Warden" in Quick Settings or the accessibility button, and it looks at the app in front for its sign-in
 * boxes, lets you pick a login (unlocking Warden if needed), and types the username and password in. It never reads
 * other windows, never keeps what it read, and refuses to fill if a different app came to the front meanwhile.
 */
class WardenAccessibilityService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var buttonCallback: Any? = null

    override fun onServiceConnected() {
        instance = this
        if (Build.VERSION.SDK_INT >= 26) {
            val cb = object : AccessibilityButtonController.AccessibilityButtonCallback() {
                override fun onClicked(controller: AccessibilityButtonController) { requestFill() }
            }
            accessibilityButtonController.registerAccessibilityButtonCallback(cb)
            buttonCallback = cb
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** Finds the sign-in boxes in the app in front (after the Quick Settings shade has closed) and opens the picker. */
    fun requestFill() {
        if (Build.VERSION.SDK_INT >= 31) performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        main.postDelayed({
            val root = appRoot()
            val pkg = root?.packageName?.toString()
            if (root == null || pkg == null || pkg == packageName || pkg in IGNORED) {
                toast("Open the app you want to sign in to first, then tap Fill with Warden.")
                return@postDelayed
            }
            val found = Found.scan(root)
            if (found.password == null && found.username == null) { toast("Warden didn't find a username or password box here."); return@postDelayed }
            pending = Pending(pkg, browserDomain(root, pkg))
            startActivity(Intent(this, AccessibilityFillActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                .putExtra(AccessibilityFillActivity.EXTRA_PACKAGE, pkg).putExtra(AccessibilityFillActivity.EXTRA_DOMAIN, pending?.domain))
        }, if (Build.VERSION.SDK_INT >= 31) 450L else 150L)
    }

    /** Types a picked login into the app, once it's back in front. */
    fun fill(username: String?, password: String?) {
        val p = pending ?: return
        pending = null
        main.postDelayed({
            val root = appRoot()
            if (root?.packageName?.toString() != p.packageName) { toast("The app changed, so Warden didn't fill anything in."); return@postDelayed }
            val found = Found.scan(root)
            var any = false
            if (!username.isNullOrEmpty()) found.username?.let { any = setText(it, username) || any }
            if (!password.isNullOrEmpty()) found.password?.let { any = setText(it, password) || any }
            if (!any) toast("Warden couldn't type into these boxes.")
        }, 500L)
    }

    private fun setText(node: AccessibilityNodeInfo, text: String): Boolean {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    /** The root of the app window in front (not the system bars, keyboard or Quick Settings). */
    private fun appRoot(): AccessibilityNodeInfo? {
        val ws = runCatching { windows }.getOrNull().orEmpty()
        ws.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }?.root?.let { return it }
        ws.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }?.root?.let { return it }
        return rootInActiveWindow?.takeIf { it.packageName?.toString() !in IGNORED }
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    /** The username and password boxes on a screen. */
    internal class Found(val username: AccessibilityNodeInfo?, val password: AccessibilityNodeInfo?) {
        companion object {
            fun scan(root: AccessibilityNodeInfo): Found {
                val boxes = ArrayList<AccessibilityNodeInfo>()
                fun visit(n: AccessibilityNodeInfo?, depth: Int) {
                    if (n == null || depth > 40) return
                    if (n.isEditable && n.isVisibleToUser) boxes.add(n)
                    for (i in 0 until n.childCount) visit(n.getChild(i), depth + 1)
                }
                visit(root, 0)
                val pw = boxes.indexOfFirst { it.isPassword }
                val user = if (pw > 0) boxes.subList(0, pw).lastOrNull { !it.isPassword } else if (pw < 0) boxes.firstOrNull { looksLikeUser(it) } else null
                return Found(user, if (pw >= 0) boxes[pw] else null)
            }

            private fun looksLikeUser(n: AccessibilityNodeInfo): Boolean {
                val words = listOfNotNull(n.viewIdResourceName, n.hintText?.toString(), n.contentDescription?.toString()).joinToString(" ").lowercase()
                return listOf("user", "email", "login", "account", "phone").any { it in words }
            }
        }
    }

    private class Pending(val packageName: String, val domain: String?)

    /** The site open in a browser, read from its address bar (so the right logins come first). */
    private fun browserDomain(root: AccessibilityNodeInfo, pkg: String): String? {
        val id = BROWSER_URL_BARS[pkg] ?: return null
        val text = root.findAccessibilityNodeInfosByViewId("$pkg:id/$id").firstOrNull()?.text?.toString()?.trim() ?: return null
        val host = runCatching { java.net.URI(if ("://" in text) text else "https://$text").host }.getOrNull()
        return host?.takeIf { '.' in it }
    }

    companion object {
        @Volatile var instance: WardenAccessibilityService? = null
            private set
        @Volatile private var pending: Pending? = null

        private val IGNORED = setOf("com.android.systemui", "com.google.android.apps.nexuslauncher", "com.android.launcher3", "com.sec.android.app.launcher")
        private val BROWSER_URL_BARS = mapOf(
            "com.android.chrome" to "url_bar", "com.chrome.beta" to "url_bar", "com.brave.browser" to "url_bar",
            "com.microsoft.emmx" to "url_bar", "com.vivaldi.browser" to "url_bar", "com.opera.browser" to "url_field",
            "org.mozilla.firefox" to "mozac_browser_toolbar_url_view", "org.mozilla.fenix" to "mozac_browser_toolbar_url_view",
            "com.sec.android.app.sbrowser" to "location_bar_edit_text", "com.duckduckgo.mobile.android" to "omnibarTextInput",
        )

        fun isEnabled(context: Context): Boolean {
            val list = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return list.split(':').any { it.equals("${context.packageName}/${WardenAccessibilityService::class.java.name}", true) ||
                it.equals("${context.packageName}/.accessibility.WardenAccessibilityService", true) }
        }

        fun openSettings(context: Context) {
            runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
}
