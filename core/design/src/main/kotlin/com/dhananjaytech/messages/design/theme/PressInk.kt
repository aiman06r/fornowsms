package com.dhananjaytech.messages.design.theme

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Press feedback for everything that can be tapped: a light wash of ink under the finger, and a ring for keyboard focus. */
internal data class PressInk(private val colors: AppColors) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = Node(interactionSource, colors)

    private class Node(private val source: InteractionSource, private val colors: AppColors) : Modifier.Node(), DrawModifierNode {
        private var presses = 0
        private var focuses = 0

        override fun onAttach() {
            coroutineScope.launch {
                source.interactions.collect { interaction ->
                    when (interaction) {
                        is PressInteraction.Press -> presses++
                        is PressInteraction.Release, is PressInteraction.Cancel -> presses = (presses - 1).coerceAtLeast(0)
                        is FocusInteraction.Focus -> focuses++
                        is FocusInteraction.Unfocus -> focuses = (focuses - 1).coerceAtLeast(0)
                    }
                    invalidateDraw()
                }
            }
        }

        override fun ContentDrawScope.draw() {
            drawContent()
            if (presses > 0) drawRect(colors.ink.copy(alpha = 0.07f))
            if (focuses > 0) {
                val line = 2.dp.toPx()
                drawRoundRect(
                    colors.accent, Offset(line, line), Size(size.width - 2 * line, size.height - 2 * line),
                    CornerRadius(12.dp.toPx()), style = Stroke(line),
                )
            }
        }
    }
}
