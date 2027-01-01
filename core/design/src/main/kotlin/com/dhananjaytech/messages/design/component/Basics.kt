package com.dhananjaytech.messages.design.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.IconArt
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.design.icon.picture
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme

/** Text in the app's ink. Its colour is read while drawing, so a theme change does not recompose it. */
@Composable
fun AppText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = AppTheme.type.body,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    align: TextAlign = TextAlign.Unspecified,
) {
    val colors = AppTheme.colors
    BasicText(
        text = text,
        modifier = modifier,
        style = if (align == TextAlign.Unspecified) style else style.copy(textAlign = align),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        color = ColorProducer { if (color == Color.Unspecified) colors.ink else color },
    )
}

/** Text whose [color] is asked for on each drawing, for shades that are made from the theme, such as a [Tones][com.dhananjaytech.messages.design.theme.Tones]. */
@Composable
fun AppText(
    text: String,
    color: () -> Color,
    modifier: Modifier = Modifier,
    style: TextStyle = AppTheme.type.body,
    maxLines: Int = Int.MAX_VALUE,
    align: TextAlign = TextAlign.Unspecified,
) = BasicText(
    text = text,
    modifier = modifier,
    style = if (align == TextAlign.Unspecified) style else style.copy(textAlign = align),
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
    color = ColorProducer(color),
)

@Composable
fun AppText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    style: TextStyle = AppTheme.type.body,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    align: TextAlign = TextAlign.Unspecified,
) {
    val colors = AppTheme.colors
    BasicText(
        text = text,
        modifier = modifier,
        style = if (align == TextAlign.Unspecified) style else style.copy(textAlign = align),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        color = ColorProducer { if (color == Color.Unspecified) colors.ink else color },
    )
}

/** Text with styles in it whose [color] is asked for on each drawing. */
@Composable
fun AppText(
    text: AnnotatedString,
    color: () -> Color,
    modifier: Modifier = Modifier,
    style: TextStyle = AppTheme.type.body,
    maxLines: Int = Int.MAX_VALUE,
    align: TextAlign = TextAlign.Unspecified,
) = BasicText(
    text = text,
    modifier = modifier,
    style = if (align == TextAlign.Unspecified) style else style.copy(textAlign = align),
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
    color = ColorProducer(color),
)

/** This style, but never more than [max] times its normal size. For big titles and figures at 200% text. */
@Composable
@ReadOnlyComposable
fun TextStyle.capped(max: Float = 1.2f): TextStyle {
    val scale = LocalDensity.current.fontScale
    return if (scale <= max) this else copy(fontSize = fontSize * (max / scale))
}

/** A size in dp that grows with the text, up to [max] times. */
@Composable
@ReadOnlyComposable
fun Dp.withText(max: Float = 2f): Dp = this * LocalDensity.current.fontScale.coerceIn(1f, max)

/** One of the three kinds of icon in the app. */
@Immutable
sealed interface IconRef {
    data class Line(val image: ImageVector) : IconRef
    data class Category(val category: CategoryIcon) : IconRef
    data class Tile(val tile: TileIcon) : IconRef

    companion object {
        /** `k:food` is a category, `s:theme` a settings tile, anything else a line icon such as `train`. */
        fun of(key: String): IconRef = when {
            key.startsWith("k:") -> Category(CategoryIcon.of(key.drop(2)))
            key.startsWith("s:") -> TileIcon.of(key.drop(2))?.let { Tile(it) } ?: Line(LineIcons.Tag)
            else -> Line(LineIcons.byKey[key]?.invoke() ?: LineIcons.Tag)
        }
    }
}

val ImageVector.ref: IconRef get() = IconRef.Line(this)
val CategoryIcon.ref: IconRef get() = IconRef.Category(this)
val TileIcon.ref: IconRef get() = IconRef.Tile(this)

/** A line icon in the app's ink. Give [label] only when no text beside it says the same. */
@Composable
fun AppIcon(icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 22.dp, tint: Color = Color.Unspecified, label: String? = null) {
    val colors = AppTheme.colors
    AppIcon(icon, { if (tint == Color.Unspecified) colors.ink else tint }, modifier, size, label)
}

/** A line icon whose [tint] is asked for on each drawing, so a colour fade does not recompose it. */
@Composable
fun AppIcon(icon: ImageVector, tint: () -> Color, modifier: Modifier = Modifier, size: Dp = 22.dp, label: String? = null) {
    val sized = modifier.size(size).then(if (label == null) Modifier else Modifier.semantics { contentDescription = label })
    val art = remember(icon) { IconArt.of(icon) }
    if (art != null) {
        Spacer(sized.drawBehind { art.draw(this, tint(), this.size.minDimension) })
    } else {
        val painter = rememberVectorPainter(icon)
        Spacer(sized.drawBehind { with(painter) { draw(this@drawBehind.size, colorFilter = ColorFilter.tint(tint())) } })
    }
}

/** Any icon. [tint] colours a line icon only. */
@Composable
fun AppIcon(icon: IconRef, modifier: Modifier = Modifier, size: Dp = 22.dp, tint: Color = Color.Unspecified, label: String? = null) {
    when (icon) {
        is IconRef.Line -> AppIcon(icon.image, modifier, size, tint, label)
        is IconRef.Category -> Image(picture(icon.category), label, modifier.size(size), contentScale = ContentScale.Fit)
        is IconRef.Tile -> Image(painterResource(icon.tile.image), label, modifier.size(size), contentScale = ContentScale.Fit)
    }
}

/** Any icon, with a [tint] that is asked for on each drawing. */
@Composable
fun AppIcon(icon: IconRef, tint: () -> Color, modifier: Modifier = Modifier, size: Dp = 22.dp, label: String? = null) {
    if (icon is IconRef.Line) AppIcon(icon.image, tint, modifier, size, label) else AppIcon(icon, modifier, size, Color.Unspecified, label)
}

/**
 * The one way to make something tappable: press feedback, a small squash, a light haptic and a role for TalkBack.
 * Put it before `clip` when the squash should move the whole shape.
 */
@Composable
fun Modifier.tap(
    label: String? = null,
    role: Role? = Role.Button,
    enabled: Boolean = true,
    /** How far it shrinks under the finger. 1 for rows inside a card. */
    press: Float = 1f,
    haptic: Boolean = true,
    ink: Boolean = true,
    source: MutableInteractionSource? = null,
    onLongClick: (() -> Unit)? = null,
    longLabel: String? = null,
    onClick: () -> Unit,
): Modifier {
    val interactions = source ?: remember { MutableInteractionSource() }
    val haptics = AppTheme.haptics
    return this
        .then(if (press == 1f) Modifier else Modifier.pressScale(interactions, press))
        .combinedClickable(
            interactionSource = interactions,
            indication = if (ink) LocalIndication.current else null,
            enabled = enabled,
            onClickLabel = label,
            role = role,
            onLongClickLabel = longLabel,
            onLongClick = onLongClick?.let { { haptics.hold(); it() } },
            hapticFeedbackEnabled = false,
            onClick = {
                if (haptic) haptics.tap()
                onClick()
            },
        )
}

/** Shrinks to [down] while pressed and springs back. Only the layer changes. */
@Composable
fun Modifier.pressScale(source: InteractionSource, down: Float = 0.97f): Modifier {
    val motion = AppTheme.motion
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed && motion.full) down else 1f, motion.spring(Springs.Press), label = "press")
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}
