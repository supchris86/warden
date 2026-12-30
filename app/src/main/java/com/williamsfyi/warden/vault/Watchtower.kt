/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.vault

import android.content.Context
import com.williamsfyi.warden.api.TailscaleDns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Watchtower (as in 1Password): everything Password health finds, plus sites that offer 2-step login you haven't
 * turned on, sites saved with http://, cards about to expire and duplicate logins, rolled into one score.
 */
object Watchtower {
    class Report(
        val score: Int,
        val logins: Int,
        val exposed: Map<String, Int>,
        val reused: Map<String, List<VaultItem>>,
        val weak: List<VaultItem>,
        val inactive2fa: List<VaultItem>,
        val unsecured: List<VaultItem>,
        val expiring: List<Pair<VaultItem, String>>,
        val duplicates: List<List<VaultItem>>,
        /** Sites that had a breach after the password was last changed, with the breach. */
        val compromised: List<Pair<VaultItem, Breach>> = emptyList(),
        /** Logins on sites that take passkeys, where the item has none yet. */
        val passkeysAvailable: List<VaultItem> = emptyList(),
    ) {
        val label: String get() = when { score >= 90 -> "Excellent"; score >= 75 -> "Good"; score >= 50 -> "Fair"; else -> "Needs work" }
    }

    /**
     * [exposed]: Have I Been Pwned counts by item id, when checked. [twoFactorSites]: domains that offer authenticator
     * codes (2fa.directory), when loaded. [today]: year and month, for expiring cards.
     */
    fun report(items: List<VaultItem>, exposed: Map<String, Int> = emptyMap(), twoFactorSites: Set<String> = emptySet(),
               today: Pair<Int, Int> = java.time.YearMonth.now().let { it.year to it.monthValue },
               breaches: List<Breach> = emptyList(), passkeySites: Set<String> = emptySet()): Report {
        val live = items.filter { !it.deleted }
        val health = Health.local(live)
        val logins = live.filter { it.type == ItemType.LOGIN }
        val inactive = if (twoFactorSites.isEmpty()) emptyList() else logins.filter { l ->
            l.login?.totp.isNullOrEmpty() && (l.login?.passkeys ?: 0) == 0 && l.host?.let { offers2fa(it, twoFactorSites) } == true
        }
        val unsecured = logins.filter { l -> l.login?.uris.orEmpty().any { isInsecure(it.uri) } }
        val expiring = live.filter { it.type == ItemType.CARD }.mapNotNull { c -> expiry(c, today)?.let { c to it } }
        val dups = logins.filter { !it.login?.username.isNullOrEmpty() && it.host != null }
            .groupBy { (it.host!!.removePrefix("www.") + "\u0000" + it.login!!.username!!.lowercase()) }
            .values.filter { it.size > 1 }

        val compromised = logins.mapNotNull { l -> compromisedBy(l, breaches)?.let { l to it } }
        val passkeys = if (passkeySites.isEmpty()) emptyList() else logins.filter { l ->
            (l.login?.passkeys ?: 0) == 0 && l.host?.let { offers2fa(it, passkeySites) } == true
        }
        val compromisedIds = compromised.map { it.first.id }.toSet()

        // Each login loses at most one point: exposed counts fully, reused and weak most of the way, the rest a little.
        val reusedIds = health.reused.values.flatten().map { it.id }.toSet()
        val weakIds = health.weak.map { it.id }.toSet()
        val inactiveIds = inactive.map { it.id }.toSet()
        val unsecuredIds = unsecured.map { it.id }.toSet()
        val penalty = logins.sumOf { l ->
            var p = 0.0
            if (l.id in exposed) p += 1.0
            if (l.id in compromisedIds) p += 0.6
            if (l.id in reusedIds) p += 0.6
            if (l.id in weakIds) p += 0.6
            if (l.id in inactiveIds) p += 0.25
            if (l.id in unsecuredIds) p += 0.25
            p.coerceAtMost(1.0)
        } + expiring.size * 0.25
        val score = if (logins.isEmpty()) 100 else (100 * (1 - penalty / logins.size)).coerceIn(0.0, 100.0).roundToInt()
        return Report(score, logins.size, exposed, health.reused, health.weak, inactive, unsecured, expiring, dups, compromised, passkeys)
    }

    /** http:// on a public address (a local server or a router on the home network is fine). */
    fun isInsecure(uri: String): Boolean {
        if (!uri.trim().startsWith("http://", ignoreCase = true)) return false
        val host = runCatching { java.net.URI(uri.trim()).host?.lowercase() }.getOrNull() ?: return false
        return !(host == "localhost" || host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa") || host.endsWith(".ts.net") ||
            host.startsWith("10.") || host.startsWith("192.168.") || Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(host) ||
            host.startsWith("100.") || host.startsWith("127.") || !host.contains('.'))
    }

