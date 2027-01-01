package com.dhananjaytech.messages.design.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shadow as TextShadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.sensitiveContent
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.dhananjaytech.messages.design.R
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.HopText
import com.dhananjaytech.messages.design.motion.MotionOf
import com.dhananjaytech.messages.design.motion.PaperBits
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.motion.StrikeText
import com.dhananjaytech.messages.design.motion.SwapIcon
import com.dhananjaytech.messages.design.motion.fourFrames
import com.dhananjaytech.messages.design.motion.rememberMoment
import com.dhananjaytech.messages.design.motion.tearOff
import com.dhananjaytech.messages.design.theme.AppColors
import com.dhananjaytech.messages.design.text.payAmount
import com.dhananjaytech.messages.design.text.payee
import com.dhananjaytech.messages.design.text.rememberTextDensity
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.LocalCodesHiddenWhenShared
import com.dhananjaytech.messages.design.theme.MotionPart
import com.dhananjaytech.messages.design.theme.TicketStyle
import com.dhananjaytech.messages.design.theme.contrast
import com.dhananjaytech.messages.design.theme.mixInto
import com.dhananjaytech.messages.design.theme.readOn
import com.dhananjaytech.messages.design.theme.readableOn
import kotlin.math.ceil
import kotlin.math.roundToInt

private const val Dots = 13

/** Small is one line with the code and Copy. Large is the same ticket, a fifth bigger. */
enum class TicketSize { Small, Medium, Large }

/**
 * The code ticket: what it is for, the code, the bank and the time left, a dotted tear line and a large round Copy.
 *
 * [timeLeft] is 1 when fresh and 0 when expired; the dots go out one by one. While [copied] the stub hangs torn off
 * and shows a check. Change [copied] at once in `onCopy`; the drawing follows. Give [color] for another ticket, such
 * as `OrdersColor.Ticket` for a delivery code. A long code gets smaller, it is never cut.
 *
 * When the same sender sends a new [code] while the ticket is on the screen, two brackets close around the new digits.
 * Put the ticket in `key(sender)`, so that another sender's code does not count as new.
 *
 * A payment stands out: `"₹2,499 at Myntra".withPay("₹2,499", "Myntra")` as [purpose] gives the amount a label in the
 * colour of money that goes out and the merchant a colour of its own. Then the small ticket says it too.
 */
@Composable
fun CodeTicket(
    purpose: AnnotatedString,
    code: String,
    meta: String,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
    timeLeft: Float = 1f,
    copied: Boolean = false,
    color: Color = Color.Unspecified,
    size: TicketSize = TicketSize.Medium,
    onOpen: (() -> Unit)? = null,
) = MotionOf(MotionPart.Ticket) {
    val fresh = rememberFreshCode(code)
    val place = modifier.hiddenWhenShared()
    // A new code starts whole: nothing of the old copy, tear or hop is left.
    key(code) { when (size) {
        TicketSize.Small -> SlimTicket(purpose, code, meta, onCopy, place, copied, color, fresh, onOpen)
        TicketSize.Medium -> FullTicket(purpose, code, meta, onCopy, place, timeLeft, copied, color, fresh, onOpen)
        TicketSize.Large -> Box(place) {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides remember(density) { Density(density.density * 1.2f, density.fontScale.coerceAtMost(1.6f)) }) {
                FullTicket(purpose, code, meta, onCopy, Modifier, timeLeft, copied, color, fresh, onOpen)
            }
        }
    } }
}

@Composable
fun CodeTicket(
    purpose: String,
    code: String,
    meta: String,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
    timeLeft: Float = 1f,
    copied: Boolean = false,
    color: Color = Color.Unspecified,
    size: TicketSize = TicketSize.Medium,
    onOpen: (() -> Unit)? = null,
) = CodeTicket(remember(purpose) { AnnotatedString(purpose) }, code, meta, onCopy, modifier, timeLeft, copied, color, size, onOpen)

