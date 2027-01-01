package com.dhananjaytech.messages.design.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.dhananjaytech.messages.design.theme.AppColors
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.CardStyle
import com.dhananjaytech.messages.design.theme.RowStyle
import com.dhananjaytech.messages.design.theme.mixInto

/**
 * The page background with its soft glow. [top] and [bottom] give the glow another hue, for a category page or a
 * moving pager; they are read while drawing, so they may change on every frame.
 */
@Composable
fun Modifier.sky(top: (() -> Color)? = null, bottom: (() -> Color)? = top): Modifier {
    val colors = AppTheme.colors
    return drawBehind {
        drawRect(colors.background)
        if (colors.glowTop.alpha == 0f) return@drawBehind
        val dark = colors.isDark
        val first = top?.invoke()?.copy(alpha = colors.glowTop.alpha) ?: colors.glowTop
        val third = bottom?.invoke()?.copy(alpha = colors.glowBottom.alpha) ?: colors.glowBottom
        if (dark) {
            glow(first, 0.10f, -0.04f, 0.78f, 0.40f, 0.74f)
            glow(colors.glowSide, 1.04f, 0.24f, 0.50f, 0.28f, 0.70f)
        } else {
            glow(first, 0.10f, -0.02f, 0.72f, 0.36f, 0.72f)
            glow(colors.glowSide, 1.0f, 0.22f, 0.50f, 0.30f, 0.70f)
        }
        glow(third, 0.20f, 1.02f, 0.74f, 0.30f, 0.70f)
    }
}

/** An oval glow. Position and radii are shares of the page; [end] is where it has faded out. */
private fun DrawScope.glow(color: Color, x: Float, y: Float, rx: Float, ry: Float, end: Float) {
    if (color.alpha == 0f || size.minDimension <= 0f) return
    val radiusX = rx * size.width * end
    val radiusY = ry * size.height * end
    val squash = radiusY / radiusX
    val centre = Offset(x * size.width, y * size.height)
    withTransform({
        translate(centre.x, centre.y)
        scale(1f, squash, Offset.Zero)
    }) {
        drawCircle(
            Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), Offset.Zero, radiusX),
            radiusX, Offset.Zero,
        )
    }
}

/** A full page on the sky. */
@Composable
fun Page(modifier: Modifier = Modifier, glow: (() -> Color)? = null, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.fillMaxSize().sky(glow), content = content)
}

/** Paints a card in the user's card style: fill, hairline edge, a lit top rim in the dark and almost no shadow. */
@Composable
fun Modifier.cardSurface(shape: Shape = AppTheme.shapes.card, fill: Color = Color.Unspecified, edge: Color = Color.Unspecified): Modifier {
    val colors = AppTheme.colors
    val style = AppTheme.spec.cardStyle
    return drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val line = style.lineWidth.toPx()
        val inner = insetOutline(shape, line / 2)
        val drop = 1.dp.toPx()
        onDrawWithContent {
            drawCardUnder(outline, colors, style, fill, drop)
            drawContent()
            drawCardEdge(inner, colors, style, edge, line)
        }
    }
}

/** What lies under the content of a card: a shadow of [drop] px and the fill. */
internal fun DrawScope.drawCardUnder(outline: Outline, colors: AppColors, style: CardStyle, fill: Color, drop: Float) {
    if (!colors.isDark && style == CardStyle.Soft) {
        withTransform({ translate(0f, drop) }) { drawOutline(outline, colors.shadow.copy(alpha = 0.05f)) }
    }
    drawOutline(outline, if (fill == Color.Unspecified) colors.cardFillOf(style) else fill)
}

/** The edge of a card, [line] px wide. Above the rows, so a section band or a pressed row does not cover it. [inner] is the card's outline, smaller by one [line]. */
internal fun DrawScope.drawCardEdge(inner: Outline, colors: AppColors, style: CardStyle, edge: Color, line: Float) {
    if (style == CardStyle.Flat) return
    val rim = if (style == CardStyle.Glass) Color.White.copy(alpha = if (colors.isDark) 0.20f else 0.70f) else colors.cardRim
    withTransform({ translate(line / 2, line / 2) }) {
        drawOutline(inner, if (edge == Color.Unspecified) colors.cardEdgeOf(style) else edge, style = Stroke(line))
        if (rim.alpha > 0f) drawOutline(inner, Brush.verticalGradient(0f to rim, 1f to rim.copy(alpha = 0f), endY = 20.dp.toPx()), style = Stroke(line))
    }
}

