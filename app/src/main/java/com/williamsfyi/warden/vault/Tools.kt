/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.vault

import com.williamsfyi.warden.api.TailscaleDns
import com.williamsfyi.warden.crypto.WardenCrypto
import okhttp3.OkHttpClient
import okhttp3.Request
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.ln

/**
 * The account's fingerprint phrase: five words that show the account's public key, to compare with what the web
 * vault shows (Settings, My account) when approving a sign-in or confirming an organization member.
 */
object Fingerprint {
    fun phrase(userId: String, publicKey: ByteArray, words: List<String>): String {
        val hash = WardenCrypto.hkdfExpand(WardenCrypto.sha256(publicKey), userId.toByteArray(), 32)
        val perWord = ln(words.size.toDouble()) / ln(2.0)
        var n = ceil(64 / perWord).toInt()
        var number = BigInteger(1, hash)
        val size = BigInteger.valueOf(words.size.toLong())
        val out = ArrayList<String>()
        while (n-- > 0) {
            val (q, r) = number.divideAndRemainder(size)
            out.add(words[r.toInt()])
            number = q
        }
        return out.joinToString("-")
    }
}

/** Usernames for new accounts: a random word, or an email alias (plus addressing or a catch-all domain). */
object Usernames {
    private val random = SecureRandom()

    fun word(words: List<String>, capitalize: Boolean, number: Boolean): String {
        var w = words[random.nextInt(words.size)]
        if (capitalize) w = w.replaceFirstChar { it.uppercase() }
        if (number) w += (1000 + random.nextInt(9000))
        return w
    }

    private fun tag(n: Int = 8): String { val c = "abcdefghijklmnopqrstuvwxyz0123456789"; return (1..n).map { c[random.nextInt(c.length)] }.joinToString("") }

    /** you+abc123xy@example.com */
    fun plus(email: String, website: String? = null): String {
        val at = email.indexOf('@')
        if (at <= 0) return email
        val t = website?.let { hostOf(it)?.substringBefore('.')?.lowercase()?.filter(Char::isLetterOrDigit)?.take(16) }?.takeIf { it.isNotEmpty() } ?: tag()
        return email.substring(0, at) + "+" + t + email.substring(at)
    }

    /** abc123xy@yourdomain.com */
    fun catchAll(domain: String): String = tag() + "@" + domain.trim().removePrefix("@")
}

/** Password health: weak, reused and exposed (found in data breaches) passwords. */
object Health {
    class Report(val weak: List<VaultItem>, val reused: Map<String, List<VaultItem>>, val exposed: Map<String, Int>)

    fun logins(items: List<VaultItem>) = items.filter { it.type == ItemType.LOGIN && !it.deleted && !it.login?.password.isNullOrEmpty() }

    /** A rough score from length and the kinds of character used, with obvious patterns pulled down. */
    fun isWeak(p: String): Boolean {
        val kinds = listOf(p.any { it.isLowerCase() }, p.any { it.isUpperCase() }, p.any { it.isDigit() }, p.any { !it.isLetterOrDigit() }).count { it }
        val pool = (if (p.any { it.isLowerCase() }) 26 else 0) + (if (p.any { it.isUpperCase() }) 26 else 0) +
            (if (p.any { it.isDigit() }) 10 else 0) + (if (p.any { !it.isLetterOrDigit() }) 32 else 0)
        val bits = p.toSet().size.coerceAtMost(p.length) * (ln(pool.coerceAtLeast(2).toDouble()) / ln(2.0))
        val common = p.lowercase().let { l -> COMMON.any { l.contains(it) } }
        return p.length < 8 || bits < 50 || (common && p.length < 14) || (kinds <= 1 && p.length < 16)
    }

    private val COMMON = listOf("password", "123456", "qwerty", "letmein", "welcome", "admin", "iloveyou", "abc123", "111111", "monkey", "dragon")

    fun local(items: List<VaultItem>): Report {
        val l = logins(items)
        val reused = l.groupBy { it.login!!.password!! }.filter { it.value.size > 1 }.mapKeys { it.value.first().id }
        return Report(l.filter { isWeak(it.login!!.password!!) }, reused, emptyMap())
    }

    private val http = OkHttpClient.Builder().dns(TailscaleDns).connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()

    /**
     * How many times each password appears in Have I Been Pwned. Only the first five characters of each
     * password's SHA-1 hash leave the phone (k-anonymity); the password itself never does.
     */
    fun exposed(items: List<VaultItem>, progress: (Int, Int) -> Unit = { _, _ -> }): Map<String, Int> {
        val l = logins(items)
        val byHash = l.groupBy { sha1(it.login!!.password!!) }
        val out = HashMap<String, Int>()
        var done = 0
        for ((hash, group) in byHash) {
            val prefix = hash.substring(0, 5); val suffix = hash.substring(5)
            val body = http.newCall(Request.Builder().url("https://api.pwnedpasswords.com/range/$prefix").header("Add-Padding", "true")
                .header("User-Agent", "Warden").build()).execute().use { if (it.isSuccessful) it.body?.string() else null } ?: continue
            val count = body.lineSequence().firstOrNull { it.startsWith(suffix, ignoreCase = true) }?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
            if (count > 0) group.forEach { out[it.id] = count }
            progress(++done, byHash.size)
        }
        return out
    }

    private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02X".format(it) }
}
