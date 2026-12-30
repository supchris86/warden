/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.backup

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.app.NotificationCompat
import com.williamsfyi.warden.R
import com.williamsfyi.warden.Warden
import com.williamsfyi.warden.crypto.WardenCrypto
import com.williamsfyi.warden.vault.Export
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Automatic encrypted backups: a password-protected export of the vault (the format Bitwarden and Vaultwarden import),
 * made on a schedule and kept in Mailflare Drive or a folder you pick. The newest [KEEP] are kept; older ones go to the
 * trash.
 *
 * The backup password is yours, separate from the master password, so a backup can be restored into any account, even
 * if this server is gone. Warden keeps only the key made from it (sealed with the phone's Keystore, never the password
 * itself), so it can make backups without asking. Backups are made while the vault is open, as that's when Warden can
 * read it: at most once a day (or week), after a sync.
 */
object Backups {
    const val KEEP = 10
    const val PREFIX = "Warden backup"
    private const val KEY_FILE = "backup-key"
    private const val DRIVE_FILE = "backup-drive"
    private const val CHANNEL = "backups"

    enum class Where { NONE, DRIVE, FOLDER }

    data class Status(val where: Where, val everyDays: Int, val hasPassword: Boolean, val last: Long, val error: String?,
                      val folderName: String?, val driveEmail: String?, val driveOrigin: String?)

    private fun p(w: Warden, k: String) = w.setting("backup-$k")

    fun status(w: Warden): Status {
        val s = w.settings
        val where = runCatching { Where.valueOf(s.getString(p(w, "where"), "NONE")!!) }.getOrDefault(Where.NONE)
        val drive = readDrive(w)
        return Status(where, s.getInt(p(w, "every"), 1), w.accountStore.read(KEY_FILE) != null, s.getLong(p(w, "last"), 0),
            s.getString(p(w, "error"), null), s.getString(p(w, "folder-name"), null), drive?.optString("email"), drive?.optString("origin"))
    }

    fun setEvery(w: Warden, days: Int) = w.settings.edit().putInt(p(w, "every"), days).apply()
    fun setWhere(w: Warden, where: Where) = w.settings.edit().putString(p(w, "where"), where.name).apply()

    /** Sets the backup password: keeps only the key made from it, with its salt. */
    suspend fun setPassword(w: Warden, password: String) = withContext(Dispatchers.Default) {
        val salt = WardenCrypto.b64(WardenCrypto.randomBytes(16))
        val key = Export.protectedKey(password, salt, Export.PROTECTED_ITERATIONS)
        val bytes = key.toBytes()
        try { w.accountStore.write(KEY_FILE, JSONObject().put("salt", salt).put("key", WardenCrypto.b64(bytes)).toString().toByteArray()) }
        finally { bytes.fill(0); key.wipe() }
    }

    // ----- a folder on this phone (or any storage app: Files, Google Drive, a USB stick…) -----

