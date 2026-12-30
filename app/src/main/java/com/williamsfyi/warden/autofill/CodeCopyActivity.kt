/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.autofill

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.autofill.Dataset
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.widget.Toast
import com.williamsfyi.warden.SecretClipboard
import com.williamsfyi.warden.WardenApp
import com.williamsfyi.warden.crypto.Totp

/**
 * After autofill (as in 1Password): picking a login that has a 2-step code, from the keyboard's suggestions or the
 * list under a box, passes through here for an instant: the code goes on the clipboard, then the login fills in.
 * Nothing is shown. The ids of the boxes come in the intent; the username and password come from the open vault, never
 * from the intent.
 */
class CodeCopyActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val warden = (application as WardenApp).warden
        val item = intent.getStringExtra(EXTRA_ITEM)?.let { warden.vault?.item(it) }
        val login = item?.login
        if (login == null) { setResult(RESULT_CANCELED); finish(); return }
        @Suppress("DEPRECATION") val users = intent.getParcelableArrayListExtra<AutofillId>(EXTRA_USERS).orEmpty()
        @Suppress("DEPRECATION") val passwords = intent.getParcelableArrayListExtra<AutofillId>(EXTRA_PASSWORDS).orEmpty()
        val view = WardenAutofillService.presentation(this, item.name, login.username ?: "")
        val b = Dataset.Builder(view)
        var any = false
        login.username?.takeIf { it.isNotEmpty() }?.let { u -> users.forEach { b.setValue(it, AutofillValue.forText(u)); any = true } }
        login.password?.takeIf { it.isNotEmpty() }?.let { p -> passwords.forEach { b.setValue(it, AutofillValue.forText(p)); any = true } }
        if (!any) { setResult(RESULT_CANCELED); finish(); return }
        login.totp?.let { Totp.parse(it) }?.let { spec ->
            SecretClipboard.copy(this, "Verification code", Totp.code(spec, System.currentTimeMillis()).code, true, warden.clearClipboardSeconds)
            Toast.makeText(this, "Verification code copied", Toast.LENGTH_SHORT).show()
        }
        setResult(RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, b.build()))
        finish()
    }

    companion object {
        private const val EXTRA_ITEM = "item"
        private const val EXTRA_USERS = "users"
        private const val EXTRA_PASSWORDS = "passwords"

        fun sender(context: Context, itemId: String, users: List<AutofillId>, passwords: List<AutofillId>) =
            PendingIntent.getActivity(context, ("code" + itemId + users.hashCode() + passwords.hashCode()).hashCode(),
                Intent(context, CodeCopyActivity::class.java).putExtra(EXTRA_ITEM, itemId)
                    .putParcelableArrayListExtra(EXTRA_USERS, ArrayList(users)).putParcelableArrayListExtra(EXTRA_PASSWORDS, ArrayList(passwords)),
                PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender
    }
}