internal val CardStyle.lineWidth: Dp get() = if (this == CardStyle.Outline) 1.5.dp else 1.dp

internal fun AppColors.cardFillOf(style: CardStyle): Color = when (style) {
    CardStyle.Tinted -> accent.mixInto(card, 0.09f)
    CardStyle.Glass -> card.copy(alpha = 0.52f)
    else -> cardFill
}

private fun AppColors.cardEdgeOf(style: CardStyle): Color = when (style) {
    CardStyle.Outline -> ink.copy(alpha = 0.34f)
    CardStyle.Tinted -> accent.copy(alpha = 0.22f)
    CardStyle.Glass -> card.copy(alpha = 0.80f)
    else -> cardEdge
}

private fun androidx.compose.ui.draw.CacheDrawScope.insetOutline(shape: Shape, inset: Float): Outline =
    shape.createOutline(Size((size.width - 2 * inset).coerceAtLeast(0f), (size.height - 2 * inset).coerceAtLeast(0f)), layoutDirection, this)

/** A card. Rows inside it are cut to its corners. */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    shape: Shape = AppTheme.shapes.card,
    fill: Color = Color.Unspecified,
    edge: Color = Color.Unspecified,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth().cardSurface(shape, fill, edge).clip(shape), content = content)
}

/** The hairline between two rows of a card. [start] lines it up with the text beside a tile. */
@Composable
fun RowDivider(modifier: Modifier = Modifier, start: Dp = 0.dp, end: Dp = 14.dp) {
    if (!AppTheme.spec.dividers) return
    val colors = AppTheme.colors
    Spacer(modifier.fillMaxWidth().height(1.dp).padding(start = start, end = end).drawBehind { drawRect(colors.lineSoft) })
}

/**
 * The grey band on top of a card of messages: Pinned, Today, Yesterday. [end] is for controls of your own, such as the
 * circle that picks a whole day. The band is 44 dp high with something to tap in it, else 30.
 */
@Composable
fun SectionBand(title: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}, end: (@Composable RowScope.() -> Unit)? = null) {
    val colors = AppTheme.colors
    val clear = AppTheme.spec.let { it.cardStyle == CardStyle.Tinted || it.cardStyle == CardStyle.Glass || it.rowStyle != RowStyle.OneCard }
    val height = if (end == null && action == null) 30.dp.withText() else 44.dp.withText(1.6f)
    Row(
        // Above the first row, because the action's touch area reaches a little into it.
        modifier.zIndex(1f).fillMaxWidth().drawBehind { if (!clear) drawRect(colors.track) }.height(height).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppText(title, Modifier.weight(1f).semantics { heading() }, AppTheme.type.section, maxLines = 1)
        end?.invoke(this)
        if (action != null) {
            Box(
                Modifier.wrapContentHeight(Alignment.Top, unbounded = true).height(maxOf(height, Finger)).tap(ink = false, onClick = onAction)
                    .padding(start = 14.dp, end = 14.dp, bottom = maxOf(height, Finger) - height),
                Alignment.Center,
            ) { AppText(action, { colors.onAccentSoft }, style = AppTheme.type.section, maxLines = 1) }
        }
    }
}

/** A plain heading above a card or a group of settings. */
@Composable
fun GroupTitle(title: String, modifier: Modifier = Modifier) {
    AppText(title, modifier.padding(start = 6.dp, end = 6.dp, top = 16.dp, bottom = 8.dp).semantics { heading() }, AppTheme.type.label)
}

/** Fades the list into the page behind the bottom bar. Put it under the bar, over the list. */
@Composable
fun BottomFade(modifier: Modifier = Modifier, height: Dp = 108.dp) {
    val colors = AppTheme.colors
    Spacer(
        modifier.fillMaxWidth().height(height).drawBehind {
            drawRect(Brush.verticalGradient(0f to colors.background.copy(alpha = 0f), 0.54f to colors.background))
        },
    )
}
