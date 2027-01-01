package com.dhananjaytech.messages.chat.talk

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.text.LinkKind
import com.dhananjaytech.messages.chat.text.TextLink
import com.dhananjaytech.messages.chat.text.findLinks
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.text.rememberInlineSpace
import com.dhananjaytech.messages.design.text.rememberTextSize
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.Message

/** The words of a scam: its links are closed, and [marked] shows in red what gives it away. Nothing here moves. */
@Composable
internal fun ScamText(message: Message, /** Its words as the screen shows them; amounts can be covered. */ body: String, ink: Color, modifier: Modifier = Modifier, scale: Float = 1f, marked: Boolean = false, onLink: ((TextLink) -> Unit)?) {
    val colors = AppTheme.colors
    val style = AppTheme.type.bubble.let { it.copy(fontSize = it.fontSize * scale, lineHeight = it.fontSize * scale * 1.62f) }
    val find = LocalFind.current()
    val label = stringResource(R.string.chat_link_blocked)
    val links = remember(body) { findLinks(body).filter { it.kind == LinkKind.WEB } }
    val marks = remember(body) { mutableListOf<TextRange>() }
    val text = remember(body, message.insight, colors.set, marked, find) {
        marks.clear()
        buildAnnotatedString {
            var from = 0
            fun words(until: Int) {
                val shift = length - from
                append(body, from, until)
                // The places belong to the words as they came.
                if (marked && body == message.body) message.insight?.scamSpans.orEmpty().forEach { span ->
                    val start = maxOf(span.first, from)
                    val end = minOf(span.last + 1, until)
                    if (start < end) {
                        marks += TextRange(start + shift, end + shift)
                        addStyle(SpanStyle(color = colors.onDanger, fontWeight = FontWeight.SemiBold), start + shift, end + shift)
                    }
                }
                body.places(find).forEach { place ->
                    val start = maxOf(place.first, from)
                    val end = minOf(place.last + 1, until)
                    if (start < end) addStyle(FoundWords, start + shift, end + shift)
                }
                from = until
            }
            links.forEachIndexed { i, link ->
                words(link.range.first)
                appendInlineContent("link$i", label)
                from = link.range.last + 1
            }
            words(body.length)
        }
    }
    val words = rememberTextSize(label, AppTheme.type.label)
    val pill = rememberInlineSpace(DpSize(words.width + 42.dp, words.height + 9.dp), style)
    val inline = links.withIndex().associate { (i, link) ->
        "link$i" to InlineTextContent(pill) {
            Row(
                Modifier.then(if (onLink == null) Modifier else Modifier.smallTap(haptic = false, shape = RoundedCornerShape(8.dp)) { onLink(link) }).drawBehind {
                    val line = 1.5.dp.toPx()
                    drawRoundRect(colors.card, cornerRadius = CornerRadius(8.dp.toPx()))
                    drawRoundRect(colors.error, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(8.dp.toPx()), Stroke(line))
                }.padding(horizontal = 10.dp, vertical = 3.dp),
                Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
            ) {
                AppIcon(LineIcons.Lock, size = 15.dp, tint = colors.error)
                AppText(label, style = AppTheme.type.label, color = colors.error, maxLines = 1)
            }
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    BasicText(
        text,
        modifier.drawBehind {
            val lines = layout?.takeIf { it.layoutInput.text == text } ?: return@drawBehind
            val glyphs = style.fontSize.toPx() * 1.45f
            marks.forEach { mark ->
                val whole = text.text
                lines.pieces(mark.start until mark.end) { line, a, b ->
                    val middle = (lines.getLineTop(line) + lines.getLineBottom(line)) / 2
                    // The mark is wider than its words only over a space or at the end of a line, never over a letter or a full stop.
                    fun room(free: Boolean) = (if (free) 4.dp else 1.dp).toPx()
                    val first = maxOf(mark.start, lines.getLineStart(line))
                    val last = minOf(mark.end, lines.getLineEnd(line, visibleEnd = true))
                    val before = room(first == lines.getLineStart(line) || whole[first - 1].isWhitespace())
                    val after = room(last == lines.getLineEnd(line, visibleEnd = true) || whole[last].isWhitespace())
                    val left = if (b >= a) a - before else b - after
                    drawRoundRect(colors.danger, Offset(left, middle - glyphs / 2), Size(kotlin.math.abs(b - a) + before + after, glyphs), CornerRadius(5.dp.toPx()))
                }
            }
        },
        style, { layout = it }, inlineContent = inline, color = { ink },
    )
}
