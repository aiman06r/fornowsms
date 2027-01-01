package com.dhananjaytech.messages.design.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.icon.IconArt
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.Curves
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.readableOn
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * How far a parcel is: a line with a dot for each of [names], filled up to [current], and the [rider], such as the bag
 * of the shop, standing on it. The first value is simply there. When [current] grows the rider goes on to its new
 * place: Calm and Normal ride the line, Playful hops from step to step. At the last step the check is there at once and
 * the rider arrives on it and is gone.
 */
@Composable
fun StepLine(names: List<String>, current: Int, modifier: Modifier = Modifier, color: Color = OrdersColor.Steps, rider: IconRef? = null, showNames: Boolean = true) {
    if (names.isEmpty()) return
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val last = names.lastIndex
    val step = current.coerceIn(0, last)
    val place = remember { Animatable(step.toFloat()) }
    // The rider's size: it shrinks into the check of the last step.
    val here = remember { Animatable(if (step == last) 0f else 1f) }
    LaunchedEffect(step, motion.level) {
        val way = abs(step - place.value)
        if (step < last) here.snapTo(1f)
        if (way == 0f) return@LaunchedEffect
        if (step == last && motion.full) {
            launch {
                delay(motion.millis(120).toLong())
                here.animateTo(0f, motion.tween(80, easing = Curves.Beat))
            }
            place.animateTo(step.toFloat(), motion.tween(200, easing = Curves.House))
            return@LaunchedEffect
        }
        if (step == last) here.snapTo(0f)
        if (motion.playful) place.animateTo(step.toFloat(), motion.tween((420 * way).toInt().coerceAtLeast(200), easing = LinearEasing))
        else place.animateTo(step.toFloat(), motion.tween(320, easing = Curves.Fill))
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val check = remember { IconArt.of(LineIcons.Check) }
    val side = 30.dp
    val rides by remember { derivedStateOf { here.value > 0f } }
    Column(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = names[step] }) {
        Box(
            Modifier.fillMaxWidth().height(if (rider == null) 22.dp else 40.dp).drawBehind {
                val y = size.height - 11.dp.toPx()
                val slot = size.width / names.size
                fun x(at: Float) = (slot * (at + 0.5f)).let { if (rtl) size.width - it else it }
                val at = place.value
                val line = 4.dp.toPx()
                drawLine(colors.trackStrong, Offset(x(0f), y), Offset(x(last.toFloat()), y), line, StrokeCap.Round)
                if (at > 0f) drawLine(color, Offset(x(0f), y), Offset(x(at), y), line, StrokeCap.Round)
                for (i in 0..last) {
                    val reached = at >= i - 0.02f || i == step && i == last
                    // A dot swells as the rider passes it.
                    val near = if (motion.lively && place.isRunning) (1f - abs(at - i) * 2.4f).coerceIn(0f, 1f) else 0f
                    val end = i == last && reached
                    val r = (if (end) 9.dp else 5.dp).toPx() * (1f + 0.45f * near)
                    drawCircle(if (reached) color else colors.trackStrong, r, Offset(x(i.toFloat()), y))
                    if (end) check?.draw(this, readableOn(color), r * 1.4f, x(i.toFloat()) - r * 0.7f, y - r * 0.7f)
                }
            },
        ) {
            if (rider != null && rides) AppIcon(
                rider,
                Modifier.layout { measurable, constraints ->
                    val picture = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                    val slot = constraints.maxWidth / names.size.toFloat()
                    layout(constraints.maxWidth, picture.height) { picture.placeRelative((slot * (place.value + 0.5f) - picture.width / 2f).roundToInt(), 0) }
                }.graphicsLayer {
                    val at = place.value
                    val part = at - floor(at)
                    val hop = if (motion.playful) sin(part * PI).toFloat() else 0f
                    transformOrigin = TransformOrigin(0.5f, 1f)
                    scaleX = here.value
                    scaleY = here.value
                    translationY = -13.dp.toPx() * hop
                    rotationZ = if (motion.playful && part > 0f) 12f * sin(part * 2 * PI).toFloat() else 0f
                },
                side,
            )
        }
        if (showNames) {
            if (AppTheme.bigText) {
                AppText(names[step], Modifier.fillMaxWidth().padding(top = 4.dp), AppTheme.type.label, maxLines = 2, align = TextAlign.Center)
            } else {
                Row(Modifier.fillMaxWidth().padding(top = 3.dp), Arrangement.Start) {
                    names.forEachIndexed { i, name ->
                        val now = i == step
                        WholeWords(
                            name, AppTheme.type.let { if (now) it.section else it.meta }.copy(textAlign = TextAlign.Center),
                            { if (now) colors.ink else colors.inkSoft }, Modifier.weight(1f).padding(horizontal = 2.dp), maxLines = 2,
                        )
                    }
                }
            }
        }
    }
}
