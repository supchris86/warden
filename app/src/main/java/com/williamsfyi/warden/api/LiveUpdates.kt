/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.api

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Vaultwarden's live updates: the same socket the Bitwarden apps keep open (/notifications/hub, SignalR with the
 * MessagePack protocol). Warden listens for one kind of message: a new "Log in with device" request (type 15), so it
 * can ask you straight away instead of waiting for the next check.
 */
class LiveUpdates(private val http: OkHttpClient, private val onUpdate: (type: Int, payload: Map<String, Any?>) -> Unit, private val onClosed: (Throwable?) -> Unit) {
    private var socket: WebSocket? = null

    fun open(url: String) {
        val client = http.newBuilder().pingInterval(30, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build()
        socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("{\"protocol\":\"messagepack\",\"version\":1}\u001e")
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                for (message in SignalR.split(bytes.toByteArray())) {
                    val m = runCatching { MsgPack.read(message) }.getOrNull() as? List<*> ?: continue
                    when ((m.firstOrNull() as? Number)?.toInt()) {
                        // An invocation: [1, headers, id, "ReceiveMessage", [ {ContextId, Type, Payload} ]]
                        1 -> ((m.getOrNull(4) as? List<*>)?.firstOrNull() as? Map<*, *>)?.let { u ->
                            val type = (u["Type"] as? Number)?.toInt() ?: return@let
                            @Suppress("UNCHECKED_CAST")
                            onUpdate(type, (u["Payload"] as? Map<String, Any?>) ?: emptyMap())
                        }
                        6 -> webSocket.send(SignalR.PING.toByteString())   // ping: answer it
                        7 -> webSocket.close(1000, null)                   // the server is closing
                    }
                }
            }
            override fun onMessage(webSocket: WebSocket, text: String) {}  // the handshake answer, "{}\u001e"
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { onClosed(null) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { onClosed(t) }
        })
    }

    fun close() { socket?.close(1000, null); socket = null }

    companion object {
        const val AUTH_REQUEST = 15
        const val AUTH_REQUEST_RESPONSE = 16
        const val LOG_OUT = 11
    }
}

/** SignalR's binary framing: each message is a varint length and then that many bytes. */
object SignalR {
    /** A ping message, [6], framed. */
    val PING = byteArrayOf(0x02, 0x91.toByte(), 0x06)

    fun split(data: ByteArray): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        var i = 0
        while (i < data.size) {
            var len = 0; var shift = 0
            while (true) {
                if (i >= data.size || shift > 28) return out
                val b = data[i++].toInt() and 0xFF
                len = len or ((b and 0x7F) shl shift)
                if (b and 0x80 == 0) break
                shift += 7
            }
            if (i + len > data.size) return out
            out += data.copyOfRange(i, i + len); i += len
        }
        return out
    }

    fun frame(message: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var n = message.size
        do { var b = n and 0x7F; n = n ushr 7; if (n != 0) b = b or 0x80; out.write(b) } while (n != 0)
        out.write(message)
        return out.toByteArray()
    }
}

/** Just enough MessagePack to read SignalR messages: maps, arrays, strings, numbers, booleans; extensions are skipped. */
object MsgPack {
    fun read(b: ByteArray): Any? = Reader(b).value()

    private class Reader(val b: ByteArray) {
        var i = 0
        fun u8() = b[i++].toInt() and 0xFF
        fun u16() = (u8() shl 8) or u8()
        fun u32(): Long = (u16().toLong() shl 16) or u16().toLong()
        fun str(n: Int): String { val s = String(b, i, n, Charsets.UTF_8); i += n; return s }
        fun bytes(n: Int): ByteArray { val r = b.copyOfRange(i, i + n); i += n; return r }
        fun list(n: Int) = List(n) { value() }
        fun map(n: Int): Map<String, Any?> { val m = LinkedHashMap<String, Any?>(); repeat(n) { m[value().toString()] = value() }; return m }
        fun value(): Any? {
            val t = u8()
            return when {
                t <= 0x7F -> t.toLong()
                t in 0x80..0x8F -> map(t and 0x0F)
                t in 0x90..0x9F -> list(t and 0x0F)
                t in 0xA0..0xBF -> str(t and 0x1F)
                t >= 0xE0 -> (t - 256).toLong()
                else -> when (t) {
                    0xC0 -> null
                    0xC2 -> false
                    0xC3 -> true
                    0xC4 -> bytes(u8()); 0xC5 -> bytes(u16()); 0xC6 -> bytes(u32().toInt())
                    0xC7 -> { val n = u8(); i += 1 + n; null }
                    0xC8 -> { val n = u16(); i += 1 + n; null }
                    0xC9 -> { val n = u32().toInt(); i += 1 + n; null }
                    0xCA -> java.lang.Float.intBitsToFloat(u32().toInt()).toDouble()
                    0xCB -> java.lang.Double.longBitsToDouble((u32() shl 32) or u32())
                    0xCC -> u8().toLong(); 0xCD -> u16().toLong(); 0xCE -> u32(); 0xCF -> (u32() shl 32) or u32()
                    0xD0 -> b[i++].toLong(); 0xD1 -> u16().toShort().toLong(); 0xD2 -> u32().toInt().toLong(); 0xD3 -> (u32() shl 32) or u32()
                    0xD4 -> { i += 2; null }; 0xD5 -> { i += 3; null }; 0xD6 -> { i += 5; null }; 0xD7 -> { i += 9; null }; 0xD8 -> { i += 17; null }
                    0xD9 -> str(u8()); 0xDA -> str(u16()); 0xDB -> str(u32().toInt())
                    0xDC -> list(u16()); 0xDD -> list(u32().toInt())
                    0xDE -> map(u16()); 0xDF -> map(u32().toInt())
                    else -> throw IllegalArgumentException("Unknown MessagePack type $t")
                }
            }
        }
    }
}