/** What the code is for, in one line. The amount of a payment is never cut, also where the merchant stands before it. */
@Composable
private fun PurposeLine(purpose: AnnotatedString, paint: TicketPaint, modifier: Modifier = Modifier) {
    val type = AppTheme.type
    val style = type.cardTitle.capped(1.3f)
    val sum = purpose.payAmount ?: return AppText(purpose, modifier, style, paint.ink, maxLines = 1)
    val parts = remember(purpose, paint.payee) {
        val text = purpose.text
        val ends = text.substring(0, sum.first).trimEnd().length
        val starts = text.length - text.substring(sum.last + 1).trimStart().length
        fun part(from: Int, to: Int) = purpose.subSequence(from, to).let { part ->
            buildAnnotatedString { append(part); part.payee?.let { addStyle(SpanStyle(paint.payee), it.first, it.last + 1) } }
        }
        part(0, ends) to part(starts, text.length)
    }
    Row(modifier.clearAndSetSemantics { this.text = purpose }, Arrangement.spacedBy(6.dp)) {
        val rest = @Composable { part: AnnotatedString -> if (part.isNotEmpty()) AppText(part, Modifier.weight(1f, fill = false).alignByBaseline(), style, paint.ink, maxLines = 1) }
        rest(parts.first)
        AppText(
            purpose.text.substring(sum),
            Modifier.alignByBaseline().drawBehind { drawRoundRect(paint.label, cornerRadius = CornerRadius(6.dp.toPx())) }.padding(horizontal = 6.dp),
            type.amount.capped(1.3f).code(), paint.onLabel, maxLines = 1,
        )
        rest(parts.second)
    }
}

/** Android 15 and later show viewers of a shared or recorded screen no code, when the user wants that. */
@Composable
private fun Modifier.hiddenWhenShared() = if (LocalCodesHiddenWhenShared.current) sensitiveContent(true) else this

/** 1 at rest; runs 0 to 1 when one readable code replaces another. A code that is hidden or uncovered is not new. */
@Composable
private fun rememberFreshCode(code: String): State<Float> {
    val before = remember { arrayOf(code) }
    val readable = before[0].all { it.isLetterOrDigit() || it in " -" } && code.all { it.isLetterOrDigit() || it in " -" }
    val run = rememberMoment(code, plays = readable && AppTheme.motion.marks(editing = false)) { it.tween(if (it.lively) 200 else 100, easing = LinearEasing) }
    SideEffect { before[0] = code }
    return run
}

