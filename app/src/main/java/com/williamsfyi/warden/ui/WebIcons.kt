/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.williamsfyi.warden.api.TailscaleDns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Website icons from the Vaultwarden server's icon service (<server>/icons/<host>/icon.png). Only the site's host
 * name is sent, and only to your own server; icons are kept for a week.
 */
object WebIcons {
    private val memory = LruCache<String, Bitmap>(200)
    private val missing = HashSet<String>()
    private val http = com.williamsfyi.warden.api.ClientCerts.apply(OkHttpClient.Builder()).dns(TailscaleDns).connectTimeout(8, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()

    suspend fun load(context: Context, server: String, host: String): Bitmap? {
        memory.get(host)?.let { return it }
        if (host in missing) return null
        return withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "icons").apply { mkdirs() }
            val f = File(dir, host.replace(Regex("[^a-zA-Z0-9.-]"), "_") + ".png")
            val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < 7 * 86_400_000L
            if (!fresh) runCatching {
                http.newCall(Request.Builder().url("$server/icons/$host/icon.png").build()).execute().use { r ->
                    val bytes = if (r.isSuccessful) r.body?.bytes() else null
                    if (bytes != null && bytes.size in 1..200_000) f.writeBytes(bytes)
                }
            }
            val bmp = if (f.exists()) runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull() else null
            if (bmp != null) memory.put(host, bmp) else missing.add(host)
            bmp
        }
    }
}

/** The site's icon, or [fallback] while it loads or when there's none. */
@Composable
fun WebIcon(server: String?, host: String?, size: Int, fallback: @Composable () -> Unit) {
    val context = LocalContext.current
    var bmp by remember(host) { mutableStateOf<Bitmap?>(null) }
    if (server != null && host != null) LaunchedEffect(host) { bmp = WebIcons.load(context, server, host) }
    val b = bmp
    if (b != null) Image(b.asImageBitmap(), null, Modifier.size(size.dp).clip(RoundedCornerShape((size / 4).dp)))
    else fallback()
}
