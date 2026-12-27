/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.api

import okhttp3.Dns
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.UnknownHostException
import kotlin.random.Random

/**
 * The phone's own DNS first. If that can't find the server, Warden asks Tailscale's resolver (MagicDNS, at
 * 100.100.100.100) directly. That resolver answers only while Tailscale is connected, and it knows the
 * *.ts.net names that a phone with Private DNS turned on can't see.
 */
object TailscaleDns : Dns {
    private const val MAGIC_DNS = "100.100.100.100"

    /** Addresses typed in by hand for a server (its Tailscale IP), used when no DNS can find the name. */
    @Volatile var overrides: Map<String, String> = emptyMap()

    override fun lookup(hostname: String): List<InetAddress> {
        overrides[hostname.lowercase()]?.let { ip ->
            runCatching { return listOf(InetAddress.getByAddress(hostname, InetAddress.getByName(ip).address)) }
        }
        val first = try { Dns.SYSTEM.lookup(hostname) } catch (e: UnknownHostException) { null }
        if (!first.isNullOrEmpty()) return first
        // Each question on its own: a missing IPv6 answer mustn't throw away the IPv4 one.
        var reached = false
        val v4 = runCatching { query(hostname, 1).also { reached = true } }.getOrDefault(emptyList())
        if (v4.isNotEmpty()) return v4
        val v6 = runCatching { query(hostname, 28, timeoutMs = 1500).also { reached = true } }.getOrDefault(emptyList())
        if (v6.isNotEmpty()) return v6
        throw UnknownHostException(
            if (reached) "Tailscale is on, but it doesn't know $hostname. Check the address in the Tailscale app (Machines)."
            else "This phone can't find $hostname, and Tailscale's DNS (100.100.100.100) didn't answer. Turn Tailscale on " +
                "(and check Warden isn't under Excluded apps in the Tailscale app), or enter the server's Tailscale IP under Advanced."
        )
    }

    /** One DNS question (A = 1, AAAA = 28) over UDP; the addresses in the answer, or none. */
    fun query(hostname: String, type: Int, server: String = MAGIC_DNS, timeoutMs: Int = 2500): List<InetAddress> {
        val id = Random.nextInt(0, 0x10000)
        val packet = question(id, hostname, type)
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMs
            socket.send(DatagramPacket(packet, packet.size, InetSocketAddress(InetAddress.getByName(server), 53)))
            val buf = ByteArray(1500)
            val res = DatagramPacket(buf, buf.size)
            socket.receive(res)
            return answers(buf.copyOf(res.length), id, hostname)
        }
    }

    fun question(id: Int, hostname: String, type: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf((id shr 8).toByte(), id.toByte(), 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0))
        for (label in hostname.trimEnd('.').split('.')) {
            val b = label.toByteArray(Charsets.US_ASCII)
            require(b.size in 1..63) { "Bad host name" }
            out.write(b.size); out.write(b)
        }
        out.write(byteArrayOf(0, (type shr 8).toByte(), type.toByte(), 0, 1))
        return out.toByteArray()
    }

    fun answers(msg: ByteArray, id: Int, hostname: String): List<InetAddress> {
        fun u16(i: Int) = ((msg[i].toInt() and 0xff) shl 8) or (msg[i + 1].toInt() and 0xff)
        if (msg.size < 12 || u16(0) != id) return emptyList()
        if (msg[3].toInt() and 0x0f != 0) return emptyList() // an error code
        val qd = u16(4); val an = u16(6)
        var p = 12
        fun skipName() {
            while (p < msg.size) {
                val len = msg[p].toInt() and 0xff
                if (len == 0) { p++; return }
                if (len and 0xc0 == 0xc0) { p += 2; return }
                p += len + 1
            }
        }
        repeat(qd) { skipName(); p += 4 }
        val out = ArrayList<InetAddress>()
        repeat(an) {
            if (p >= msg.size) return out
            skipName()
            if (p + 10 > msg.size) return out
            val type = u16(p); val len = u16(p + 8)
            p += 10
            if (p + len > msg.size) return out
            if ((type == 1 && len == 4) || (type == 28 && len == 16)) out.add(InetAddress.getByAddress(hostname, msg.copyOfRange(p, p + len)))
            p += len
        }
        return out
    }
}
