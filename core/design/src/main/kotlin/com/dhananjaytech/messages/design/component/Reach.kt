package com.dhananjaytech.messages.design.component

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/** The smallest place that a finger hits well. Android asks for it. */
internal val Finger = 48.dp

/**
 * Lets a small control react on [width] by [height] while it takes only the room that is drawn. [touch] is what reacts,
 * such as `Modifier.tap { }` or a drag handle; everything after it in the chain is the drawing. Where two such places
 * meet, the later one wins. A card that clips cuts the place at its edge.
 */
@Composable
fun Modifier.reach(touch: Modifier, width: Dp = Finger, height: Dp = Finger): Modifier {
    val drawn = remember { DrawnSize() }
    return then(ReachOuter(drawn)).then(touch).then(ReachInner(drawn, width, height))
}

/** A small tappable control: it is drawn as large as you like and reacts on 48 dp. The press shows in [shape]. */
@Composable
fun Modifier.smallTap(
    label: String? = null,
    role: Role? = Role.Button,
    enabled: Boolean = true,
    press: Float = 0.97f,
    haptic: Boolean = true,
    ink: Boolean = true,
    shape: Shape = CircleShape,
    width: Dp = Finger,
    height: Dp = Finger,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    return reach(Modifier.tap(label, role, enabled, haptic = haptic, ink = false, source = source, onClick = onClick), width, height)
        .pressScale(source, press).clip(shape)
        .then(if (ink) Modifier.indication(source, LocalIndication.current) else Modifier)
}

/** What the inner part has measured, for the outer part. The pass that looks ahead of an animation has its own place. */
private class DrawnSize {
    private val sizes = arrayOf(IntSize.Zero, IntSize.Zero)
    fun put(ahead: Boolean, size: IntSize) { sizes[if (ahead) 1 else 0] = size }
    fun get(ahead: Boolean) = sizes[if (ahead) 1 else 0]
}

/** Both parts leave the smallest and largest size of the drawing as they are; only the real pass may write [DrawnSize]. */
private interface PlainIntrinsics : LayoutModifierNode {
    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int) = measurable.minIntrinsicWidth(height)
    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int) = measurable.minIntrinsicHeight(width)
    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int) = measurable.maxIntrinsicWidth(height)
    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int) = measurable.maxIntrinsicHeight(width)
}

private data class ReachOuter(val drawn: DrawnSize) : ModifierNodeElement<ReachOuterNode>() {
    override fun create() = ReachOuterNode(drawn)
    override fun update(node: ReachOuterNode) { node.drawn = drawn }
}

private class ReachOuterNode(var drawn: DrawnSize) : Modifier.Node(), PlainIntrinsics {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val place = measurable.measure(constraints)
        val size = drawn.get(isLookingAhead)
        return layout(size.width, size.height) { place.place((size.width - place.width) / 2, (size.height - place.height) / 2) }
    }
}

private data class ReachInner(val drawn: DrawnSize, val width: Dp, val height: Dp) : ModifierNodeElement<ReachInnerNode>() {
    override fun create() = ReachInnerNode(drawn, width, height)
    override fun update(node: ReachInnerNode) {
        node.drawn = drawn
        node.width = width
        node.height = height
        node.invalidateMeasurement()
    }
}

private class ReachInnerNode(var drawn: DrawnSize, var width: Dp, var height: Dp) : Modifier.Node(), PlainIntrinsics {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val art = measurable.measure(constraints)
        drawn.put(isLookingAhead, IntSize(art.width, art.height))
        val w = maxOf(art.width, width.roundToPx())
        val h = maxOf(art.height, height.roundToPx())
        return layout(w, h) { art.place((w - art.width) / 2, (h - art.height) / 2) }
    }
}
