/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.vault

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.OutputStream
import java.text.DateFormat
import java.util.Date

/**
 * The Emergency Kit (as in 1Password): one printable page with everything needed to get back into the vault if this
 * phone is lost: the server, the email, and a box to write the master password in by hand. Warden never puts the
 * master password in it. Print it, fill in the box, and keep it with other important papers.
 */
object EmergencyKit {
    /** A QR code for [text], [size] pixels square, black on white. */
    fun qr(text: String, size: Int): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
        val px = IntArray(size * size) { i -> if (m[i % size, i / size]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }

    fun write(out: OutputStream, email: String, server: String, name: String?) {
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(612, 792, 1).create()) // US Letter, 1/72 in
        val c = page.canvas
        val ink = Color.rgb(32, 33, 36); val muted = Color.rgb(95, 99, 104); val accent = Color.rgb(0, 131, 143)
        fun p(size: Float, color: Int = ink, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; this.color = color; typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
        var y = 72f
        c.drawText("Warden Emergency Kit", 54f, y, p(26f, bold = true)); y += 22
        c.drawText("Created ${DateFormat.getDateInstance(DateFormat.LONG).format(Date())}${name?.let { " for $it" } ?: ""}", 54f, y, p(11f, muted)); y += 30
        c.drawRect(54f, y, 558f, y + 2, Paint().apply { color = accent }); y += 34

        fun field(label: String, value: String?, height: Float = 0f) {
            c.drawText(label.uppercase(), 54f, y, p(9f, muted, bold = true)); y += 8
            val box = RectF(54f, y, 400f, y + (if (height > 0) height else 34f))
            c.drawRoundRect(box, 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f; color = Color.rgb(200, 204, 208) })
            value?.let { c.drawText(it, 66f, y + 22f, p(13f)) }
            y = box.bottom + 22
        }
        field("Server address", server)
        field("Email", email)
        field("Master password (write it by hand)", null, 46f)

        // The QR holds the server and email only, to fill in the sign-in screen of a new phone faster.
        val code = qr("$server\n$email", 300)
        c.drawBitmap(code, null, RectF(420f, 160f, 558f, 298f), null)
        c.drawText("Server and email", 434f, 314f, p(9f, muted))

        y += 6
        c.drawText("How to get back into your vault", 54f, y, p(15f, bold = true)); y += 22
        listOf(
            "1. Install Warden (or any Bitwarden app) on your new phone or computer.",
            "2. Enter the server address above, then your email and master password.",
            "3. If your account has two-step login, have your authenticator app or a recovery code ready.",
            "4. Your vault comes back from your server, exactly as you left it.",
        ).forEach { c.drawText(it, 54f, y, p(11.5f)); y += 18 }
        y += 16
        c.drawText("Keep this page safe", 54f, y, p(15f, bold = true)); y += 22
        listOf(
            "Print it, write your master password in the box, and keep it somewhere safe, such as with your",
            "passport or in a safe. Don't keep a filled-in copy on your computer or in email: anyone who has",
            "this page can open your vault. Nobody, not even your server's admin, can reset your master password.",
        ).forEach { c.drawText(it, 54f, y, p(11.5f)); y += 18 }

        c.drawText("Warden: a password manager for your own Vaultwarden server.", 54f, 750f, p(9f, muted))
        doc.finishPage(page)
        doc.writeTo(out)
        doc.close()
    }
}