/** Two brackets that close around the digits and go. Calm: they are there and fade. */
@Composable
private fun Modifier.freshBrackets(fresh: State<Float>, ink: Color): Modifier {
    val lively = AppTheme.motion.lively
    return drawBehind {
        val t = fresh.value
        if (t >= 1f) return@drawBehind
        val gap = (if (lively) fourFrames(t, 9f, 5f, 2f, 2f) else 2f).dp.toPx()
        val color = ink.copy(alpha = ink.alpha * if (lively) fourFrames(t, 1f, 1f, 1f, 0f) else 1f - t)
        val line = 2.dp.toPx()
        val foot = 5.dp.toPx()
        val top = size.height * 0.07f // The feet stay above and below the digits.
        val bottom = size.height * 0.86f
        for (side in intArrayOf(-1, 1)) {
            val x = if (side < 0) -gap else size.width + gap
            drawPath(
                Path().apply { moveTo(x - side * foot, top); lineTo(x, top); lineTo(x, bottom); lineTo(x - side * foot, bottom) },
                color, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

private fun digits(code: String) = code.filterNot { it == ' ' }.toList().joinToString(" ")

@Composable
private fun SlimTicket(purpose: AnnotatedString, code: String, meta: String, onCopy: () -> Unit, modifier: Modifier, copied: Boolean, color: Color, fresh: State<Float>, onOpen: (() -> Unit)?) {
    val colors = AppTheme.colors
    val type = AppTheme.type
    val paint = ticketPaint(AppTheme.spec.ticketStyle, colors, color)
    val shape = RoundedCornerShape(AppTheme.shapes.ticketRadius)
    val spoken = stringResource(if (copied) R.string.common_copied else R.string.common_copy)
    Row(
        modifier.fillMaxWidth()
            .drawWithCache {
                val outline = shape.createOutline(size, layoutDirection, this)
                val brush = Brush.horizontalGradient(*paint.fill)
                onDrawBehind {
                    drawOutline(outline, brush)
                    if (paint.edge.alpha > 0f) drawOutline(outline, paint.edge, style = Stroke(1.dp.toPx()))
                }
            }
            .clip(shape)
            .then(if (onOpen == null) Modifier else Modifier.tap(label = stringResource(R.string.design_open_message), onClick = onOpen))
            .heightIn(min = 62.dp).padding(start = 18.dp, end = 7.dp, top = 6.dp, bottom = 6.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
            if (purpose.payAmount != null) PurposeLine(purpose, paint)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                HopText(remember(code) { spacedCode(code) }, copied, Modifier.freshBrackets(fresh, paint.code).semantics { contentDescription = digits(code) }, type.figure.capped(1.3f).code(), paint.code, plays = copied)
                if (!AppTheme.bigText) AppText(meta, Modifier.weight(1f), type.meta, paint.ink.copy(alpha = 0.94f), maxLines = 1)
            }
        }
        Box(
            Modifier.size(Finger).clip(CircleShape).tap(haptic = false, onClick = onCopy.withConfirm()).semantics { contentDescription = spoken },
            Alignment.Center,
        ) { CopyDisc(copied, 42.dp, { paint.disc }) { paint.onDisc } }
    }
}

@Composable
private fun FullTicket(
    purpose: AnnotatedString, code: String, meta: String, onCopy: () -> Unit, modifier: Modifier, timeLeft: Float, copied: Boolean, color: Color, fresh: State<Float>,
    onOpen: (() -> Unit)?,
) {
    val colors = AppTheme.colors
    val type = AppTheme.type
    val radius = AppTheme.shapes.ticketRadius
    val copyText = stringResource(R.string.common_copy)
    val copiedText = stringResource(R.string.common_copied)
    val paint = ticketPaint(AppTheme.spec.ticketStyle, colors, color)
    val stub = 92.dp
    // The seam opens from the top: its dots go out one after another.
    val seam = animateFloatAsState(if (copied) 1f else 0f, AppTheme.motion.fade(140), label = "seam")
    val height = 66.dp + 38.dp.withText(1.7f)
    Box(modifier.fillMaxWidth().padding(bottom = if (colors.isDark) 0.dp else 2.dp)) {
        if (!colors.isDark) {
            // Each half has its own shadow, so none stays in the gap. While they touch, the two look like one.
            val shadow = Shadow(14.dp, paint.shadow, offset = DpOffset(0.dp, 6.dp))
            Row(Modifier.fillMaxWidth().height(height)) {
                Spacer(Modifier.weight(1f).fillMaxHeight().dropShadow(RoundedCornerShape(topStart = radius, bottomStart = radius), shadow))
                Spacer(Modifier.width(stub).fillMaxHeight().tearOff(copied).dropShadow(RoundedCornerShape(topEnd = radius, bottomEnd = radius), shadow))
            }
        }
        Row(Modifier.fillMaxWidth().height(height)) {
            val open = remember { MutableInteractionSource() }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .ticketPart(radius, startPart = true, paint, whole = { it + stub.toPx() }, shift = 0f)
                    .clip(RoundedCornerShape(topStart = radius, bottomStart = radius))
                    .then(if (onOpen == null) Modifier else Modifier.tap(label = stringResource(R.string.design_open_message), source = open, onClick = onOpen))
                    .padding(start = 18.dp, end = 14.dp),
                Arrangement.Center,
            ) {
                PurposeLine(purpose, paint)
                HopText(
                    remember(code) { spacedCode(code) }, copied, Modifier.freshBrackets(fresh, paint.code).semantics { contentDescription = digits(code) },
                    type.ticketCode.capped(1.2f).code().let { if (paint.halo.alpha == 0f) it else it.copy(shadow = TextShadow(paint.halo, blurRadius = 40f)) }, paint.code, plays = copied,
                )
                AppText(meta, style = type.meta.capped(1.5f), color = paint.ink.copy(alpha = 0.94f), maxLines = 1)
            }
            Box(Modifier.width(stub).fillMaxHeight()) {
                // Only the paper swings. Copy stays under the finger and its word stays straight.
                Spacer(Modifier.fillMaxSize().tearOff(copied).ticketPart(radius, startPart = false, paint, whole = { it }, shift = 1f))
                Column(
                    Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(topEnd = radius, bottomEnd = radius))
                        .tap(haptic = false, onClick = onCopy.withConfirm())
                        .semantics(mergeDescendants = true) { contentDescription = if (copied) copiedText else copyText },
                    Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
                    Alignment.CenterHorizontally,
                ) {
                    CopyDisc(copied, 44.dp, { paint.disc }) { paint.onDisc }
                    AppText(if (copied) copiedText else copyText, style = type.label.capped(1.4f), color = paint.stub, maxLines = 1)
                }
            }
        }
        // The tear line: a dot for each slice of the time that is left.
        Spacer(
            Modifier.matchParentHeightLine(height).align(Alignment.TopEnd).padding(end = stub - 2.dp).drawBehind {
                val lit = ceil(timeLeft.coerceIn(0f, 1f) * Dots).toInt()
                val r = 2.dp.toPx()
                val top = 14.dp.toPx()
                val step = (size.height - 2 * top - 2 * r) / (Dots - 1)
                for (i in 0 until Dots) {
                    val on = i >= Dots - lit
                    val left = (i + 1 - seam.value * Dots).coerceIn(0f, 1f)
                    if (left > 0f) drawCircle(paint.dots.copy(alpha = (if (on) 0.95f else 0.24f) * left), r, Offset(size.width / 2, top + r + step * i))
                }
            },
        )
        PaperBits(copied, Modifier.matchParentHeightLine(height).align(Alignment.TopEnd).padding(end = stub - 2.dp), paint.bits)
    }
}

private fun Modifier.matchParentHeightLine(height: Dp) = this.height(height).width(94.dp)

@Composable
private fun (() -> Unit).withConfirm(): () -> Unit {
    val haptics = AppTheme.haptics
    return { haptics.confirm(); this() }
}

/** The colours of a ticket. [label] is behind the amount of a payment. */
internal class TicketPaint(
    val fill: Array<Pair<Float, Color>>, val ink: Color, val code: Color, val stub: Color, val dots: Color,
    val disc: Color, val onDisc: Color, val shadow: Color, val label: Color, val onLabel: Color, val payee: Color,
    val edge: Color = Color.Transparent, val halo: Color = Color.Transparent,
) {
    /** Torn paper: the ticket's own colours, a light one and a spark. */
    val bits = listOf(fill.first().second, fill.last().second, fill.first().second.mixInto(Color.White, 0.45f), Color(0xFFE8A13A))
}

/** Reds, oranges and browns darken to brown. With the violet of the other colours they would turn grey. */
private fun warm(color: Color) = color.red > color.blue * 1.6f && color.red > color.green

/** Warm and light, so the merchant stands apart from the white words. Lighter on a ticket that is not dark enough for it. */
private fun goldOn(fill: Array<Pair<Float, Color>>): Color {
    val gold = Color(0xFFFFE08A)
    var share = 1f
    while (share > 0f && fill.any { contrast(gold.mixInto(Color.White, share), it.second) < 4.5f }) share -= 0.1f
    return gold.mixInto(Color.White, share.coerceAtLeast(0f))
}

internal fun ticketPaint(style: TicketStyle, colors: AppColors, color: Color): TicketPaint {
    val own = color != Color.Unspecified
    val start = if (own) color.mixInto(Color.Black, if (colors.isDark) 0.74f else 0.87f) else colors.ticketStart
    val end = if (own) color.mixInto(if (warm(color)) Color(0xFF14040A) else Color(0xFF12082E), if (colors.isDark) 0.42f else 0.54f) else colors.ticketEnd
    val white = Color.White
    val glow = Color(0xFFC9BEFF)
    val money = colors.moneyOutOnWhite
    return when (style) {
        TicketStyle.Classic -> arrayOf(0f to start, 1f to end).let { TicketPaint(it, white, white, white, white, white, start, start.copy(alpha = 0.26f), white, money, goldOn(it)) }
        TicketStyle.Paper -> {
            val mark = if (own) colors.tones(color).ink else colors.accent
            val label = colors.moneyOut.mixInto(colors.card, 0.12f)
            TicketPaint(
                arrayOf(0f to colors.card, 1f to colors.card), colors.ink, colors.ink, if (own) mark else colors.onAccentSoft, mark, mark,
                if (own) readableOn(mark) else colors.onAccent, colors.shadow.copy(alpha = 0.10f), label, colors.moneyOut.readOn(label), colors.payee.readOn(colors.card), colors.ink.copy(alpha = 0.16f),
            )
        }
        TicketStyle.Night -> arrayOf(0f to Color(0xFF0E0C1C), 1f to Color(0xFF221A48)).let {
            TicketPaint(
                it, white, glow, white, glow, glow, Color(0xFF17122E), Color(0xFF0E0C1C).copy(alpha = 0.26f), white, money, goldOn(it),
                if (colors.isDark) Color(0xFF8F7BFF).copy(alpha = 0.55f) else Color.Transparent, Color(0xFF9678FF).copy(alpha = 0.85f),
            )
        }
        TicketStyle.Sunset -> arrayOf(0f to Color(0xFF5B2BD0), 0.58f to Color(0xFFC22A72), 1f to Color(0xFFC2410C)).let {
            TicketPaint(it, white, white, white, white, white, Color(0xFFA3255F), Color(0xFFC22A72).copy(alpha = 0.26f), white, money, goldOn(it))
        }
    }
}

/** "482 916" keeps its order on a phone whose language is written from the right. */
private fun TextStyle.code() = copy(textDirection = TextDirection.Ltr)

/** The gap between two groups of digits, as wide as in the design. */
private fun spacedCode(code: String) = buildAnnotatedString {
    code.forEach { if (it == ' ') withStyle(SpanStyle(letterSpacing = 0.12.em)) { append(it) } else append(it) }
}

/** One half of a ticket with round bites at the tear line. Both halves share one gradient. [startPart] is the half with the code; from right to left all is mirrored. */
private fun Modifier.ticketPart(radius: Dp, startPart: Boolean, paint: TicketPaint, whole: androidx.compose.ui.unit.Density.(Float) -> Float, shift: Float): Modifier =
    drawWithCache {
        val r = radius.toPx()
        val bite = 8.dp.toPx()
        val w = size.width
        val h = size.height
        val body = Path().apply {
            val corner = CornerRadius(r)
            addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                    Rect(0f, 0f, w, h),
                    topLeft = if (startPart) corner else CornerRadius.Zero, bottomLeft = if (startPart) corner else CornerRadius.Zero,
                    topRight = if (startPart) CornerRadius.Zero else corner, bottomRight = if (startPart) CornerRadius.Zero else corner,
                ),
            )
        }
        val x = if (startPart) w else 0f
        val bites = Path().apply {
            addOval(Rect(Offset(x, 0f), bite))
            addOval(Rect(Offset(x, h), bite))
        }
        val shape = Path.combine(PathOperation.Difference, body, bites)
        val total = 366.dp.toPx().coerceAtLeast(whole(w))
        val offset = if (shift == 0f) 0f else w - total
        // 115 degrees, as in the design.
        val brush = Brush.linearGradient(*paint.fill, start = Offset(offset + total * 0.06f, -h * 0.35f), end = Offset(offset + total * 0.94f, h * 1.35f))
        val side = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
        onDrawBehind {
            scale(side, 1f) {
                drawPath(shape, brush)
                if (paint.edge.alpha > 0f) drawPath(shape, paint.edge, style = Stroke(1.dp.toPx()))
            }
        }
    }

