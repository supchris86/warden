/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.autofill

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.service.autofill.Dataset
import android.service.autofill.InlinePresentation
import android.view.inputmethod.InlineSuggestionsRequest
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.williamsfyi.warden.MainActivity
import com.williamsfyi.warden.R

/** Suggestions shown in the keyboard's strip (Android 11 and later), alongside the usual drop-down. */
@RequiresApi(30)
object Inline {
    fun presentation(context: Context, request: InlineSuggestionsRequest, index: Int, title: String, subtitle: String): InlinePresentation? {
        val specs = request.inlinePresentationSpecs
        if (specs.isEmpty()) return null
        val spec = specs[index.coerceAtMost(specs.size - 1)]
        if (!UiVersions.getVersions(spec.style).contains(UiVersions.INLINE_UI_VERSION_1)) return null
        // A long press on the suggestion opens Warden.
        val attribution = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val content = InlineSuggestionUi.newContentBuilder(attribution)
            .setTitle(title).apply { if (subtitle.isNotEmpty()) setSubtitle(subtitle) }
            .setStartIcon(Icon.createWithResource(context, R.drawable.ic_autofill))
            .build()
        return InlinePresentation(content.slice, spec, false)
    }

    @Suppress("DEPRECATION")
    fun attach(builder: Dataset.Builder, presentation: Any) {
        builder.setInlinePresentation(presentation as InlinePresentation)
    }
}
