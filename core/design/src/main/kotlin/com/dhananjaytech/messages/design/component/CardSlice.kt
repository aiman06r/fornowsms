package com.dhananjaytech.messages.design.component

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.RowStyle

/** Room for the card's 1 dp shadow under its last slice. */
private object SliceWindow : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rectangle(Rect(0f, 0f, size.width, size.height + with(density) { 3.dp.toPx() }))
}

private val Beyond = 48.dp

/**
 * One row of a card whose rows are separate items of a lazy list. The slices together look like one [AppCard], in every
 * card style, and a list of any length stays lazy. It follows the user's row style: with a card for each row every slice
 * is a whole card, with no cards it paints nothing. Say [band] for a [SectionBand]: it never becomes a card of its own.
 * Say [style] for a list that is one card for everybody.
 */
@Composable
fun Modifier.cardSlice(first: Boolean, last: Boolean, band: Boolean = false, style: RowStyle = AppTheme.spec.rowStyle): Modifier {
    val shapes = AppTheme.shapes
    when (style) {
        RowStyle.Plain -> return this
        RowStyle.OwnCards -> return if (band) this else padding(bottom = if (last) 0.dp else 6.dp).cardSurface(shapes.card).clip(shapes.card)
        RowStyle.OneCard -> Unit
    }
    val shape = if (first || last) shapes.card else RectangleShape
    val above = if (first) 0.dp else Beyond
    val below = if (last) 0.dp else Beyond
    // The card is painted taller than the row and cut to it, so the edge and the corners are the card's own.
    return clip(if (last) SliceWindow else RectangleShape)
        .grow(-above, -below)
        .cardSurface(shape)
        .then(if (first || last) Modifier.clip(shape) else Modifier)
        .grow(above, below)
}

private fun Modifier.grow(above: Dp, below: Dp): Modifier = layout { measurable, constraints ->
    val top = above.roundToPx()
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height + top + below.roundToPx()) { placeable.place(0, top) }
}
