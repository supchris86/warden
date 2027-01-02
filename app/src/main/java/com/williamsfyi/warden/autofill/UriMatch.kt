/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.autofill

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Whether a saved login address belongs to a web page, the way Bitwarden decides it. Each saved address has a match
 * setting; left on the default it's "Base domain": login.example.com, www.example.com and example.com are the same
 * site, while example.co.uk and other.co.uk are not (the public suffix list decides where the site's own name starts).
 */
object UriMatch {
    const val DOMAIN = 0
    const val HOST = 1
    const val STARTS_WITH = 2
    const val EXACT = 3
    const val REGEX = 4
    const val NEVER = 5

    /** The host of an address, with or without a scheme ("example.com", "https://login.example.com/path"). */
    fun host(address: String): String? {
        val s = address.trim().ifEmpty { return null }
        val url = (if ("://" in s) s else "https://$s").toHttpUrlOrNull() ?: return null
        return url.host.lowercase().trimEnd('.').ifEmpty { null }
    }

    /** The site's own name with its public suffix: mail.google.com → google.com, a.b.example.co.uk → example.co.uk. */
    fun baseDomain(host: String): String {
        val h = host.lowercase().trimEnd('.')
        return "https://$h".toHttpUrlOrNull()?.topPrivateDomain() ?: h // IP addresses, localhost and single names stay as they are
    }

    /**
     * [saved] is the login's address, [match] its match setting (null: the account's default, Base domain), and
     * [pageDomain] the host of the page being filled. Android only tells an autofill service the page's host, not its
     * full address, so "Starts with" and "Exact" compare the host and the path is not checked.
     */
    fun matches(saved: String, match: Int?, pageDomain: String): Boolean {
        val page = pageDomain.lowercase().trimEnd('.')
        return when (match ?: DOMAIN) {
            NEVER -> false
            REGEX -> runCatching { Regex(saved.trim(), RegexOption.IGNORE_CASE).containsMatchIn("https://$page/") }.getOrDefault(false)
            HOST, EXACT, STARTS_WITH -> host(saved)?.let { it.removePrefix("www.") == page.removePrefix("www.") } == true
            else -> host(saved)?.let { baseDomain(it) == baseDomain(page) } == true
        }
    }
}
