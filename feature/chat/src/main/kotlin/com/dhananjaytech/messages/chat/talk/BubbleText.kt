package com.dhananjaytech.messages.chat.talk

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.Cue
import com.dhananjaytech.messages.chat.text.TextLink
import com.dhananjaytech.messages.chat.text.findLinks
import com.dhananjaytech.messages.design.text.payColours
import com.dhananjaytech.messages.design.text.withPay
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.payee
import com.dhananjaytech.messages.model.placeOf
import kotlin.math.abs

/** The text that the find bar looks for, so every bubble can mark it. */
internal val LocalFind = staticCompositionLocalOf<() -> String> { { "" } }

/** Yellow under what the find bar has found. */
internal val FoundWords = SpanStyle(background = Color(0xFFFFD54A), color = Color(0xFF14162B))

/** All places of [words] in this text, without regard to capitals. */
internal fun String.places(words: String): List<IntRange> {
    if (words.isBlank()) return emptyList()
    val out = mutableListOf<IntRange>()
    var from = indexOf(words, ignoreCase = true)
    while (from >= 0) {
        out += from until from + words.length
        from = indexOf(words, from + words.length, ignoreCase = true)
    }
    return out
}

/** A line that is drawn under some [words] of a message. */
@Immutable
internal class Underline(val words: IntRange, val cue: Cue, val color: () -> Color)

/** Each line that [words] stand on, with the places where they begin and end there. */
internal inline fun TextLayoutResult.pieces(words: IntRange, each: (line: Int, from: Float, to: Float) -> Unit) {
    for (line in getLineForOffset(words.first)..getLineForOffset(words.last)) {
        val start = maxOf(words.first, getLineStart(line))
        val end = minOf(words.last + 1, getLineEnd(line, visibleEnd = true))
        if (start >= end) continue
        val a = getHorizontalPosition(start, true)
        each(line, a, if (end == getLineEnd(line, true)) getLineRight(line).takeIf { it > a } ?: getLineLeft(line) else getHorizontalPosition(end, true))
    }
}

/**
 * A message's words with links that can be tapped and found words marked. With [maxLines] it is cut, but never while it
 * holds a found word. The [code] of a payment gives the amount and the merchant their colours, as they can be read
 * on the [ground]; covered amounts have none.
 */
@Composable
internal fun BubbleText(
    text: String, ink: Color, scale: Float, modifier: Modifier = Modifier, style: TextStyle = AppTheme.type.bubble,
    marks: List<IntRange> = emptyList(), mark: Color = Color.Unspecified, underline: Underline? = null, maxLines: Int = Int.MAX_VALUE, code: Detail.Otp? = null, ground: Color = AppTheme.colors.card, onLink: ((TextLink) -> Unit)?,
) {
    val find = LocalFind.current()
    val links = remember(text) { findLinks(text) }
    val scaled = remember(style, scale) { if (scale == 1f) style else style.copy(fontSize = style.fontSize * scale) }
    val matches = remember(text, find) { text.places(find) }
    if (links.isEmpty() && marks.isEmpty() && matches.isEmpty() && code?.amount == null && underline == null) {
        BasicText(text, modifier, scaled, overflow = TextOverflow.Ellipsis, maxLines = maxLines, color = ColorProducer { ink })
        return
    }
    val paid = remember(text, code) { text.withPay(code?.amount?.let(text::placeOf), code?.payee) }.payColours(ground)
    val shown: AnnotatedString = remember(paid, matches, ink, links, marks, mark, onLink) {
        buildAnnotatedString {
            append(paid)
            val plain = TextLinkStyles(
                SpanStyle(textDecoration = TextDecoration.Underline, fontWeight = FontWeight.Medium),
                pressedStyle = SpanStyle(background = ink.copy(alpha = 0.16f)),
            )
            if (onLink != null) links.forEach { link ->
                addLink(LinkAnnotation.Clickable(link.target, plain) { onLink(link) }, link.range.first, link.range.last + 1)
            }
            marks.forEach { addStyle(SpanStyle(background = mark), it.first, it.last + 1) }
            matches.forEach { addStyle(FoundWords, it.first, it.last + 1) }
        }
    }
    // Compose gives every link its own place without words. TalkBack gets each link as an action with its text instead.
    val open = if (links.isEmpty() || onLink == null) "" else stringResource(R.string.chat_open_this)
    val spoken = if (onLink == null || links.isEmpty()) Modifier else Modifier.clearAndSetSemantics {
        this.text = shown
        customActions = links.map { link -> CustomAccessibilityAction(open.format(text.substring(link.range))) { onLink(link); true } }
    }
    var lines by remember { mutableStateOf<TextLayoutResult?>(null) }
    val drawn = if (underline == null) Modifier else Modifier.drawBehind {
        val layout = lines?.takeIf { it.layoutInput.text.text == text } ?: return@drawBehind
        var whole = 0f
        layout.pieces(underline.words) { _, a, b -> whole += abs(b - a) }
        var left = whole * underline.cue.size(0f, 0.45f, 0.9f, 1f)
        layout.pieces(underline.words) { line, a, b ->
            val part = left.coerceIn(0f, abs(b - a))
            left -= part
            val y = layout.getLineBaseline(line) + 4.dp.toPx()
            if (part > 0f) drawLine(underline.color(), Offset(a, y), Offset(if (b >= a) a + part else a - part, y), 2.dp.toPx(), alpha = underline.cue.alpha)
        }
    }
    BasicText(
        shown, modifier.then(spoken).then(drawn), scaled,
        if (underline == null) null else { layout -> lines = layout }, TextOverflow.Ellipsis,
        maxLines = if (matches.isEmpty()) maxLines else Int.MAX_VALUE, color = ColorProducer { ink },
    )
}
