/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A file the person picked (an attachment or a file Send), read into memory to be encrypted. */
class PickedFile(val name: String, val bytes: ByteArray) {
    val sizeLabel: String get() = sizeName(bytes.size.toLong())
}

fun sizeName(n: Long): String = when {
    n >= 1024L * 1024 -> "%.1f MB".format(n / 1024.0 / 1024.0)
    n >= 1024 -> "%.0f KB".format(n / 1024.0)
    else -> "$n bytes"
}

/** Reads a picked file; throws with a message to show if it's too big or can't be read. */
suspend fun readPicked(context: Context, uri: Uri, maxBytes: Long): PickedFile = withContext(Dispatchers.IO) {
    val r = context.contentResolver
    var name = "file"
    var size = -1L
    r.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            c.getString(0)?.let { name = it }
            if (!c.isNull(1)) size = c.getLong(1)
        }
    }
    if (size > maxBytes) throw IllegalArgumentException("That file is ${sizeName(size)}. Warden can handle up to ${sizeName(maxBytes)}.")
    val bytes = r.openInputStream(uri)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf); if (n < 0) break
            total += n
            if (total > maxBytes) throw IllegalArgumentException("That file is bigger than ${sizeName(maxBytes)}, the most Warden can handle.")
            out.write(buf, 0, n)
        }
        out.toByteArray()
    } ?: throw IllegalArgumentException("Couldn't read that file")
    PickedFile(name, bytes)
}
