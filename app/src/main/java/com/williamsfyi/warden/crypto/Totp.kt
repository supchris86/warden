/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.crypto

import java.net.URLDecoder
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Verification codes (RFC 6238), from what a login's "Authenticator key" field holds: a base32 secret, an
 * otpauth://totp/ link (algorithm, digits and period honoured), or a steam:// secret (Steam Guard's 5 characters).
 */
object Totp {
    data class Spec(val secret: ByteArray, val algorithm: String = "HmacSHA1", val digits: Int = 6, val period: Int = 30, val steam: Boolean = false)
    data class Code(val code: String, val secondsLeft: Int, val period: Int)

    private const val STEAM_CHARS = "23456789BCDFGHJKMNPQRTVWXY"

    fun parse(raw: String): Spec? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        return try {
            when {
                s.startsWith("steam://", ignoreCase = true) -> Spec(base32(s.substring(8)), steam = true, digits = 5)
                s.startsWith("otpauth://", ignoreCase = true) -> {
                    val q = s.substringAfter('?', "")
                    val params = q.split('&').mapNotNull { p ->
                        val i = p.indexOf('='); if (i <= 0) null
                        else p.substring(0, i).lowercase() to URLDecoder.decode(p.substring(i + 1), "UTF-8")
                    }.toMap()
                    val secret = params["secret"] ?: return null
                    val algo = when (params["algorithm"]?.uppercase()) { "SHA256" -> "HmacSHA256"; "SHA512" -> "HmacSHA512"; else -> "HmacSHA1" }
                    val steam = s.startsWith("otpauth://steam", ignoreCase = true) || params["encoder"]?.equals("steam", true) == true
                    Spec(base32(secret), algo, if (steam) 5 else (params["digits"]?.toIntOrNull()?.coerceIn(5, 10) ?: 6),
                        params["period"]?.toIntOrNull()?.takeIf { it in 1..300 } ?: 30, steam)
                }
                else -> Spec(base32(s))
            }.takeIf { it.secret.isNotEmpty() }
        } catch (e: IllegalArgumentException) { null }
    }

    fun code(spec: Spec, nowMillis: Long = System.currentTimeMillis()): Code {
        val seconds = nowMillis / 1000
        val counter = seconds / spec.period
        val mac = Mac.getInstance(spec.algorithm).apply { init(SecretKeySpec(spec.secret, spec.algorithm)) }
        val msg = ByteArray(8) { i -> (counter ushr (56 - 8 * i)).toByte() }
        val h = mac.doFinal(msg)
        val o = h[h.size - 1].toInt() and 0x0f
        val bin = ((h[o].toInt() and 0x7f) shl 24) or ((h[o + 1].toInt() and 0xff) shl 16) or
            ((h[o + 2].toInt() and 0xff) shl 8) or (h[o + 3].toInt() and 0xff)
        val text = if (spec.steam) {
            var v = bin
            buildString { repeat(5) { append(STEAM_CHARS[v % STEAM_CHARS.length]); v /= STEAM_CHARS.length } }
        } else {
            var mod = 1L; repeat(spec.digits) { mod *= 10 }
            (bin % mod).toString().padStart(spec.digits, '0')
        }
        return Code(text, (spec.period - (seconds % spec.period)).toInt(), spec.period)
    }

    fun base32(input: String): ByteArray {
        val s = input.uppercase().replace(" ", "").replace("-", "").trimEnd('=')
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val out = java.io.ByteArrayOutputStream()
        var buffer = 0; var bits = 0
        for (c in s) {
            val v = alphabet.indexOf(c)
            require(v >= 0) { "Not base32" }
            buffer = (buffer shl 5) or v; bits += 5
            if (bits >= 8) { out.write((buffer shr (bits - 8)) and 0xff); bits -= 8 }
        }
        return out.toByteArray()
    }
}
