/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** Warden's cyan, from its icon. */
val WardenCyan = Color(0xFF00ACC1)

@Composable
fun WardenTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme(primary = Color(0xFF4DD0E1), secondary = Color(0xFF80CBC4))
        else -> lightColorScheme(primary = Color(0xFF00838F), secondary = Color(0xFF00897B))
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** The flat icon colours shared with Post (a colour on a tinted circle), by item type. */
object TypeColors {
    val login = Color(0xFF4285F4)
    val card = Color(0xFF34A853)
    val identity = Color(0xFFEA4335)
    val note = Color(0xFFF9AB00)
    val ssh = Color(0xFF9334E6)
}