/** The round Copy mark. It turns into a check at once when [copied]; only the new mark moves, it pops up to its size. */
@Composable
fun CopyDisc(copied: Boolean, size: Dp, fill: () -> Color, ink: () -> Color) {
    val done = animateFloatAsState(if (copied) 1f else 0f, AppTheme.motion.spring(Springs.Pop), label = "copied")
    Box(Modifier.size(size).drawBehind { drawCircle(fill()) }, Alignment.Center) {
        AppIcon(
            if (copied) LineIcons.Check else LineIcons.Copy, ink,
            Modifier.graphicsLayer { val p = 0.6f + 0.4f * if (copied) done.value else 1f - done.value; scaleX = p; scaleY = p },
            size * if (copied) 0.5f else 0.45f,
        )
    }
}

/** How far the small chip stands out of its line of text, above and below. */
private val ChipRoom = 3.dp

/**
 * A code that copies when tapped. Small sits in a list row; [large] is for a detail screen, where copying is the main
 * action, with the same round Copy as the ticket. [small] is for a number that is only a detail of its card, such as a
 * PNR: its text is smaller than the card's title. It reacts on 48 dp like the others.
 */
@Composable
fun CopyChip(code: String, color: Color, onCopy: () -> Unit, modifier: Modifier = Modifier, copied: Boolean = false, large: Boolean = false, label: String? = null, small: Boolean = false) {
    val colors = AppTheme.colors
    val place = modifier.hiddenWhenShared()
    val type = AppTheme.type
    val ink = { colors.tones(color).ink }
    val spoken = stringResource(if (copied) R.string.design_copied_code else R.string.design_copy_code, code)
    val source = remember { MutableInteractionSource() }
    val corner = if (large) 18.dp else 8.dp
    // The gaps of the dashed edge close; then the line is whole.
    val closed = animateFloatAsState(if (copied) 1f else 0f, AppTheme.motion.tween(180), label = "edge")
    val dashed = Modifier.drawWithCache {
        val r = CornerRadius(corner.toPx())
        val line = (if (large) 1.5.dp else 1.dp).toPx()
        val on = (if (large) 6.dp else 4.dp).toPx()
        val gap = (if (large) 5.dp else 3.dp).toPx()
        val open = PathEffect.dashPathEffect(floatArrayOf(on, gap))
        onDrawBehind {
            val t = closed.value
            // The dash grows as its gap closes, so the pattern stays in place.
            val dash = if (t <= 0f) open else if (t >= 1f) null else PathEffect.dashPathEffect(floatArrayOf(on + gap * t, gap * (1f - t)))
            drawRoundRect(colors.tones(color).soft, cornerRadius = r)
            drawRoundRect(ink().copy(alpha = 0.85f), Offset(line / 2, line / 2), Size(size.width - line, size.height - line), r, Stroke(line, pathEffect = dash))
        }
    }
    if (large) {
        Row(
            place
                .fillMaxWidth()
                .pressScaleClip(source, RoundedCornerShape(corner))
                .tap(source = source, haptic = false, onClick = onCopy.withConfirm())
                .clearAndSetSemantics { contentDescription = spoken }
                .then(dashed)
                .heightIn(min = 76.dp)
                .padding(start = 18.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                if (label != null) AppText(label, ink, style = type.label)
                val style = type.ticketCode.capped(1.2f).code()
                // A long code gets smaller. Only a very long one ends in dots; the copy is always whole.
                HopText(remember(code) { AnnotatedString(code) }, copied, style = style, plays = copied, least = 0.3f)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                CopyDisc(copied, 44.dp, ink) { if (colors.isDark) colors.card else Color.White }
                AppText(stringResource(if (copied) R.string.common_copied else R.string.common_copy), { colors.tones(color).ink }, style = type.section, maxLines = 1)
            }
        }
    } else {
        // 48 dp for the finger, 22 to see, and the row stays as high as a line of text.
        Box(
            place
                .layout { measurable, constraints ->
                    val chip = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                    val more = (ChipRoom * 2).roundToPx()
                    // A little lower than the middle, so that it stays clear of the SIM and the time above it.
                    layout(chip.width, chip.height - more) { chip.place(0, 2.dp.roundToPx() - more / 2) }
                }
                .reach(Modifier.tap(source = source, haptic = false, ink = false, onClick = onCopy.withConfirm()))
                .clearAndSetSemantics { contentDescription = spoken; onClick { onCopy(); true } },
        ) {
            Row(
                Modifier
                    .pressScale(source, 0.96f)
                    .then(dashed)
                    .heightIn(min = 22.dp)
                    .padding(horizontal = 9.dp, vertical = 1.dp),
                Arrangement.spacedBy(6.dp),
                Alignment.CenterVertically,
            ) {
                AppText(code, ink, style = (if (small) type.label else type.rowCode).capped(1.5f).code(), maxLines = 1)
                SwapIcon(if (copied) LineIcons.Check else LineIcons.Copy, size = if (small) 14.dp else 16.dp, tint = ink)
            }
        }
    }
}

