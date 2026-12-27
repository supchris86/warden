/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.autofill

import android.app.assist.AssistStructure
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import com.williamsfyi.warden.vault.ItemType
import com.williamsfyi.warden.vault.VaultItem
import com.williamsfyi.warden.vault.hostOf

/** The sign-in fields Warden found on a screen, and where the screen is from (an app or a web site). */
class FillTarget(
    val packageName: String,
    val webDomain: String?,
    val usernameIds: List<AutofillId>,
    val passwordIds: List<AutofillId>,
    val usernameValue: String?,
    val passwordValue: String?,
) {
    val isEmpty get() = usernameIds.isEmpty() && passwordIds.isEmpty()
    val allIds get() = usernameIds + passwordIds

    /** What a new login for this screen is called and which address it's saved under. */
    val label: String get() = webDomain?.removePrefix("www.") ?: packageName
    val uri: String get() = webDomain?.let { "https://${it.removePrefix("www.")}" } ?: "androidapp://$packageName"

    /** Logins that belong to this screen: same site (or a subdomain of it) for web pages, the app's id for apps. */
    fun matches(items: List<VaultItem>): List<VaultItem> = items.filter { it.type == ItemType.LOGIN && !it.deleted && matches(it) }

    fun matches(item: VaultItem): Boolean {
        val uris = item.login?.uris.orEmpty()
        val domain = webDomain?.lowercase()?.removePrefix("www.")
        return uris.any { u ->
            val s = u.uri.trim()
            if (s.startsWith("androidapp://")) return@any domain == null && s.removePrefix("androidapp://").trimEnd('/') == packageName
            if (domain == null) return@any false
            val h = hostOf(s)?.lowercase() ?: return@any false
            domain == h || domain.endsWith(".$h") || h.endsWith(".$domain")
        }
    }

    companion object {
        /** Browsers: their own fields aren't sign-in fields; the page's are. */
        private val PASSWORD_HINTS = listOf("password", "passwd", "pwd", "pass", "pin", "secret", "contraseña", "passwort")
        private val USER_HINTS = listOf("user", "email", "e-mail", "login", "account", "phone", "username", "identifier", "userid", "mail")
        private val IGNORE = listOf("search", "captcha", "otp", "code", "zip", "postal", "promo", "coupon", "amount")

        fun from(structure: AssistStructure): FillTarget {
            val pkg = structure.activityComponent?.packageName ?: ""
            var domain: String? = null
            val users = ArrayList<AutofillId>(); val passwords = ArrayList<AutofillId>()
            var userValue: String? = null; var passwordValue: String? = null
            val candidates = ArrayList<Pair<AutofillId, AssistStructure.ViewNode>>()

            fun visit(n: AssistStructure.ViewNode) {
                n.webDomain?.takeIf { it.isNotBlank() }?.let { if (domain == null) domain = it }
                val id = n.autofillId
                if (id != null && n.autofillType == View.AUTOFILL_TYPE_TEXT && n.visibility == View.VISIBLE) {
                    when (kind(n)) {
                        Kind.PASSWORD -> { passwords.add(id); if (passwordValue == null) passwordValue = n.autofillValue?.takeIf { it.isText }?.textValue?.toString() }
                        Kind.USER -> { users.add(id); if (userValue == null) userValue = n.autofillValue?.takeIf { it.isText }?.textValue?.toString() }
                        Kind.TEXT -> candidates.add(id to n)
                        Kind.NONE -> Unit
                    }
                }
                for (i in 0 until n.childCount) visit(n.getChildAt(i))
            }
            for (i in 0 until structure.windowNodeCount) visit(structure.getWindowNodeAt(i).rootViewNode)
            // A plain text box just before the password box is usually the username.
            if (users.isEmpty() && passwords.isNotEmpty() && candidates.isNotEmpty()) {
                val (id, n) = candidates.last()
                users.add(id); userValue = n.autofillValue?.takeIf { it.isText }?.textValue?.toString()
            }
            return FillTarget(pkg, domain, users, passwords, userValue?.takeIf { it.isNotBlank() }, passwordValue?.takeIf { it.isNotEmpty() })
        }

        private enum class Kind { USER, PASSWORD, TEXT, NONE }

        private fun kind(n: AssistStructure.ViewNode): Kind {
            val hints = n.autofillHints?.map { it.lowercase() }.orEmpty()
            if (hints.any { it.contains("password") }) return Kind.PASSWORD
            if (hints.any { it == View.AUTOFILL_HINT_USERNAME.lowercase() || it == View.AUTOFILL_HINT_EMAIL_ADDRESS.lowercase() || it.contains("username") || it.contains("email") }) return Kind.USER
            if (hints.isNotEmpty() && hints.none { it.contains("user") || it.contains("login") }) return Kind.NONE
            val html = n.htmlInfo
            val htmlType = html?.attributes?.firstOrNull { it.first == "type" }?.second?.lowercase()
            if (html != null && html.tag.equals("input", true)) {
                when (htmlType) {
                    "password" -> return Kind.PASSWORD
                    "email" -> return Kind.USER
                    "hidden", "submit", "button", "checkbox", "radio", "search", "number", "tel" -> return Kind.NONE
                }
            }
            val variation = n.inputType and InputType.TYPE_MASK_VARIATION
            val cls = n.inputType and InputType.TYPE_MASK_CLASS
            if (cls == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)) return Kind.PASSWORD
            if (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return Kind.PASSWORD
            val words = listOfNotNull(n.idEntry, n.hint, html?.attributes?.firstOrNull { it.first == "name" }?.second,
                html?.attributes?.firstOrNull { it.first == "id" }?.second, html?.attributes?.firstOrNull { it.first == "autocomplete" }?.second)
                .joinToString(" ").lowercase()
            if (IGNORE.any { it in words }) return Kind.NONE
            if (PASSWORD_HINTS.any { it in words } && "new" !in words.split(' ').take(1)) return Kind.PASSWORD
            if (cls == InputType.TYPE_CLASS_TEXT && variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS) return Kind.USER
            if (USER_HINTS.any { it in words }) return Kind.USER
            if (cls == InputType.TYPE_CLASS_TEXT || (html != null && (htmlType == null || htmlType == "text"))) return Kind.TEXT
            return Kind.NONE
        }
    }
}