    fun offers2fa(host: String, sites: Set<String>): Boolean {
        var h = host.lowercase().removePrefix("www.")
        while (true) {
            if (h in sites) return true
            val dot = h.indexOf('.')
            if (dot < 0 || h.indexOf('.', dot + 1) < 0) return false
            h = h.substring(dot + 1)
        }
    }

    /** "Expired" or "Expires 03/2027" for a card ending within two months; null otherwise or when it has no date. */
    fun expiry(card: VaultItem, today: Pair<Int, Int>): String? {
        val m = card.card?.expMonth?.trim()?.toIntOrNull() ?: return null
        var y = card.card.expYear?.trim()?.toIntOrNull() ?: return null
        if (y < 100) y += 2000
        val months = (y - today.first) * 12 + (m - today.second)
        return when {
            months < 0 -> "Expired"
            months <= 2 -> "Expires ${"%02d".format(m)}/$y"
            else -> null
        }
    }

    // ----- Compromised websites: Have I Been Pwned's public list of breaches -----

    data class Breach(val name: String, val domain: String, val added: java.time.Instant)

    /** The newest breach of [login]'s site that came out after its password was last changed (or saved). */
    fun compromisedBy(login: VaultItem, breaches: List<Breach>): Breach? {
        val host = login.host ?: return null
        val changed = listOfNotNull(login.login?.passwordRevisionDate, login.creationDate, login.revisionDate)
            .firstNotNullOfOrNull { runCatching { java.time.Instant.parse(it) }.getOrNull() } ?: return null
        val sites = breaches.filter { it.domain.isNotEmpty() && offers2fa(host, setOf(it.domain)) }
        return sites.filter { it.added.isAfter(changed) }.maxByOrNull { it.added }
    }

    private const val BREACHES = "https://haveibeenpwned.com/api/v3/breaches"
    private const val PASSKEYS = "https://passkeys-api.2fa.directory/v1/supported.json"

    /** Have I Been Pwned's list of breached sites (the whole public list, once a week; nothing is sent about you). */
    fun breaches(context: Context): List<Breach> = runCatching { parseBreaches(cached(context, "hibp-breaches.json", BREACHES, '[')) }.getOrDefault(emptyList())

    /** Passkeys Directory's list of sites that take passkeys (once a week). */
    fun passkeySites(context: Context): Set<String> = runCatching {
        val o = org.json.JSONObject(cached(context, "passkeys-directory.json", PASSKEYS, '{'))
        o.keys().asSequence().map { it.lowercase() }.toSet()
    }.getOrDefault(emptySet())

    internal fun parseBreaches(json: String): List<Breach> {
        val a = JSONArray(json)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            if (o.optBoolean("IsFabricated") || o.optBoolean("IsSpamList") || !o.optBoolean("IsVerified", true)) return@mapNotNull null
            val added = runCatching { java.time.Instant.parse(o.optString("AddedDate")) }.getOrNull() ?: return@mapNotNull null
            Breach(o.optString("Title").ifEmpty { o.optString("Name") }, o.optString("Domain").lowercase(), added)
        }
    }

    private fun cached(context: Context, name: String, url: String, first: Char): String {
        val file = File(context.cacheDir, name)
        val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < 7L * 24 * 60 * 60 * 1000
        if (!fresh) runCatching {
            http.newCall(Request.Builder().url(url).header("User-Agent", "Warden-Android").build()).execute().use { r ->
                if (r.isSuccessful) r.body?.string()?.takeIf { it.trimStart().startsWith(first) }?.let { file.writeText(it) }
            }
        }
        return file.readText()
    }

    // ----- 2fa.directory: the public list of sites with authenticator-app 2-step login -----

    private const val TOTP_LIST = "https://api.2fa.directory/v3/totp.json"
    private val http = OkHttpClient.Builder().dns(TailscaleDns).connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    /** The list, downloaded at most once a week (the whole list: nothing about your vault leaves the phone). */
    fun twoFactorSites(context: Context): Set<String> {
        val file = File(context.cacheDir, "2fa-directory.json")
        val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < 7L * 24 * 60 * 60 * 1000
        if (!fresh) runCatching {
            http.newCall(Request.Builder().url(TOTP_LIST).build()).execute().use { r ->
                if (r.isSuccessful) r.body?.string()?.takeIf { it.startsWith("[") }?.let { file.writeText(it) }
            }
        }
        return runCatching { parseDirectory(file.readText()) }.getOrDefault(emptySet())
    }

    internal fun parseDirectory(json: String): Set<String> {
        val out = HashSet<String>()
        val a = JSONArray(json)
        for (i in 0 until a.length()) {
            val o = a.optJSONArray(i)?.optJSONObject(1) ?: continue
            o.optString("domain").takeIf { it.isNotEmpty() }?.let { out.add(it.lowercase()) }
            o.optJSONArray("additional-domains")?.let { d -> for (j in 0 until d.length()) out.add(d.optString(j).lowercase()) }
        }
        return out
    }
}