@Composable
private fun Modifier.pressScaleClip(source: MutableInteractionSource, shape: androidx.compose.ui.graphics.Shape) = pressScale(source, 0.96f).clip(shape)

/** What the stub on the right of a [DetailHeader] shows. */
data class HeaderStub(
    val top: String,
    val bottom: String,
    val icon: IconRef,
    val label: String,
    /** A stub that can be tapped has a small arrow for "choose another one". False when a tap does something else, such as Copy. */
    val arrow: Boolean = true,
    /** Makes the stub tappable, for example to change the category. */
    val onClick: (() -> Unit)? = null,
)

/**
 * The top of a detail screen: a tinted slip with a scalloped lower edge. [hero] is the amount, code or item, [tag] a
 * [Tag] under it, [name] who or what it was for. [struck] draws a line through the name, as for a paid bill.
 * A [hero] of one line is never cut: a number that does not fit beside the stub takes the whole width, with the stub under it.
 */
@Composable
fun DetailHeader(
    hero: String,
    name: String?,
    color: Color,
    stub: HeaderStub?,
    modifier: Modifier = Modifier,
    heroColor: Color = Color.Unspecified,
    smallHero: Boolean = false,
    struck: Boolean = false,
    tag: (@Composable () -> Unit)? = null,
) {
    val colors = AppTheme.colors
    val type = AppTheme.type
    val radius = AppTheme.shapes.cardRadius
    Layout(
        {
            AppText(
                hero, style = (if (smallHero) type.figure.copy(lineHeight = type.hero.lineHeight) else type.hero).capped(1.2f),
                color = if (heroColor == Color.Unspecified) colors.ink else heroColor, maxLines = if (smallHero) 3 else 1,
            )
            Column {
                if (tag != null) Box(Modifier.padding(top = 6.dp, bottom = 8.dp)) { tag() }
                Spacer(Modifier.weight(1f))
                if (name != null) StrikeText(name, struck, style = type.heroName.capped(1.4f), maxLines = 3)
            }
            if (stub != null) {
                Stub(stub, color)
                Spacer(Modifier.drawBehind { drawRect(color.copy(alpha = 0.34f)) })
            }
        },
        modifier
            .fillMaxWidth()
            .drawWithCache {
                val brush = Brush.verticalGradient(listOf(color.mixInto(colors.card, 0.09f), color.mixInto(colors.card, 0.19f)))
                val path = slipPath(size, radius.toPx(), 7.dp.toPx(), 16.dp.toPx())
                onDrawBehind { drawPath(path, brush) }
            }
            .padding(start = 18.dp, end = 14.dp, top = 12.dp, bottom = 16.dp),
        remember(smallHero) { HeaderPlaces(shrinks = !smallHero) },
    )
}

