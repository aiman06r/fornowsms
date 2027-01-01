package com.dhananjaytech.messages.plan.common

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.motion.RollingText
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.plan.text.HIDDEN_AMOUNT
import com.dhananjaytech.messages.plan.text.text

/**
 * An amount that can be hidden. While [hidden] the figure is not composed at all, so neither the screen nor TalkBack
 * can give it away. Hiding is instant; showing fades in. With [rolls] changed digits roll.
 */
@Composable
internal fun AmountText(
    money: Money,
    hidden: Boolean,
    modifier: Modifier = Modifier,
    style: TextStyle = AppTheme.type.amount,
    color: (() -> Color)? = null,
    rolls: Boolean = false,
    text: String = money.text(),
) {
    val colors = AppTheme.colors
    val ink = color ?: { colors.ink }
    var wasHidden by remember { mutableStateOf(hidden) }
    if (hidden) {
        wasHidden = true
        val spoken = stringResource(DesignR.string.common_amount_hidden)
        // The dots of the title font are square, those of the text font are round.
        AppText(HIDDEN_AMOUNT, ink, modifier.clearAndSetSemantics { contentDescription = spoken }, style.copy(fontFamily = AppTheme.type.amount.fontFamily), maxLines = 1)
        return
    }
    val motion = AppTheme.motion
    val shown = remember { Animatable(if (wasHidden) 0f else 1f) }
    LaunchedEffect(Unit) {
        wasHidden = false
        shown.animateTo(1f, motion.fade(120))
    }
    Box(modifier.graphicsLayer { alpha = shown.value }) {
        if (rolls) RollingText(text, money.minor.toDouble(), style = style, color = color?.invoke() ?: Color.Unspecified)
        else AppText(text, ink, style = style, maxLines = 1)
    }
}
