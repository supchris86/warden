/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.vault

import java.security.SecureRandom

/** Random passwords and passphrases, from SecureRandom. */
object Generator {
    private val random = SecureRandom()

    data class PasswordOptions(
        val length: Int = 20,
        val upper: Boolean = true,
        val lower: Boolean = true,
        val digits: Boolean = true,
        val symbols: Boolean = true,
        val avoidAmbiguous: Boolean = true,
        val minDigits: Int = 1,
        val minSymbols: Int = 1,
    )

    data class PassphraseOptions(
        val words: Int = 5,
        val separator: String = "-",
        val capitalize: Boolean = true,
        val includeNumber: Boolean = true,
    )

    private const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val LOWER = "abcdefghijklmnopqrstuvwxyz"
    private const val DIGITS = "0123456789"
    private const val SYMBOLS = "!@#$%^&*-_=+?"
    private const val AMBIGUOUS = "Il1O0o"

    fun password(o: PasswordOptions): String {
        fun set(s: String) = if (o.avoidAmbiguous) s.filterNot { it in AMBIGUOUS } else s
        val groups = buildList {
            if (o.upper) add(set(UPPER))
            if (o.lower) add(set(LOWER))
            if (o.digits) add(set(DIGITS))
            if (o.symbols) add(SYMBOLS)
        }.ifEmpty { listOf(set(LOWER)) }
        val all = groups.joinToString("")
        val length = o.length.coerceIn(5, 128)
        val chars = ArrayList<Char>(length)
        // At least one of every chosen kind, plus the minimum digits and symbols.
        groups.forEach { chars.add(pick(it)) }
        if (o.digits) repeat((o.minDigits - 1).coerceAtLeast(0)) { chars.add(pick(set(DIGITS))) }
        if (o.symbols) repeat((o.minSymbols - 1).coerceAtLeast(0)) { chars.add(pick(SYMBOLS)) }
        while (chars.size < length) chars.add(pick(all))
        // Fisher-Yates, so the guaranteed characters aren't always first.
        for (i in chars.size - 1 downTo 1) { val j = random.nextInt(i + 1); val t = chars[i]; chars[i] = chars[j]; chars[j] = t }
        return chars.take(length).joinToString("")
    }

    /**
     * A PIN of [length] digits. Ones anyone would try first (all the same digit, or a straight run like 123456 or
     * 654321) are skipped.
     */
    fun pin(length: Int): String {
        val n = length.coerceIn(4, 12)
        while (true) {
            val p = String(CharArray(n) { DIGITS[random.nextInt(10)] })
            if (!isObviousPin(p)) return p
        }
    }

    fun isObviousPin(p: String): Boolean {
        if (p.toSet().size == 1) return true
        val steps = p.zipWithNext { a, b -> (b - a + 10) % 10 }.toSet()
        return steps.size == 1 && (steps.first() == 1 || steps.first() == 9)
    }

    fun bitsOfPin(length: Int): Double = length * Math.log(10.0) / Math.log(2.0)

    fun passphrase(o: PassphraseOptions, words: List<String>): String {
        require(words.isNotEmpty())
        val n = o.words.coerceIn(3, 20)
        val chosen = MutableList(n) { words[random.nextInt(words.size)] }
        if (o.capitalize) chosen.replaceAll { w -> w.replaceFirstChar { it.uppercase() } }
        if (o.includeNumber) { val i = random.nextInt(n); chosen[i] = chosen[i] + random.nextInt(10) }
        return chosen.joinToString(o.separator)
    }

    private fun pick(s: String): Char = s[random.nextInt(s.length)]

    /** A rough strength: bits of entropy from the character set and length. */
    fun bits(o: PasswordOptions): Double {
        var size = 0
        if (o.upper) size += if (o.avoidAmbiguous) 24 else 26
        if (o.lower) size += if (o.avoidAmbiguous) 24 else 26
        if (o.digits) size += if (o.avoidAmbiguous) 8 else 10
        if (o.symbols) size += SYMBOLS.length
        if (size == 0) size = 24
        return o.length * Math.log(size.toDouble()) / Math.log(2.0)
    }

    fun bits(o: PassphraseOptions, wordCount: Int): Double = o.words * Math.log(wordCount.toDouble()) / Math.log(2.0)
}
