package com.dhananjaytech.messages.design.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Corners and sizes that follow the user's corner style and list density. */
@Immutable
class AppShapes internal constructor(corners: CornerStyle, private val bubble: BubbleShape, cardCorner: Dp? = null, private val avatar: AvatarShape = AvatarShape.Mixed) {
    val cardRadius: Dp = cardCorner?.coerceIn(0.dp, 30.dp) ?: when (corners) {
        CornerStyle.Round -> 22.dp
        CornerStyle.Soft -> 14.dp
        CornerStyle.Flat -> 10.dp
        CornerStyle.Square -> 6.dp
    }

    /** How round things are, from 0 (square) to 1 (round). */
    private val roundness: Float = when (corners) {
        CornerStyle.Round -> 1f
        CornerStyle.Soft -> 0.8f
        CornerStyle.Flat -> 0.6f
        CornerStyle.Square -> 0.4f
    }

    val card = RoundedCornerShape(cardRadius)
    val field = RoundedCornerShape(14.dp * roundness)
    val menu = RoundedCornerShape(20.dp * roundness)
    val sheet = RoundedCornerShape(topStart = 28.dp * roundness, topEnd = 28.dp * roundness)
    val dialog = RoundedCornerShape(28.dp * roundness)
    val ticketRadius: Dp = 22.dp * roundness
    val chip = RoundedCornerShape(8.dp)
    val pill: Shape = CircleShape

    /** A tile of this size: 14 dp corners at 44 dp, 10 dp at 36 dp. */
    fun tile(size: Dp): Shape = RoundedCornerShape(size * 0.315f * roundness.coerceAtLeast(0.45f))

    /** The picture of a list row: a [person] or a category tile. */
    fun picture(size: Dp, person: Boolean): Shape = when (avatar) {
        AvatarShape.Mixed -> if (person) CircleShape else tile(size)
        AvatarShape.Circle -> CircleShape
        AvatarShape.Rounded -> RoundedCornerShape(size * 0.315f)
        AvatarShape.Square -> RoundedCornerShape(size * 0.09f)
        AvatarShape.Drop -> RoundedCornerShape(50, 50, 50, 14)
    }

    /** A chat bubble. [tail] is the bottom corner nearest the sender; it is only small on the last bubble of a run. */
    fun bubble(mine: Boolean, tail: Boolean = true): Shape {
        val (corner, small) = when (bubble) {
            BubbleShape.Round -> 18.dp to 6.dp
            BubbleShape.Pill -> 24.dp to 24.dp
            BubbleShape.Soft -> 12.dp to 12.dp
            BubbleShape.Sharp -> 16.dp to 0.dp
            BubbleShape.Square -> 4.dp to 4.dp
            BubbleShape.Tail -> return TailShape(mine, tail)
            BubbleShape.Cloud -> return CloudShape
        }
        val end = if (tail) small else corner
        return if (mine) RoundedCornerShape(corner, corner, end, corner) else RoundedCornerShape(corner, corner, corner, end)
    }
}

@Immutable
class AppSizes internal constructor(val density: ListDensity, previewLines: Int? = null) {
    val oneLine: Boolean get() = density == ListDensity.OneLine
    val rowPadding: Dp = when (density) {
        ListDensity.OneLine -> 4.dp
        ListDensity.Compact -> 8.dp
        ListDensity.Cosy -> 13.dp
        ListDensity.Roomy -> 17.dp
    }

    /** Between the name and the message under it. */
    val lineGap: Dp = when (density) {
        ListDensity.OneLine, ListDensity.Compact -> 2.dp
        ListDensity.Cosy -> 4.dp
        ListDensity.Roomy -> 5.dp
    }
    val avatar: Dp = when (density) {
        ListDensity.OneLine -> 28.dp
        ListDensity.Compact -> 38.dp
        ListDensity.Cosy -> 48.dp
        ListDensity.Roomy -> 52.dp
    }

    /** Lines of the message under the sender. */
    val snippetLines: Int = previewLines?.coerceIn(1, 3) ?: if (density == ListDensity.Roomy) 2 else 1
    val screenEdge: Dp = 12.dp
    /** The smallest place for a finger. A control may be drawn smaller: see `Modifier.reach`. */
    val touch: Dp = 48.dp

    /** Space that a list leaves at its end for the bottom bar and the compose button. */
    val barClearance: Dp = 168.dp
}
