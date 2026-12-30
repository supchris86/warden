/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.autofill

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import android.widget.Toast
import com.williamsfyi.warden.R
import com.williamsfyi.warden.WardenApp
import com.williamsfyi.warden.vault.ItemDraft
import com.williamsfyi.warden.vault.ItemType
import com.williamsfyi.warden.vault.VaultItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Warden as Android's autofill service. While the vault is open it offers the logins that match the app or site
 * straight away; while it's locked it offers "Unlock Warden", which opens [AutofillActivity]. It also offers to save
 * a new sign-in after one is typed.
 */
class WardenAutofillService : AutofillService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val context = request.fillContexts.lastOrNull() ?: return callback.onSuccess(null)
        val structure = context.structure
        // Asked for by hand (a keyboard's Fill password button, or a text box's Autofill menu item): always answer,
        // with the focused box as the password field if Warden wouldn't have filled it on its own.
        val manual = request.flags and FillRequest.FLAG_MANUAL_REQUEST != 0
        val target = if (manual) FillTarget.manual(structure, if (Build.VERSION.SDK_INT >= 28) context.focusedId else null) else FillTarget.from(structure)
        if (target.isEmpty || target.packageName == packageName) return callback.onSuccess(null)
        val warden = (application as WardenApp).warden
        val response = FillResponse.Builder()
        val vault = warden.vault
        var count = 0
        // Keyboard suggestions (Android 11+), when the keyboard asks for them.
        val inline = if (Build.VERSION.SDK_INT >= 30) request.inlineSuggestionsRequest else null
        val maxInline = if (Build.VERSION.SDK_INT >= 30) inline?.maxSuggestionCount ?: 0 else 0
        fun inlineFor(i: Int, title: String, sub: String) =
            if (Build.VERSION.SDK_INT >= 30 && inline != null && i < maxInline) Inline.presentation(this, inline, i, title, sub) else null
        if (vault != null && target.isIdentity) {
            vault.items.filter { it.type == ItemType.IDENTITY && it.active && !it.reprompt }.take(6).forEach { item ->
                identityDataset(target, item, presentation(this, item.name, identitySubtitle(item)), inlineFor(count, item.name, identitySubtitle(item)))
                    ?.let { response.addDataset(it); count++ }
            }
        } else if (vault != null) {
            target.matches(vault.items).filter { !it.reprompt }.take(6).forEach { item ->
                val ds = if (warden.copyCodeAfterFill && !item.login?.totp.isNullOrEmpty())
                    // Through CodeCopyActivity, which copies the 2-step code, then fills.
                    codeDataset(this, target, item, presentation(this, item.name, item.login?.username ?: ""), inlineFor(count, item.name, item.login?.username ?: ""))
                else dataset(this, target, item, presentation(this, item.name, item.login?.username ?: ""), inlineFor(count, item.name, item.login?.username ?: ""))
                ds?.let { response.addDataset(it); count++ }
            }
        }
        // Always offer the vault: unlock it, or search it when nothing matched.
        val label = if (vault == null) "Unlock Warden" else if (count == 0) "Search Warden" else if (target.isIdentity) "Other identity…" else "Other login…"
        val intent = AutofillActivity.fillIntent(this, target)
        val sender = PendingIntent.getActivity(this, requestCode(target), intent,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender
        val open = Dataset.Builder(presentation(this, label, target.label))
        target.allIds.forEach { open.setValue(it, null) }
        if (Build.VERSION.SDK_INT >= 30) inlineFor(count.coerceAtMost((maxInline - 1).coerceAtLeast(0)), label, "Warden")?.let { Inline.attach(open, it) }
        open.setAuthentication(sender)
        response.addDataset(open.build())
        if (target.passwordIds.isNotEmpty()) {
            val save = SaveInfo.Builder(SaveInfo.SAVE_DATA_TYPE_PASSWORD or (if (target.usernameIds.isNotEmpty()) SaveInfo.SAVE_DATA_TYPE_USERNAME else 0),
                target.allIds.toTypedArray())
            if (Build.VERSION.SDK_INT >= 28) save.setFlags(SaveInfo.FLAG_DELAY_SAVE.takeIf { target.usernameIds.isEmpty() } ?: SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE)
            else save.setFlags(SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE)
            response.setSaveInfo(save.build())
        }
        callback.onSuccess(response.build())
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        val structure = request.fillContexts.lastOrNull()?.structure ?: return callback.onSuccess()
        val target = FillTarget.from(structure)
        val password = target.passwordValue ?: return callback.onSuccess()
        val username = target.usernameValue ?: request.fillContexts.dropLast(1).asReversed()
            .firstNotNullOfOrNull { FillTarget.from(it.structure).usernameValue }
        val warden = (application as WardenApp).warden
        val vault = warden.vault
        if (vault == null) {
            // Locked: unlock first, then save.
            if (Build.VERSION.SDK_INT >= 28) {
                val intent = AutofillActivity.saveIntent(this, target, username, password)
                callback.onSuccess(PendingIntent.getActivity(this, requestCode(target) + 1, intent,
                    PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE).intentSender)
            } else callback.onFailure("Unlock Warden first, then sign in again to save this login.")
            return
        }
        callback.onSuccess()
        scope.launch { saveLogin(this@WardenAutofillService, target, username, password) }
    }

    companion object {
        fun requestCode(t: FillTarget) = (t.packageName + (t.webDomain ?: "")).hashCode() and 0x7fffffff

        fun presentation(context: Context, title: String, subtitle: String): RemoteViews =
            RemoteViews(context.packageName, R.layout.autofill_item).apply {
                setTextViewText(R.id.title, title)
                setTextViewText(R.id.subtitle, subtitle)
            }

        /** A dataset that fills [item]'s username and password into the target's fields. */
        fun dataset(context: Context, t: FillTarget, item: VaultItem, view: RemoteViews, inline: Any? = null): Dataset? {
            val login = item.login ?: return null
            val b = Dataset.Builder(view)
            if (inline != null && Build.VERSION.SDK_INT >= 30) Inline.attach(b, inline)
            var any = false
            login.username?.takeIf { it.isNotEmpty() }?.let { u -> t.usernameIds.forEach { b.setValue(it, AutofillValue.forText(u)); any = true } }
            login.password?.takeIf { it.isNotEmpty() }?.let { p -> t.passwordIds.forEach { b.setValue(it, AutofillValue.forText(p)); any = true } }
            return if (any) b.build() else null
        }

        /** Like [dataset], but picking it runs CodeCopyActivity first (2-step code to the clipboard). */
        fun codeDataset(context: Context, t: FillTarget, item: VaultItem, view: RemoteViews, inline: Any? = null): Dataset? {
            val login = item.login ?: return null
            val users = if (login.username.isNullOrEmpty()) emptyList() else t.usernameIds
            val passwords = if (login.password.isNullOrEmpty()) emptyList() else t.passwordIds
            if (users.isEmpty() && passwords.isEmpty()) return null
            val b = Dataset.Builder(view)
            if (inline != null && Build.VERSION.SDK_INT >= 30) Inline.attach(b, inline)
            // Placeholders only: the values come back from CodeCopyActivity, read from the vault there.
            (users + passwords).forEach { b.setValue(it, null) }
            b.setAuthentication(CodeCopyActivity.sender(context, item.id, users, passwords))
            return b.build()
        }

        /** A dataset that fills an identity's name, email, phone and address into the form's boxes. */
        fun identityDataset(t: FillTarget, item: VaultItem, view: RemoteViews, inline: Any? = null): Dataset? {
            val byKey = item.identity?.byKey ?: return null
            val b = Dataset.Builder(view)
            if (inline != null && Build.VERSION.SDK_INT >= 30) Inline.attach(b, inline)
            var any = false
            t.identityFields.forEach { (id, key) -> FillTarget.identityValue(byKey, key)?.let { b.setValue(id, AutofillValue.forText(it)); any = true } }
            return if (any) b.build() else null
        }

        fun identitySubtitle(item: VaultItem): String = item.identity?.byKey?.let { k -> listOfNotNull(k["email"], k["city"]).joinToString(" · ") }.orEmpty()

        /** Saves a new login, or updates the password of the matching login with the same username. */
        suspend fun saveLogin(context: Context, t: FillTarget, username: String?, password: String) {
            val warden = (context.applicationContext as WardenApp).warden
            val vault = warden.vault ?: return
            val existing = t.matches(vault.items).firstOrNull { (it.login?.username ?: "") == (username ?: "") && it.canEdit }
            try {
                if (existing?.login?.password == password) return
                val draft = existing?.let { ItemDraft.of(it).copy(password = password) }
                    ?: ItemDraft(type = ItemType.LOGIN, name = t.label, username = username.orEmpty(), password = password, uris = listOf(t.uri))
                warden.saveItem(draft)
                Toast.makeText(context, if (existing != null) "Password updated in Warden" else "Saved to Warden", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, "Warden couldn't save it: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
}

/** Ids put into an Intent can't be Parcelable lists on old Androids without care; these helpers keep it simple. */
internal fun Intent.putIds(key: String, ids: List<AutofillId>): Intent = putParcelableArrayListExtra(key, ArrayList(ids))

@Suppress("DEPRECATION")
internal fun Intent.ids(key: String): List<AutofillId> =
    (if (Build.VERSION.SDK_INT >= 33) getParcelableArrayListExtra(key, AutofillId::class.java) else getParcelableArrayListExtra(key)) ?: emptyList()
