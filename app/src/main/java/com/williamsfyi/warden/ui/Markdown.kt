/*
 * Warden - a Vaultwarden client for Android.
 * Copyright (C) 2026 supchris86. GPL-3.0-or-later.
 */
package com.williamsfyi.warden.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.sp

/**
 * Notes in Markdown (as in 1Password): headings (#), lists (- or 1.), quotes (>), code (` and ```), **bold**, *italic*,
 * ~~struck~~ and links ([text](https://…) or a bare https:// address). Plain notes look exactly as before.
 */
object Markdown {
    data class Style(val text: Color, val muted: Color, val link: Color, val codeBg: Color)

    fun render(src: String, s: Style): AnnotatedString = buildAnnotatedString {
        var inCode = false
        val lines = src.replace("\r\n", "\n").split('\n')
        lines.forEachIndexed { idx, raw ->
            val line = raw.trimEnd()
            if (line.trimStart().startsWith("```")) { inCode = !inCode; return@forEachIndexed }
            if (inCode) {
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = s.codeBg)) { append(raw) }
            } else {
                val t = line.trimStart()
                val heading = Regex("^(#{1,6})\\s+(.*)").find(t)
                when {
                    heading != null -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold,
                        fontSize = when (heading.groupValues[1].length) { 1 -> 22.sp; 2 -> 19.sp; else -> 17.sp })) { inline(heading.groupValues[2], s) }
                    t == "---" || t == "***" || t == "___" -> withStyle(SpanStyle(color = s.muted)) { append("──────────") }
                    Regex("^[-*+]\\s+\\[( |x|X)]\\s+").containsMatchIn(t) -> {
                        val done = t[3].lowercaseChar() == 'x'
                        append(if (done) "☑  " else "☐  ")
                        withStyle(if (done) SpanStyle(color = s.muted, textDecoration = TextDecoration.LineThrough) else SpanStyle()) { inline(t.substring(6), s) }
                    }
                    Regex("^[-*+]\\s+").containsMatchIn(t) -> {
                        append("  ".repeat((line.length - t.length) / 2)); append("•  "); inline(t.replaceFirst(Regex("^[-*+]\\s+"), ""), s)
                    }
                    Regex("^\\d+[.)]\\s+").containsMatchIn(t) -> { append(t.substringBefore(' ')); append("  "); inline(t.substringAfter(' ').trimStart(), s) }
                    t.startsWith(">") -> withStyle(SpanStyle(color = s.muted, fontStyle = FontStyle.Italic)) { append("▎ "); inline(t.removePrefix(">").trimStart(), s) }
                    else -> inline(line, s)
                }
            }
            if (idx < lines.lastIndex) append('\n')
        }
    }

    private val INLINE = Regex(
        "\\*\\*(.+?)\\*\\*|__(.+?)__|~~(.+?)~~|`([^`]+)`|\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)|(?<![\\w*])\\*(?!\\s)(.+?)(?<!\\s)\\*(?![\\w*])|(?<!\\w)_(?!\\s)(.+?)(?<!\\s)_(?!\\w)|(https?://[^\\s)]+)"
    )

    private fun AnnotatedString.Builder.inline(text: String, s: Style) {
        var at = 0
        for (m in INLINE.findAll(text)) {
            append(text.substring(at, m.range.first))
            val g = m.groupValues
            when {
                g[1].isNotEmpty() || g[2].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { inline(g[1].ifEmpty { g[2] }, s) }
                g[3].isNotEmpty() -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { inline(g[3], s) }
                g[4].isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = s.codeBg)) { append(g[4]) }
                g[5].isNotEmpty() -> link(g[5], g[6], s)
                g[7].isNotEmpty() || g[8].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { inline(g[7].ifEmpty { g[8] }, s) }
                g[9].isNotEmpty() -> link(g[9].trimEnd('.', ',', ';', ':'), g[9].trimEnd('.', ',', ';', ':'), s).also {
                    append(g[9].substring(g[9].trimEnd('.', ',', ';', ':').length))
                }
            }
            at = m.range.last + 1
        }
        append(text.substring(at))
    }

    private fun AnnotatedString.Builder.link(label: String, url: String, s: Style) {
        withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = s.link, textDecoration = TextDecoration.Underline)))) { append(label) }
    }
}

@Composable
fun MarkdownText(text: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val style = Markdown.Style(cs.onSurface, cs.onSurfaceVariant, cs.primary, cs.surfaceVariant)
    val rendered = remember(text, style) { Markdown.render(text, style) }
    Text(rendered, style = MaterialTheme.typography.bodyLarge, color = cs.onSurface, modifier = modifier)
}
