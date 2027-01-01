package com.dhananjaytech.messages.start

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.Curves
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.mixInto
import com.dhananjaytech.messages.design.theme.readableOn
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** How far a fact slip hides below its place, in pocket units. */
internal const val HiddenDrop = 46f

/** Where a fact starts its last rise, in pocket units below its place. */
internal const val RiseFrom = 12f

/** The dot that says where a fact came from: its size, and how far it stands before the fact. */
internal val MarkSize = 4.dp
internal val MarkGap = 6.dp

/** A fact with a dot before it. [text] is the size of the fact's text in pixels, known after the first layout. */
@Stable
internal class FactMark(val pocket: Int, val color: Color, val alpha: () -> Float) {
    var text by mutableStateOf(Size.Zero)
}

/** Where six pockets stand on a stage of [width] x [height] pixels. Everything scales with the pocket height. */
@Stable
internal class PocketGeometry(val width: Float, val height: Float, val density: Density, private val columns: Int = 3, rows: Int = 2) {
    private fun px(dp: Float) = dp * density.density

    private val gapX = px(11f)
    private val gapY = px(16f)
    private val boardHeight = min(height - px(14f), px(470f)).coerceAtLeast(px(120f))
    val cellWidth = min((width - gapX * (columns - 1)) / columns, px(150f))
    val cellHeight = (boardHeight - gapY * (rows - 1)) / rows
    private val left0 = (width - cellWidth * columns - gapX * (columns - 1)) / 2f
    private val top0 = (height - boardHeight) / 2f

    /** 1 on a tall phone, smaller when the pockets must be short. */
    val scale = (cellHeight / px(190f)).coerceIn(0.5f, 1f)

    /** Pixels of one pocket unit: a dp, scaled with the pocket. */
    val unit = density.density * scale
    val lip = 44f * unit

    fun left(index: Int) = left0 + (index % columns) * (cellWidth + gapX)
    fun top(index: Int) = top0 + (index / columns) * (cellHeight + gapY)

    /** The middle of the dot before the fact of pocket [index], when the fact's text has the size [text]. */
    fun markAt(index: Int, text: Size) = Offset(
        left(index) + (cellWidth - text.width) / 2f - px(MarkGap.value),
        top(index) + px(2f) + 11f * unit + text.height / 2f,
    )
}

/**
 * What moves in a row of pockets. Values are in pocket units, so the same numbers work at every size.
 * [drop]: how far each fact slip sits below its place (negative while a finger pulls it out).
 * [lip]: how far each pocket front is pressed down. [fall]: a blank slip on its way in, 0 to 1.
 */
@Stable
internal class PocketPhysics(count: Int, settled: Boolean) {
    val drop = List(count) { Animatable(if (settled) 0f else HiddenDrop) }
    val lip = List(count) { Animatable(0f) }
    val fall = List(count) { Animatable(1f) }
    private val pulled = FloatArray(count)

    suspend fun settle() {
        drop.forEach { it.snapTo(0f) }
        lip.forEach { it.snapTo(0f) }
        fall.forEach { it.snapTo(1f) }
    }

    /** Something landed at [speed] units a second: the front dips and swings back. */
    suspend fun land(index: Int, speed: Float, motion: AppMotion) {
        if (!motion.full) return
        lip[index].animateTo(0f, motion.spring(Springs.Flick), initialVelocity = speed.coerceIn(60f, 420f))
    }

    /**
     * The message that a fact is read from has landed. The message still covers the pocket's mouth, so the fact
     * starts close below its place and is up before the message has sunk.
     */
    suspend fun raise(index: Int, motion: AppMotion) {
        if (drop[index].value > RiseFrom) drop[index].snapTo(RiseFrom)
        drop[index].animateTo(0f, motion.tween(130, easing = Curves.House))
    }

    /** The finger moved by [delta] units. The slip follows, harder the further it is out. */
    suspend fun pull(index: Int, delta: Float) {
        pulled[index] = (pulled[index] + delta).coerceIn(-160f, 40f)
        val raw = pulled[index]
        drop[index].snapTo(if (raw < 0f) -MaxPull * (1f - exp(raw / MaxPull)) else raw * 0.15f)
    }