/** Hero, words, stub and the line before it. The stub stands beside the hero, or under it when the hero needs the width. */
private class HeaderPlaces(private val shrinks: Boolean) : MeasurePolicy {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val (hero, words) = measurables
        val stub = measurables.getOrNull(2)
        val wide = constraints.maxWidth
        val side = stub?.maxIntrinsicWidth(Constraints.Infinity) ?: 0
        val column = if (stub == null) wide else wide - side - 12.dp.roundToPx()
        val room = if (stub == null) wide else column - 10.dp.roundToPx()
        val needs = if (shrinks) hero.maxIntrinsicWidth(Constraints.Infinity) else 0
        val under = stub != null && needs > room
        val across = if (under) wide else room
        // Wider than the whole slip: smaller figures, down to half their size.
        val scale = if (needs > across) (across.toFloat() / needs).coerceAtLeast(0.5f) else 1f
        val top = hero.measure(Constraints(maxWidth = (across / scale).toInt()))
        val topHeight = (top.height * scale).roundToInt()
        val start = if (under) topHeight + 8.dp.roundToPx() else 0
        val above = if (under) 0 else topHeight
        val least = 120.dp.roundToPx()
        val height = maxOf(above + words.minIntrinsicHeight(room), stub?.minIntrinsicHeight(side) ?: 0, if (under) 0 else least)
        val below = words.measure(Constraints.fixed(room, height - above))
        val end = stub?.measure(Constraints.fixed(side, height))
        val line = measurables.getOrNull(3)?.measure(Constraints.fixed(1.dp.roundToPx(), height))
        return layout(wide, start + height) {
            val left = layoutDirection == LayoutDirection.Ltr
            top.placeWithLayer(if (left) 0 else wide - (top.width * scale).roundToInt(), 0) { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, 0f) }
            below.placeRelative(0, start + above)
            line?.placeRelative(column - line.width, start)
            end?.placeRelative(wide - side, start)
        }
    }
}

