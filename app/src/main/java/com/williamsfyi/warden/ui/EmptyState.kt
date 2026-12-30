/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. Licensed under the GNU GPL v3 (see LICENSE).
 */
package com.williamsfyi.warden.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** The pictures on screens with nothing on them yet: the same set as Warden for Brave's. */
enum class EmptyArt { HISTORY, SEND, SEARCH, VAULT, FOLDER, APPROVALS }

/** A picture, a heading, a line and optionally an action, centred: what a screen says while it has nothing to show. */
@Composable
fun EmptyState(art: EmptyArt, heading: String, text: String? = null, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val primary = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.onSurface
    val card = MaterialTheme.colorScheme.surface
    Column(modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.size(132.dp, 120.dp)) { drawArt(art, primary, ink, card) }
        Text(heading, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        action?.invoke()
    }
}

// Drawn on a 120 x 110 grid, scaled to the canvas.
private fun DrawScope.drawArt(art: EmptyArt, primary: Color, ink: Color, card: Color) {
    val k = size.width / 120f
    fun o(x: Float, y: Float) = Offset(x * k, y * k)
    fun sz(w: Float, h: Float) = Size(w * k, h * k)
    val tint = primary.copy(alpha = 0.16f)
    val thin = Stroke(2.5f * k, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val thick = Stroke(3.5f * k, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun box(x: Float, y: Float, w: Float, h: Float, r: Float, fill: Color, line: Color) {
        drawRoundRect(fill, o(x, y), sz(w, h), CornerRadius(r * k)); drawRoundRect(line, o(x, y), sz(w, h), CornerRadius(r * k), style = thin)
    }
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, c: Color, s: Stroke = thin) = drawLine(c, o(x1, y1), o(x2, y2), s.width, s.cap)
    fun path(c: Color, fill: Color?, vararg pts: Pair<Float, Float>) {
        val p = Path().apply { moveTo(pts[0].first * k, pts[0].second * k); pts.drop(1).forEach { lineTo(it.first * k, it.second * k) }; close() }
        if (fill != null) drawPath(p, fill)
        drawPath(p, c, style = thin)
    }
    when (art) {
        EmptyArt.HISTORY -> {
            drawCircle(tint, 34 * k, o(60f, 58f)); drawCircle(primary, 34 * k, o(60f, 58f), style = thin)
            line(60f, 38f, 60f, 58f, primary, thick); line(60f, 58f, 74f, 67f, primary, thick)
            box(78f, 76f, 36f, 20f, 6f, card, ink)
            listOf(87f, 96f, 105f).forEach { drawCircle(ink, 2f * k, o(it, 86f)) }
        }
        EmptyArt.SEND -> {
            box(30f, 18f, 52f, 66f, 8f, tint, primary)
            drawRoundRect(primary, o(44f, 46f), sz(22f, 16f), CornerRadius(3 * k))
            drawArc(primary, 180f, 180f, false, o(49f, 35f), sz(12f, 12f), style = thin)
            path(ink, card, 64f to 70f, 112f to 44f, 100f to 98f, 86f to 84f, 76f to 96f, 78f to 80f)
            line(78f, 80f, 112f, 44f, ink)
        }
        EmptyArt.SEARCH -> {
            box(18f, 22f, 70f, 60f, 10f, tint, primary)
            line(30f, 40f, 64f, 40f, primary, thick); line(30f, 52f, 54f, 52f, primary, thick); line(30f, 64f, 58f, 64f, primary, thick)
            drawCircle(card, 16 * k, o(84f, 74f)); drawCircle(ink, 16 * k, o(84f, 74f), style = thick)
            line(96f, 86f, 108f, 98f, ink, Stroke(4.5f * k, cap = StrokeCap.Round))
        }
        EmptyArt.VAULT -> {
            box(20f, 24f, 80f, 62f, 12f, tint, primary)
            drawCircle(card, 14 * k, o(60f, 55f)); drawCircle(ink, 14 * k, o(60f, 55f), style = thin)
            drawCircle(primary, 4 * k, o(60f, 55f))
            line(30f, 86f, 30f, 92f, primary, thick); line(90f, 86f, 90f, 92f, primary, thick)
            path(primary, primary, 98f to 20f, 102f to 28f, 110f to 32f, 102f to 36f, 98f to 44f, 94f to 36f, 86f to 32f, 94f to 28f)
        }
        EmptyArt.FOLDER -> {
            path(primary, tint, 18f to 30f, 46f to 30f, 54f to 38f, 102f to 38f, 102f to 86f, 18f to 86f)
            box(30f, 48f, 60f, 30f, 6f, card, ink)
            line(40f, 63f, 80f, 63f, primary, thick)
        }
        EmptyArt.APPROVALS -> {
            box(22f, 18f, 44f, 76f, 9f, tint, primary)
            line(38f, 86f, 50f, 86f, primary, thick)
            drawCircle(card, 20 * k, o(84f, 62f)); drawCircle(ink, 20 * k, o(84f, 62f), style = thin)
            line(75f, 62f, 81f, 68f, primary, thick); line(81f, 68f, 93f, 55f, primary, thick)
        }
    }
}
