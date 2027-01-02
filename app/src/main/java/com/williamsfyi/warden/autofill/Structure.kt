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
    /** Name, email, phone and address boxes (a form that isn't a sign-in), with the identity value each one takes. */
    val identityFields: List<Pair<AutofillId, String>> = emptyList(),
) {
    val isIdentity get() = identityFields.isNotEmpty()

    /** This target with [focused] as its password field, unless Warden already knows what that box is (see [manual]). */
    fun withFocused(focused: AutofillId?): FillTarget {
        if (focused == null || focused in allIds) return this
        if (isIdentity) return FillTarget(packageName, webDomain, emptyList(), listOf(focused), null, null)
        return FillTarget(packageName, webDomain, usernameIds, listOf(focused) + passwordIds, usernameValue, passwordValue)
    }
    val isEmpty get() = usernameIds.isEmpty() && passwordIds.isEmpty() && identityFields.isEmpty()
    val allIds get() = usernameIds + passwordIds + identityFields.map { it.first }

    /** What a new login for this screen is called and which address it's saved under. */
    val label: String get() = webDomain?.removePrefix("www.") ?: packageName
    val uri: String get() = webDomain?.let { "https://${it.removePrefix("www.")}" } ?: "androidapp://$packageName"

    /** Logins that belong to this screen: the same site for web pages (see [UriMatch]), the app's id for apps. */
    fun matches(items: List<VaultItem>): List<VaultItem> = items.filter { it.type == ItemType.LOGIN && it.active && matches(it) }

    fun matches(item: VaultItem): Boolean {
        val uris = item.login?.uris.orEmpty()
        val domain = webDomain?.lowercase()?.removePrefix("www.")
        return uris.any { u ->
            val s = u.uri.trim()
            if (s.startsWith("androidapp://")) return@any domain == null && s.removePrefix("androidapp://").trimEnd('/') == packageName
            if (domain == null) return@any false
            // Bitwarden's matching: the same site by default (login.example.com fills on www.example.com), or the
            // address's own match setting (host, exact, regular expression, never)
            UriMatch.matches(s, u.match, domain)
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
            val identity = ArrayList<Pair<AutofillId, String>>()

            fun visit(n: AssistStructure.ViewNode) {
                n.webDomain?.takeIf { it.isNotBlank() }?.let { if (domain == null) domain = it }
                val id = n.autofillId
                if (id != null && n.autofillType == View.AUTOFILL_TYPE_TEXT && n.visibility == View.VISIBLE) {
                    identityKey(n)?.let { identity.add(id to it) }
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
            // A form with no password box and real identity boxes (a name or an address, not just an email) is filled from
            // an identity instead of a login.
            val identityForm = passwords.isEmpty() && identity.size >= 2 && identity.any { it.second !in LOGINISH }
            if (identityForm) return FillTarget(pkg, domain, emptyList(), emptyList(), null, null, identity)
            return FillTarget(pkg, domain, users, passwords, userValue?.takeIf { it.isNotBlank() }, passwordValue?.takeIf { it.isNotEmpty() })
        }

        /**
         * A fill you asked for yourself: a keyboard's Fill password button (WM Keyboard's, for one) or a text box's own
         * Autofill menu item. Android sends it for whatever box has focus, even one that doesn't look like a sign-in field.
         * That box is taken as the password field (it's where you asked for one), next to any username Warden found;
         * a box Warden already understood (a username, a password, an address) keeps its part.
         */
        fun manual(structure: AssistStructure, focused: AutofillId?): FillTarget = from(structure).withFocused(focused)

        /** Identity values that a sign-in screen also asks for, so they alone don't make a form an identity form. */
        private val LOGINISH = setOf("email", "username", "phone")

        /** Android's autofill hints (and androidx's HintConstants) → the identity value they take. */
        private val HINT_KEYS = mapOf(
            "name" to "fullName", "personname" to "fullName", "persongivenname" to "firstName", "personfamilyname" to "lastName",
            "personmiddlename" to "middleName", "personnameprefix" to "title", "emailaddress" to "email", "phone" to "phone",
            "phonenumber" to "phone", "phonenational" to "phone", "postaladdress" to "street", "postaladdressstreetaddress" to "street",
            "postaladdressextendedaddress" to "address2", "postaladdresslocality" to "city", "postaladdressregion" to "state",
            "postaladdresscountry" to "country", "postalcode" to "postalCode", "extendedpostalcode" to "postalCode",
        )

        /** HTML autocomplete tokens → the identity value they take. */
        private val AUTOCOMPLETE_KEYS = mapOf(
            "name" to "fullName", "given-name" to "firstName", "family-name" to "lastName", "additional-name" to "middleName",
            "honorific-prefix" to "title", "email" to "email", "tel" to "phone", "tel-national" to "phone", "street-address" to "street",
            "address-line1" to "address1", "address-line2" to "address2", "address-line3" to "address3", "address-level2" to "city",
            "address-level1" to "state", "postal-code" to "postalCode", "country" to "country", "country-name" to "country",
            "organization" to "company", "username" to "username",
        )

        /** Words in a box's id, name or hint → the identity value (checked in this order). */
        private val WORD_KEYS = listOf(
            listOf("firstname", "first_name", "first-name", "fname", "givenname", "given_name", "forename") to "firstName",
            listOf("lastname", "last_name", "last-name", "lname", "surname", "familyname", "family_name") to "lastName",
            listOf("middlename", "middle_name") to "middleName",
            listOf("fullname", "full_name", "yourname") to "fullName",
            listOf("address2", "address_2", "addressline2", "address_line_2", "apartment", "suite") to "address2",
            listOf("address1", "address_1", "addressline1", "address_line_1", "street") to "address1",
            listOf("city", "town", "locality", "suburb") to "city",
            listOf("state", "province", "region", "county") to "state",
            listOf("zip", "postcode", "postal") to "postalCode",
            listOf("country") to "country",
            listOf("company", "organization", "organisation", "business") to "company",
            listOf("phone", "mobile", "telephone", "cell") to "phone",
            listOf("email", "e-mail") to "email",
            listOf("address") to "street",
        )

        /** Which identity value a box takes, or null. */
        internal fun identityKey(n: AssistStructure.ViewNode): String? {
            val hints = n.autofillHints?.map { it.lowercase().replace("_", "") }.orEmpty()
            hints.firstNotNullOfOrNull { HINT_KEYS[it] }?.let { return it }
            if (hints.any { it.contains("password") || it.contains("creditcard") || it.contains("otp") }) return null
            val html = n.htmlInfo
            fun attr(name: String) = html?.attributes?.firstOrNull { it.first == name }?.second?.lowercase()
            attr("autocomplete")?.split(' ')?.firstNotNullOfOrNull { AUTOCOMPLETE_KEYS[it] }?.let { return it }
            if (attr("type") in setOf("password", "hidden", "submit", "button", "checkbox", "radio", "search")) return null
            val cls = n.inputType and InputType.TYPE_MASK_CLASS
            val variation = n.inputType and InputType.TYPE_MASK_VARIATION
            if (cls == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) return null
            if (cls == InputType.TYPE_CLASS_PHONE) return "phone"
            if (cls == InputType.TYPE_CLASS_TEXT && variation == InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS) return "street"
            if (cls == InputType.TYPE_CLASS_TEXT && variation == InputType.TYPE_TEXT_VARIATION_PERSON_NAME) return "fullName"
            val words = listOfNotNull(n.idEntry, n.hint, attr("name"), attr("id"), attr("placeholder")).joinToString(" ").lowercase()
            if (words.isBlank() || IGNORE.any { it in words && it != "zip" && it != "postal" }) return null
            return WORD_KEYS.firstOrNull { (ws, _) -> ws.any { it in words } }?.second
        }

        /** What an identity puts in a box that takes [key]. */
        fun identityValue(byKey: Map<String, String>, key: String): String? = when (key) {
            "fullName" -> listOfNotNull(byKey["firstName"], byKey["middleName"], byKey["lastName"]).joinToString(" ").ifBlank { null }
            "street" -> listOfNotNull(byKey["address1"], byKey["address2"], byKey["address3"]).joinToString(", ").ifBlank { null }
            else -> byKey[key]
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
