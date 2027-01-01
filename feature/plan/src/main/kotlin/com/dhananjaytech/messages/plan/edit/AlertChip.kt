package com.dhananjaytech.messages.plan.edit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.ChoiceChip
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.plan.R

/** More dots than this say nothing at a glance. */
private const val MOST = 7

/**
 * "3 days before". When it is chosen, one dot for each day counts back from the due day, along the foot of the chip.
 * Calm fades them in together; Reduced, Off and "no highlights" have no dots.
 */
@Composable
internal fun AlertChip(days: Int, on: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val motion = AppTheme.motion
    val colors = AppTheme.colors
    val shown = remember { Animatable(if (on) 1f else 0f) }
    LaunchedEffect(on) {
        when {
            !on -> shown.animateTo(0f, motion.fade(90))
            motion.lively -> shown.animateTo(1f, motion.tween(200, easing = LinearEasing))
            else -> shown.animateTo(1f, motion.fade(100))
        }
    }
    val dots = if (motion.marks(editing = true) && days in 1..MOST) Modifier.drawWithContent {
        drawContent()
        val part = shown.value
        if (part == 0f) return@drawWithContent
        val pitch = 5.dp.toPx()
        val back = if (layoutDirection == LayoutDirection.Rtl) pitch else -pitch
        val due = center.x - back * (days - 1) / 2
        for (i in 0 until days) {
            val alpha = if (motion.lively && on) (part * days - i).coerceIn(0f, 1f) else part
            if (alpha > 0f) drawCircle(colors.accent, 1.5.dp.toPx(), Offset(due + back * i, size.height - 5.5.dp.toPx()), alpha)
        }
    } else Modifier
    val text = if (days == 0) stringResource(DesignR.string.common_on_the_day) else pluralStringResource(R.plurals.plan_days_before, days, days)
    ChoiceChip(text, on, onToggle, modifier.then(dots), many = true)
}