    /** Let go, or flicked, at [velocity] units a second: the slip falls home and the pocket catches it. */
    suspend fun release(index: Int, velocity: Float, motion: AppMotion, onLand: () -> Unit) = coroutineScope {
        pulled[index] = 0f
        val slip = drop[index]
        var lifted = slip.value < 0f
        var landed = false
        slip.animateTo(0f, motion.spring(Springs.Flick), initialVelocity = velocity.coerceIn(-900f, 1400f)) {
            if (value < 0f) lifted = true
            if (lifted && !landed && value >= 0f) {
                landed = true
                onLand()
                val speed = this.velocity
                launch { land(index, speed * 0.5f, motion) }
            }
        }
    }

    /** A new message arrives from above and the pocket catches it. For the real import. */
    suspend fun catch(index: Int, motion: AppMotion) = coroutineScope {
        if (!motion.full) return@coroutineScope
        fall[index].snapTo(0f)
        fall[index].animateTo(1f, motion.tween(340, easing = Curves.Pocket))
        launch { land(index, 150f, motion) }
        release(index, -150f, motion) { }
    }

    private companion object {
        const val MaxPull = 44f
    }
}

/**
 * Six pockets. Drawn in three layers so that [between] (the flying slips) passes behind the fronts:
 * backs with their fact slips, then [between], then the fronts, which are the buttons.
 *
 * [onPeek] null = the pockets are a picture only. [mark] puts a small dot before one fact.
 */
