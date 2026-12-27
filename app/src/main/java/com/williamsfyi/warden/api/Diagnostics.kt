/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.api

import okhttp3.Dns
import okhttp3.Request
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

/** "Test connection": each step of reaching the server, with what happened, so a failure can be pinned down. */
object Diagnostics {
    fun run(serverInput: String, appVersion: String): String {
        val out = StringBuilder()
        fun line(s: String) { out.append(s).append('\n') }
        val base = try { VaultwardenApi.normaliseServer(serverInput) } catch (e: Exception) { return "Address: ${e.message}" }
        val uri = URI(base)
        val host = uri.host
        val port = if (uri.port > 0) uri.port else 443
        line("Warden $appVersion")
        line("Server: $host, port $port")

        val addresses = LinkedHashSet<InetAddress>()
        TailscaleDns.overrides[host.lowercase()]?.let { ip ->
            line("IP typed under Advanced: $ip")
            runCatching { addresses.add(InetAddress.getByName(ip)) }.onFailure { line("  That isn't a valid IP") }
        }
        val t0 = System.currentTimeMillis()
        runCatching { Dns.SYSTEM.lookup(host) }
            .onSuccess { line("Phone's DNS: ${it.joinToString { a -> a.hostAddress ?: "?" }} (${System.currentTimeMillis() - t0} ms)"); addresses.addAll(it) }
            .onFailure { line("Phone's DNS: can't find it (${it.javaClass.simpleName})") }
        for (type in listOf(1, 28)) {
            val t = System.currentTimeMillis()
            val name = if (type == 1) "IPv4" else "IPv6"
            runCatching { TailscaleDns.query(host, type, timeoutMs = 2500) }
                .onSuccess { line("Tailscale DNS $name: ${if (it.isEmpty()) "no address" else it.joinToString { a -> a.hostAddress ?: "?" }} (${System.currentTimeMillis() - t} ms)"); addresses.addAll(it) }
                .onFailure { line("Tailscale DNS $name: no answer (${it.javaClass.simpleName})") }
        }

        for (a in addresses.take(4)) {
            val t = System.currentTimeMillis()
            runCatching { Socket().use { s -> s.connect(InetSocketAddress(a, port), 8000) } }
                .onSuccess { line("Connect ${a.hostAddress}:$port: OK (${System.currentTimeMillis() - t} ms)") }
                .onFailure { line("Connect ${a.hostAddress}:$port: ${it.javaClass.simpleName} after ${System.currentTimeMillis() - t} ms") }
        }

        val t = System.currentTimeMillis()
        val client = VaultwardenApi.defaultClient().newBuilder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS).readTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()
        runCatching { client.newCall(Request.Builder().url("$base/alive").header("User-Agent", "Warden/$appVersion (Android)").build()).execute().use { it.code to it.header("Server") } }
            .onSuccess { (code, server) -> line("HTTPS $base/alive: $code${server?.let { " ($it)" } ?: ""} in ${System.currentTimeMillis() - t} ms") }
            .onFailure { line("HTTPS $base/alive: ${it.javaClass.simpleName}: ${it.message} after ${System.currentTimeMillis() - t} ms") }
        return out.toString().trimEnd()
    }
}
