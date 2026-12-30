/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.vault

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/**
 * Changes made while the server can't be reached (no signal, off Tailscale, the server restarting).
 *
 * Each change is kept as the request Warden would have sent: already encrypted, exactly as the server expects it, so
 * nothing about the change has to be worked out again later. The phone's copy of the vault shows the change at once
 * (marked "waiting to sync"); the requests go out in order the next time Warden reaches the server.
 *
 * What can wait: saving an item (new or edited), moving one to the trash, archiving. Everything else (attachments,
 * folders, Sends) needs the server there and then.
 */
object Outbox {
    /** Marks the phone's copy of an item that hasn't reached the server yet. Never sent. */
    const val LOCAL_FLAG = "wardenPending"
    private const val LOCAL_PREFIX = "local-"

    sealed class Op {
        abstract val id: String
        /** [request] is the body for POST /api/ciphers (when [isNew]) or PUT /api/ciphers/{id}. */
        data class Save(override val id: String, val isNew: Boolean, val request: JSONObject) : Op()
        data class Trash(override val id: String) : Op()
        data class Archive(override val id: String, val archive: Boolean) : Op()
    }

    fun isLocal(id: String) = id.startsWith(LOCAL_PREFIX)
    fun newLocalId() = LOCAL_PREFIX + UUID.randomUUID()

    fun read(text: String?): List<Op> {
        val a = text?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").ifEmpty { return@mapNotNull null }
            when (o.optString("op")) {
                "save" -> Op.Save(id, o.optBoolean("new"), o.optJSONObject("request") ?: return@mapNotNull null)
                "trash" -> Op.Trash(id)
                "archive" -> Op.Archive(id, o.optBoolean("archive"))
                else -> null
            }
        }
    }

    fun write(ops: List<Op>): String = JSONArray().also { a ->
        ops.forEach { op ->
            a.put(when (op) {
                is Op.Save -> JSONObject().put("op", "save").put("id", op.id).put("new", op.isNew).put("request", op.request)
                is Op.Trash -> JSONObject().put("op", "trash").put("id", op.id)
                is Op.Archive -> JSONObject().put("op", "archive").put("id", op.id).put("archive", op.archive)
            })
        }
    }.toString()

    /**
     * Adds [op], folding it into what's already waiting: a second edit replaces the first (a new item stays new),
     * trashing an item that never reached the server just forgets it, and archiving twice keeps the last.
     */
    fun add(ops: List<Op>, op: Op): List<Op> {
        val out = ops.toMutableList()
        when (op) {
            is Op.Save -> {
                val i = out.indexOfFirst { it is Op.Save && it.id == op.id }
                if (i >= 0) {
                    val first = out[i] as Op.Save
                    // An edit of an edit: the server still has the revision the first one started from.
                    val request = JSONObject(op.request.toString())
                    if (!first.isNew) first.request.opt("lastKnownRevisionDate")?.let { request.put("lastKnownRevisionDate", it) }
                    out[i] = op.copy(isNew = first.isNew, request = strip(request, first.isNew))
                }
                else out.add(op.copy(request = strip(op.request, op.isNew)))
            }
            is Op.Trash -> {
                if (isLocal(op.id)) return out.filterNot { it.id == op.id }
                out.removeAll { it is Op.Archive && it.id == op.id }
                out.add(op)
            }
            is Op.Archive -> { out.removeAll { it is Op.Archive && it.id == op.id }; out.add(op) }
        }
        return out
    }

    /** A new item's request mustn't name a revision; an edit keeps the one it started from (for conflict checks). */
    private fun strip(request: JSONObject, isNew: Boolean): JSONObject =
        if (isNew) JSONObject(request.toString()).apply { remove("lastKnownRevisionDate") } else request

    /** The phone's copy of an item saved while offline: what the server would have answered, more or less. */
    fun localCipher(id: String, request: JSONObject, previous: JSONObject?, now: Instant = Instant.now()): JSONObject {
        val c = JSONObject((previous ?: JSONObject()).toString())
        request.keys().forEach { k -> if (k != "lastKnownRevisionDate") c.put(k, request.get(k)) }
        c.put("id", id).put("object", "cipherDetails").put("revisionDate", now.toString()).put(LOCAL_FLAG, true)
        if (!c.has("creationDate")) c.put("creationDate", now.toString())
        if (!c.has("edit")) c.put("edit", true)
        if (!c.has("viewPassword")) c.put("viewPassword", true)
        return c
    }

    /** The phone's copy of an item archived (or taken out of the archive) while offline. */
    fun locallyArchived(cipher: JSONObject, archive: Boolean, now: Instant = Instant.now()): JSONObject =
        JSONObject(cipher.toString()).put("archivedDate", if (archive) now.toString() else JSONObject.NULL).put(LOCAL_FLAG, true)
}