@Composable
private fun Stub(stub: HeaderStub, color: Color) {
    val colors = AppTheme.colors
    val ink = { colors.tones(color).ink }
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(16.dp)
    val change = stub.onClick
    val style = AppTheme.type.section.capped(1.3f)
    val density = rememberTextDensity()
    val word = rememberLongestWord(stub.label, style)
    // At 200% the word needs the arrow's place.
    val arrow = change != null && stub.arrow && density.fontScale < 1.9f
    val fit = remember(word, arrow) { stubFit(arrow, 11f / 12f, 11.dp / with(density) { style.fontSize.toDp() }) { with(density) { word(it).toDp() } } }
    Column(
        Modifier
            .width(fit.width)
            .fillMaxHeight()
            .heightIn(min = 120.dp)
            .then(if (change == null) Modifier else Modifier.pressScaleClip(source, shape).tap(source = source, onClick = change))
            .drawBehind {
                val line = 1.25.dp.toPx()
                val r = CornerRadius(16.dp.toPx())
                drawRoundRect(colors.card.copy(alpha = 0.62f), cornerRadius = r)
                drawRoundRect(color.copy(alpha = 0.42f), Offset(line / 2, line / 2), Size(size.width - line, size.height - line), r, Stroke(line))
            }
            .semantics(mergeDescendants = true) { },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val rule = Modifier.fillMaxWidth().drawBehind { drawRect(color.copy(alpha = 0.30f), Offset(0f, size.height - 1.25.dp.toPx()), Size(size.width, 1.25.dp.toPx())) }
        WholeWords(stub.top, style.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), ink, rule.padding(vertical = 5.dp, horizontal = 4.dp))
        WholeWords(stub.bottom, style.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), ink, rule.padding(vertical = 5.dp, horizontal = 4.dp))
        Column(Modifier.weight(1f).padding(horizontal = 4.dp, vertical = 4.dp), Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            AppIcon(stub.icon, ink, size = if (stub.icon is IconRef.Line) 28.dp else 38.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppText(stub.label, ink, Modifier.weight(1f, fill = false).atLeastWide { word(fit.scale) }, style.copy(fontSize = style.fontSize * fit.scale), 2, androidx.compose.ui.text.style.TextAlign.Center)
                if (fit.arrow) AppIcon(LineIcons.ChevronDown, ink, Modifier.padding(start = 2.dp), 13.dp)
            }
        }
    }
}

