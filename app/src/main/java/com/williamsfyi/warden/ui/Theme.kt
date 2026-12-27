/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.williamsfyi.warden.R

/** Warden's cyan, from its icon. */
val WardenCyan = Color(0xFF00ACC1)

/** Geist (SIL Open Font License), bundled in res/font. */
val Geist = FontFamily(
    Font(R.font.geist_regular, FontWeight.Normal),
    Font(R.font.geist_medium, FontWeight.Medium),
    Font(R.font.geist_semibold, FontWeight.SemiBold),
    Font(R.font.geist_bold, FontWeight.Bold),
)

private fun geistTypography(): Typography {
    val base = Typography()
    fun TextStyle.g(weight: FontWeight? = null, size: Int? = null, track: Double? = null) =
        copy(fontFamily = Geist, fontWeight = weight ?: fontWeight, fontSize = size?.sp ?: fontSize, letterSpacing = track?.sp ?: letterSpacing)
    return Typography(
        displayLarge = base.displayLarge.g(), displayMedium = base.displayMedium.g(), displaySmall = base.displaySmall.g(),
        headlineLarge = base.headlineLarge.g(FontWeight.Bold, 32, -0.6), headlineMedium = base.headlineMedium.g(FontWeight.Bold, 26, -0.4),
        headlineSmall = base.headlineSmall.g(FontWeight.SemiBold),
        titleLarge = base.titleLarge.g(FontWeight.SemiBold, 20, -0.2), titleMedium = base.titleMedium.g(FontWeight.SemiBold, 16),
        titleSmall = base.titleSmall.g(FontWeight.SemiBold),
        bodyLarge = base.bodyLarge.g(size = 16, track = 0.0), bodyMedium = base.bodyMedium.g(size = 14, track = 0.0), bodySmall = base.bodySmall.g(size = 12.5.toInt(), track = 0.0),
        labelLarge = base.labelLarge.g(FontWeight.Medium), labelMedium = base.labelMedium.g(FontWeight.Medium), labelSmall = base.labelSmall.g(FontWeight.Medium),
    )
}

/** Warden's own palette: deep slate with cyan, and a soft grey-white in light mode. */
private val Dark = darkColorScheme(
    primary = Color(0xFF4DD0E1), onPrimary = Color(0xFF00242A), primaryContainer = Color(0xFF00525E), onPrimaryContainer = Color(0xFFB2EBF2),
    secondary = Color(0xFF80CBC4), secondaryContainer = Color(0xFF0E3A41), onSecondaryContainer = Color(0xFFB2EBF2),
    tertiary = Color(0xFF4DD0E1), background = Color(0xFF0D1012), onBackground = Color(0xFFE8ECEE),
    surface = Color(0xFF0D1012), onSurface = Color(0xFFE8ECEE), onSurfaceVariant = Color(0xFF9AA5AB),
    surfaceContainerLowest = Color(0xFF0A0C0E), surfaceContainerLow = Color(0xFF13171A), surfaceContainer = Color(0xFF171C1F),
    surfaceContainerHigh = Color(0xFF1E2427), surfaceContainerHighest = Color(0xFF262D31),
    outline = Color(0xFF3A4348), outlineVariant = Color(0xFF283035), error = Color(0xFFFF8A80),
)

private val Light = lightColorScheme(
    primary = Color(0xFF00838F), onPrimary = Color.White, primaryContainer = Color(0xFFCDF3F7), onPrimaryContainer = Color(0xFF00363D),
    secondary = Color(0xFF00897B), secondaryContainer = Color(0xFFCDF3F7), onSecondaryContainer = Color(0xFF00363D),
    tertiary = Color(0xFF00838F), background = Color(0xFFF2F5F6), onBackground = Color(0xFF14191C),
    surface = Color(0xFFF2F5F6), onSurface = Color(0xFF14191C), onSurfaceVariant = Color(0xFF5C676D),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF8FAFA), surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFE9EEF0), surfaceContainerHighest = Color(0xFFE1E7EA),
    outline = Color(0xFFC3CCD0), outlineVariant = Color(0xFFDCE3E6),
)

@Composable
fun WardenTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = geistTypography(), content = content)
}

/** The flat icon colours shared with Post (a colour on a tinted circle), by item type. */
object TypeColors {
    val login = Color(0xFF4285F4)
    val card = Color(0xFF34A853)
    val identity = Color(0xFFEA4335)
    val note = Color(0xFFF9AB00)
    val ssh = Color(0xFF9334E6)
}