@Composable
internal fun PocketBoard(
    pockets: List<Pocket>,
    facts: List<String>,
    physics: PocketPhysics,
    modifier: Modifier = Modifier,
    onPeek: ((Int) -> Unit)? = null,
    pull: Boolean = false,
    factAlpha: () -> Float = { 1f },
    mark: FactMark? = null,
    between: @Composable (PocketGeometry) -> Unit = {},
) {
    val density = LocalDensity.current
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val haptics = AppTheme.haptics
    val scope = rememberCoroutineScope()
    val textDirection = LocalLayoutDirection.current
    // The stage has its own geometry: it is a picture, so it does not mirror.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier) {
            val g = remember(constraints.maxWidth, constraints.maxHeight, density) {
                PocketGeometry(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(), density)
            }
            val cell = with(density) { Modifier.size(g.cellWidth.toDp(), g.cellHeight.toDp()) }
            val paper = if (colors.isDark) readableOn(colors.background) else colors.card
            val paperInk = readableOn(paper)

            pockets.forEachIndexed { index, pocket ->
                Box(
                    Modifier.offset { IntOffset(g.left(index).roundToInt(), g.top(index).roundToInt()) }.then(cell)
                        .drawBehind {
                            val inset = 26f * g.unit
                            val back = pocket.color.mixInto(Color.Black, 0.72f)
                            drawRoundRect(back, Offset(0f, inset), Size(size.width, size.height - inset), CornerRadius(24f * g.unit))
                            // A blank slip on its way in.
                            val fall = physics.fall[index].value
                            if (fall < 1f) {
                                val w = size.width * 0.5f
                                val h = 26f * g.unit
                                val y = -h + (g.lip + h * 0.4f) * fall
                                drawRoundRect(paper, Offset((size.width - w) / 2f, y), Size(w, h), CornerRadius(5f * g.unit))
                            }
                        },
                ) {
                    Box(
                        Modifier.padding(horizontal = 9.dp * g.scale).padding(top = 2.dp).fillMaxWidth().height(90.dp * g.scale)
                            .graphicsLayer {
                                translationY = physics.drop[index].value * g.unit
                                alpha = factAlpha()
                            }
                            .drawBehind {
                                val r = 12f * g.unit
                                val path = Path().apply {
                                    moveTo(0f, size.height); lineTo(0f, r); quadraticTo(0f, 0f, r, 0f)
                                    lineTo(size.width - r, 0f); quadraticTo(size.width, 0f, size.width, r); lineTo(size.width, size.height); close()
                                }
                                drawPath(path, paper)
                                drawPath(path, paperInk.copy(alpha = 0.10f), style = Stroke(1.dp.toPx()))
                            },
                        Alignment.TopCenter,
                    ) {
                        var fact = Modifier.padding(top = 11.dp * g.scale, start = 2.dp, end = 2.dp)
                        if (mark?.pocket == index) {
                            fact = fact.onSizeChanged { mark.text = Size(it.width.toFloat(), it.height.toFloat()) }.drawBehind {
                                val shown = mark.alpha()
                                if (shown > 0f) drawCircle(mark.color, MarkSize.toPx() / 2f, Offset(-MarkGap.toPx(), size.height / 2f), shown)
                            }
                        }
                        AppText(facts[index], fact, style = AppTheme.type.amount.capped(1.1f), color = paperInk, maxLines = 1)
                    }
                }
            }

            between(g)

            pockets.forEachIndexed { index, pocket ->
                val label = stringResource(pocket.label)
                val spoken = stringResource(DesignR.string.common_pair, label, facts[index])
                val ink = if (colors.isDark) colors.ink else colors.tones(pocket.color).ink
                val shape = remember(g.scale) { RoundedCornerShape(18.dp * g.scale, 18.dp * g.scale, 24.dp * g.scale, 24.dp * g.scale) }
                val peekLabel = stringResource(DesignR.string.common_show)
                var front = Modifier
                    .offset { IntOffset(g.left(index).roundToInt(), (g.top(index) + g.lip).roundToInt()) }
                    .size(with(density) { g.cellWidth.toDp() }, with(density) { (g.cellHeight - g.lip).toDp() })
                    .graphicsLayer {
                        val dip = physics.lip[index].value
                        translationY = dip * g.unit
                        scaleY = 1f - 0.01f * dip
                        scaleX = 1f + 0.004f * dip
                        transformOrigin = TransformOrigin(0.5f, 1f)
                    }
                    .drawWithCache {
                        val outline = shape.createOutline(size, layoutDirection, this)
                        onDrawBehind {
                            val dark = colors.isDark
                            val top = pocket.color.mixInto(colors.card, if (dark) 0.40f else 0.20f)
                            val bottom = pocket.color.mixInto(colors.card, if (dark) 0.26f else 0.34f)
                            drawOutline(outline, Brush.verticalGradient(listOf(top, bottom)))
                            drawOutline(
                                outline,
                                Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) 0.16f else 0.85f), Color.Transparent), endY = 14.dp.toPx()),
                                style = Stroke(1.dp.toPx()),
                            )
                        }
                    }
                if (onPeek != null) {
                    front = front.semantics { contentDescription = spoken }.tap(label = peekLabel) {
                        onPeek(index)
                        scope.launch { physics.release(index, -PeekSpeed, motion) { } }
                    }
                    if (pull) {
                        front = front.draggable(
                            rememberDraggableState { delta -> scope.launch { physics.pull(index, delta / g.unit) } },
                            Orientation.Vertical,
                            onDragStopped = { velocity -> scope.launch { physics.release(index, velocity / g.unit, motion) { haptics.tick() } } },
                        )
                    }
                } else {
                    front = front.clearAndSetSemantics { }
                }
                Column(front, Arrangement.spacedBy(6.dp * g.scale, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                    AppIcon(pocket.icon, size = 54.dp * g.scale, tint = if (pocket.icon is IconRef.Line) ink else Color.Unspecified)
                    CompositionLocalProvider(LocalLayoutDirection provides textDirection) {
                        // One line that gets smaller until the word fits: a long name is never cut or broken.
                        val style = AppTheme.type.label.capped(1.15f)
                        BasicText(
                            label, Modifier.padding(horizontal = 4.dp), style.copy(color = ink, textAlign = TextAlign.Center),
                            maxLines = 1, // Never under 11 sp, the smallest text of the app.
                            autoSize = TextAutoSize.StepBased(minOf(style.fontSize.value, 11f).sp, style.fontSize, 0.5.sp),
                        )
                    }
                }
            }
        }
    }
}

private const val PeekSpeed = 280f