    fun setFolder(w: Warden, tree: Uri, name: String?) {
        runCatching { w.appContext.contentResolver.takePersistableUriPermission(tree, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        w.settings.edit().putString(p(w, "folder"), tree.toString()).putString(p(w, "folder-name"), name).putString(p(w, "where"), Where.FOLDER.name).apply()
    }

    // ----- Mailflare Drive -----

    private fun readDrive(w: Warden) = w.accountStore.read(DRIVE_FILE)?.let { runCatching { JSONObject(String(it)) }.getOrNull() }

    /** Starts Sign in with Mailflare: the address to open in the browser. */
    fun driveSignInUrl(w: Warden, server: String): String {
        val origin = server.trim().trimEnd('/').let { if ("://" in it) it else "https://$it" }
        val verifier = WardenCrypto.b64url(WardenCrypto.randomBytes(48))
        val state = WardenCrypto.b64url(WardenCrypto.randomBytes(16))
        val challenge = WardenCrypto.b64url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        w.settings.edit().putString("backup-sso", JSONObject().put("origin", origin).put("verifier", verifier).put("state", state)
            .put("account", w.setting("")).toString()).apply()
        return MailflareDrive.approveUrl(origin, state, challenge, "Warden on ${android.os.Build.MODEL}")
    }

    /** The browser came back with a code (SsoActivity): trade it for a Drive session. */
    suspend fun finishDriveSignIn(w: Warden, code: String, state: String) = withContext(Dispatchers.IO) {
        val pend = w.settings.getString("backup-sso", null)?.let { JSONObject(it) } ?: throw IllegalStateException("That sign-in has ended. Start again from Warden.")
        w.settings.edit().remove("backup-sso").apply()
        if (pend.optString("state") != state) throw IllegalStateException("That sign-in didn't come from this phone. Start again from Warden.")
        if (pend.optString("account") != w.setting("")) throw IllegalStateException("You switched accounts meanwhile. Start again from Warden.")
        val origin = pend.optString("origin")
        val (session, email) = MailflareDrive.exchange(origin, code, pend.optString("verifier"))
        w.accountStore.write(DRIVE_FILE, JSONObject().put("origin", origin).put("session", session).put("email", email).toString().toByteArray())
        w.settings.edit().putString(p(w, "where"), Where.DRIVE.name).remove(p(w, "error")).apply()
    }

    fun signOutDrive(w: Warden) {
        w.accountStore.delete(DRIVE_FILE)
        if (status(w).where == Where.DRIVE) setWhere(w, Where.NONE)
    }

    // ----- making one -----

    /** After a sync: a backup if one is due. */
    suspend fun maybeRun(w: Warden) {
        val s = status(w)
        if (s.where == Where.NONE || !s.hasPassword) return
        if (System.currentTimeMillis() - s.last < s.everyDays * 24L * 60 * 60 * 1000 - 60 * 60 * 1000) return
        runCatching { run(w) }
    }

    /** Makes a backup now. Throws with a readable message when it can't. */
    suspend fun run(w: Warden): String {
        val s = status(w)
        try {
            val vault = w.vault ?: throw IllegalStateException("Unlock Warden first")
            val sealed = w.accountStore.read(KEY_FILE)?.let { JSONObject(String(it)) } ?: throw IllegalStateException("Set a backup password first")
            val name = "$PREFIX ${SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date())}.json"
            val bytes = withContext(Dispatchers.Default) {
                val keyBytes = WardenCrypto.unb64(sealed.getString("key"))
                val key = WardenCrypto.SymmetricKey.of(keyBytes)
                keyBytes.fill(0)
                try { Export.protectedWith(Export.json(vault), key, sealed.getString("salt")).toByteArray() } finally { key.wipe() }
            }
            withContext(Dispatchers.IO) {
                when (s.where) {
                    Where.DRIVE -> toDrive(w, name, bytes)
                    Where.FOLDER -> toFolder(w, name, bytes)
                    Where.NONE -> throw IllegalStateException("Choose where backups go first")
                }
            }
            w.settings.edit().putLong(p(w, "last"), System.currentTimeMillis()).remove(p(w, "error")).apply()
            return name
        } catch (e: Exception) {
            val msg = e.message ?: "The backup didn't work"
            val was = w.settings.getString(p(w, "error"), null)
            w.settings.edit().putString(p(w, "error"), msg).apply()
            if (was == null) notifyFailed(w.appContext, msg)
            throw e
        }
    }

    private fun toDrive(w: Warden, name: String, bytes: ByteArray) {
        val d = readDrive(w) ?: throw IllegalStateException("Sign in to Mailflare Drive first")
        val drive = MailflareDrive(d.getString("origin"), d.getString("session"))
        try {
            val folder = drive.folder()
            drive.upload(folder, name, bytes)
            drive.trash(drive.files(folder, PREFIX).drop(KEEP).map { it.id })
        } catch (e: MailflareDrive.SignedOut) {
            w.accountStore.delete(DRIVE_FILE)
            throw e
        }
    }

    private fun toFolder(w: Warden, name: String, bytes: ByteArray) {
        val tree = w.settings.getString(p(w, "folder"), null)?.let(Uri::parse) ?: throw IllegalStateException("Choose a folder first")
        val cr = w.appContext.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val doc = try { DocumentsContract.createDocument(cr, parent, "application/json", name) } catch (e: Exception) { null }
            ?: throw IllegalStateException("Warden can't write to that folder any more. Choose it again.")
        cr.openOutputStream(doc, "wt")?.use { it.write(bytes) } ?: throw IllegalStateException("Couldn't write the backup")
        // Keep the newest few.
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val old = ArrayList<Pair<String, String>>()
        cr.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) { val n = c.getString(1) ?: continue; if (n.startsWith(PREFIX)) old.add(c.getString(0) to n) }
        }
        old.sortedByDescending { it.second }.drop(KEEP).forEach { (id, _) ->
            runCatching { DocumentsContract.deleteDocument(cr, DocumentsContract.buildDocumentUriUsingTree(tree, id)) }
        }
    }

    private fun notifyFailed(context: Context, message: String) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Backups", NotificationManager.IMPORTANCE_LOW).apply {
            description = "When an automatic backup didn't work." })
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            android.app.PendingIntent.getActivity(context, 42, it, android.app.PendingIntent.FLAG_IMMUTABLE)
        }
        nm.notify(4201, NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_warden)
            .setContentTitle("Warden's backup didn't work").setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message)).setContentIntent(open).setAutoCancel(true).build())
    }
}
