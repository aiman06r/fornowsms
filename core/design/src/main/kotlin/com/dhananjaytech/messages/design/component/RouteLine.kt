package com.dhananjaytech.messages.design.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.icon.IconArt
import com.dhananjaytech.messages.design.motion.Curves
import com.dhananjaytech.messages.design.theme.AppTheme
import kotlin.math.PI
import kotlin.math.sin

/**
 * A trip from one time to another: a dotted line with the train, bus or plane on it. The first time a [trip] is seen
 * the vehicle leaves its station and stops at [at], 0 to 1; after that it stands there. It never claims live tracking,
 * so [at] is a fixed place: the middle, or 0 before the day. Calm fades it in, Playful drives longer and rocks.
 *
 * Put the two times in a row above it. It has no words of its own and says nothing to TalkBack.
 */
@Composable
fun RouteLine(icon: ImageVector, color: Color, modifier: Modifier = Modifier, at: Float = 0.5f, trip: String? = null, size: Dp = 30.dp) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    var seen by rememberSaveable(trip) { mutableStateOf(trip == null) }
    val plays = remember(trip) { !seen && motion.full }
    // 0 to 1 is the way to [at].
    val drive = remember(trip) { Animatable(if (plays) 0f else 1f) }
    LaunchedEffect(trip) {
        seen = true
        when {
            motion.playful -> drive.animateTo(1f, motion.tween(560, easing = LinearEasing))
            motion.lively -> drive.animateTo(1f, motion.tween(420, easing = Curves.Morph))
            else -> drive.animateTo(1f, motion.fade())
        }
    }
    val art = remember(icon) { IconArt.of(icon) }
    val tile = size
    Box(
        modifier.fillMaxWidth().height(size + 4.dp).clearAndSetSemantics { }.drawWithCache {
            val side = tile.toPx()
            val dash = Stroke(2.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 6.dp.toPx())))
            val ring = 5.dp.toPx()
            val y = this.size.height / 2
            val from = side / 2
            val to = this.size.width - ring * 1.6f
            val rtl = layoutDirection == LayoutDirection.Rtl
            // The same ground as a settings tile, in the dark too, so its icon is white like all others.
            val ground = tileGround(color)
            onDrawBehind {
                val t = drive.value
                val calm = !motion.lively
                val go = if (calm) 1f else if (motion.playful) Curves.Morph.transform(t) else t
                val x = from + (to - ring * 2 - from) * at * go
                val shade = colors.tones(color)
                val main = if (colors.isDark) shade.ink else color
                withTransform({ if (rtl) scale(-1f, 1f, center) }) {
                    drawLine(main.copy(alpha = 0.34f), Offset(from, y), Offset(to - ring, y), dash.width, dash.cap, dash.pathEffect)
                    if (x > from + 1f) drawLine(main, Offset(from, y), Offset(x, y), dash.width, dash.cap, dash.pathEffect)
                    if (at > 0f) drawCircle(main, 4.dp.toPx(), Offset(from - side / 2 + 4.dp.toPx(), y))
                    drawCircle(main, ring, Offset(to, y), style = Stroke(2.dp.toPx()))
                }
                val place = Offset((if (rtl) this.size.width - x else x) - side / 2, y - side / 2)
                val rock = if (motion.playful && t < 1f) sin(t * 9 * PI).toFloat() * (1f - t) else 0f
                val show = if (calm) t else 1f
                val bob = -1.5.dp.toPx() * kotlin.math.abs(rock)
                withTransform({
                    translate(0f, bob)
                    rotate(3f * rock, place + Offset(side / 2, side))
                }) {
                    drawRoundRect(ground.copy(alpha = show), place, Size(side, side), CornerRadius(side * 0.32f))
                    val mark = side * 0.58f
                    art?.draw(this, Color.White.copy(alpha = show), mark, place.x + (side - mark) / 2, place.y + (side - mark) / 2)
                }
            }
        },
    )
}
