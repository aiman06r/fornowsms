package com.dhananjaytech.messages.testing

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.unit.toSize
import androidx.test.platform.app.InstrumentationRegistry

/**
 * Scrolls the page until this control can be seen. In place of `performScrollTo`, which can run without end for the last
 * button of a page: that one reacts a little below its drawing, so below the content that `performScrollTo` looks for.
 */
fun SemanticsNodeInteraction.intoView(): SemanticsNodeInteraction {
    fun step(before: Float, after: Float) = if (before < 0) before else if (after > 0) after else 0f
    repeat(4) {
        // Waits until the last step is drawn.
        val node = fetchSemanticsNode()
        val list = generateSequence(node.parent) { it.parent }.firstOrNull { SemanticsActions.ScrollBy in it.config } ?: return this
        val room = list.boundsInRoot
        val at = Rect(node.positionInRoot, node.size.toSize())
        val x = if (SemanticsProperties.HorizontalScrollAxisRange in list.config) step(at.left - room.left, at.right - room.right) else 0f
        val y = if (SemanticsProperties.VerticalScrollAxisRange in list.config) step(at.top - room.top, at.bottom - room.bottom) else 0f
        if (x == 0f && y == 0f) return this
        InstrumentationRegistry.getInstrumentation().runOnMainSync { list.config[SemanticsActions.ScrollBy].action?.invoke(x, y) }
    }
    return this
}