/** The width in px of the longest word at a share of the size of [style], with 1 px to spare. */
@Composable
private fun rememberLongestWord(label: String, style: TextStyle): (Float) -> Int {
    val density = rememberTextDensity()
    val measurer = rememberTextMeasurer(0)
    return remember(measurer, density, label, style) {
        val words = label.split(' ', '\n')
        val known = HashMap<Float, Int>();
        { scale -> known.getOrPut(scale) { words.maxOf { measurer.measure(it, style.copy(fontSize = style.fontSize * scale), softWrap = false, maxLines = 1, density = density).size.width } + 1 } }
    }
}

/** A text never gets less room than [width] px. If its place is narrower, it stands over both edges by the same part instead of breaking inside a word. */
private fun Modifier.atLeastWide(width: () -> Int) = layout { text, room ->
    val placed = text.measure(room.copy(minWidth = 0, maxWidth = maxOf(room.maxWidth, width())))
    val seen = room.constrainWidth(placed.width)
    layout(seen, placed.height) { placed.place((seen - placed.width) / 2, 0) }
}

internal class StubFit(val width: Dp, val scale: Float, val arrow: Boolean)

/**
 * Room for the longest [word] of a stub's name, so that it never breaks inside: first the letters get a little smaller
 * (to [small]), then the stub wider, then the arrow goes, and only then the letters go down to [least]. [word] is asked
 * for each size: letters stand on whole pixels, so a word at 92% of its size can be wider than 92% of its width.
 */
internal fun stubFit(arrow: Boolean, small: Float, least: Float, word: (Float) -> Dp): StubFit {
    fun room(width: Dp, arrow: Boolean) = width - 9.dp - if (arrow) 15.dp else 0.dp
    fun largest(from: Float, to: Float, room: Dp) = (0..8).map { from + (to - from) * it / 8 }.firstOrNull { word(it) <= room } ?: to
    val near = largest(1f, maxOf(small, least).coerceAtMost(1f), room(StubWidth, arrow))
    val width = StubWidth + (word(near) - room(StubWidth, arrow)).coerceAtLeast(0.dp)
    if (width <= StubWidest) return StubFit(width, near, arrow)
    return StubFit(StubWidest, largest(near, least.coerceAtMost(near), room(StubWidest, false)), false)
}

private val StubWidth = 92.dp
private val StubWidest = 124.dp

/** A slip of paper with round top corners and a scalloped lower edge. */
internal fun slipPath(size: Size, radius: Float, depth: Float, step: Float): Path = Path().apply {
    val base = size.height - depth
    val count = (size.width / step).toInt().coerceAtLeast(1)
    val w = size.width / count
    moveTo(0f, radius)
    quadraticTo(0f, 0f, radius, 0f)
    lineTo(size.width - radius, 0f)
    quadraticTo(size.width, 0f, size.width, radius)
    lineTo(size.width, base)
    for (i in count downTo 1) {
        val x = w * i
        cubicTo(x - w * 0.06f, base + depth * 1.3f, x - w * 0.94f, base + depth * 1.3f, x - w, base)
    }
    close()
}
