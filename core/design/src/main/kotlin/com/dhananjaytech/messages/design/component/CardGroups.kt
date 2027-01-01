package com.dhananjaytech.messages.design.component

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.AppColors
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.CardStyle
import com.dhananjaytech.messages.design.theme.RowStyle
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * The cards of a lazy list whose rows move (`animateItem`). The list paints each card as one surface from its first to
 * its last row, so a row that leaves, comes or changes places never opens a hole in it. The rows paint nothing at rest.
 *
 *     val groups = rememberCardGroups(list)
 *     LazyColumn(Modifier.cardGroups(groups, 12.dp), list) {
 *         items(…, key = { it.id }) { n -> Row(Modifier.animateItem().padding(horizontal = 12.dp).cardSlice(groups, it.id, n == 0, n == last)) }
 *         item("end") { Spacer(Modifier.animateItem().cardAnchor(groups, "end")) }
 *     }
 */
@Stable
class CardGroups internal constructor(internal val list: LazyListState) {
    internal val parts = HashMap<Any, PartNode>()

    /** True while rows move over each other. */
    internal var moving by mutableStateOf(false)

    /** Counts the frames of a movement, so that a row follows the edge of its card. */
    internal var frame by mutableIntStateOf(0)
}

@Composable
fun rememberCardGroups(list: LazyListState): CardGroups = remember(list) { CardGroups(list) }

/** On the lazy list itself, inside its own layers. [edge] is the space at both sides of the cards. */
@Composable
fun Modifier.cardGroups(groups: CardGroups, edge: Dp): Modifier =
    if (AppTheme.spec.rowStyle != RowStyle.OneCard) this else this then GroupsElement(groups, edge, AppTheme.shapes.card, AppTheme.colors, AppTheme.spec.cardStyle)

/**
 * One row of a card in a list with [cardGroups]. [key] is the key of the list item. [sway] is how far a layer around this
 * modifier may move the row sideways: what the row paints then stays inside the card. In the other row styles it is the
 * plain [cardSlice].
 */
@Composable
fun Modifier.cardSlice(groups: CardGroups, key: Any, first: Boolean, last: Boolean, band: Boolean = false, sway: Dp = 0.dp): Modifier {
    if (AppTheme.spec.rowStyle != RowStyle.OneCard) return cardSlice(first, last, band)
    val colors = AppTheme.colors
    val fill = colors.cardFillOf(AppTheme.spec.cardStyle)
    // Rows that pass over each other cover each other, also when the card lets the sky through. Glass stays glass.
    val solid = if (AppTheme.spec.cardStyle == CardStyle.Glass) Color.Transparent else fill.compositeOver(colors.background)
    return this then PartElement(groups, key, first, last, anchor = false, solid, AppTheme.shapes.card, sway)
}

/** An item without a size before the first or after the last card. The edge of that card moves with it. */
fun Modifier.cardAnchor(groups: CardGroups, key: Any): Modifier = this then PartElement(groups, key, first = false, last = false, anchor = true, Color.Transparent, RectangleShape, 0.dp)

private data class PartElement(
    val groups: CardGroups, val key: Any, val first: Boolean, val last: Boolean, val anchor: Boolean, val solid: Color, val shape: Shape, val sway: Dp,
) : ModifierNodeElement<PartNode>() {
    override fun create() = PartNode(groups, this)
    override fun update(node: PartNode) = node.become(this)
}

/** Says where a row of a card really is while it glides to its place, and keeps what the row draws inside the card. */
internal class PartNode(private var groups: CardGroups, element: Any) : Modifier.Node(), DrawModifierNode {
    private var now = element as PartElement
    private val clip = Path()
    val first get() = now.first
    val last get() = now.last
    val anchor get() = now.anchor

    /** The card of this row, measured from the row's top. A row that travels from another card passes over the edges. */
    var cardTop = 0f
    var cardBottom = 0f
    var travels = false
    var y = 0f

    fun become(element: Any) {
        leave()
        now = element as PartElement
        groups = now.groups
        enter()
        invalidateDraw()
    }

    private fun enter() { groups.parts[now.key] = this }
    private fun leave() { if (groups.parts[now.key] === this) groups.parts.remove(now.key) }
    override fun onAttach() = enter()
    override fun onDetach() = leave()

    val place: LayoutCoordinates? get() = if (isAttached) requireLayoutCoordinates().takeIf { it.isAttached } else null

    override fun ContentDrawScope.draw() {
        if (now.anchor) return drawContent()
        // At rest only the two ends of a card have corners to respect; no row needs a layer of its own.
        if (!groups.moving) return inside(if (now.first) 0f else -Beyond.toPx(), size.height + if (now.last) 0f else Beyond.toPx())
        groups.frame
        if (travels) cover() else inside(cardTop, cardBottom) { cover() }
    }

    private fun ContentDrawScope.cover() {
        val aside = now.sway.toPx()
        drawRect(now.solid, Offset(aside, 0f), Size(size.width - 2 * aside, size.height))
        if (aside > 0f) drawContent() else clipRect { this@cover.drawContent() }
    }

    /** Draws cut to the shape of a card from [top] to [bottom], and never beside or below the row itself. */
    private fun ContentDrawScope.inside(top: Float, bottom: Float, draw: () -> Unit = { drawContent() }) {
        if (bottom <= top) return
        val round = top > -Beyond.toPx() + 1f || bottom < size.height + Beyond.toPx() - 1f
        clipRect(top = 0f, bottom = size.height) {
            if (!round) return@clipRect draw()
            val outline = now.shape.createOutline(Size(size.width, bottom - top), layoutDirection, this)
            clipPath(clip.apply { reset(); addOutline(outline); translate(Offset(0f, top)) }) { draw() }
        }
    }
}

private data class GroupsElement(val groups: CardGroups, val edge: Dp, val shape: Shape, val colors: AppColors, val style: CardStyle) : ModifierNodeElement<GroupsNode>() {
    override fun create() = GroupsNode(groups, edge, shape, colors, style)
    override fun update(node: GroupsNode) {
        node.groups = groups
        node.edge = edge
        node.shape = shape
        node.colors = colors
        node.style = style
        node.invalidateDraw()
    }
}

/** Frames without a movement before the surface rests: a spring that swings back stands still for one of them. */
private const val REST = 3
private val Beyond = 48.dp

private class GroupsNode(var groups: CardGroups, var edge: Dp, var shape: Shape, var colors: AppColors, var style: CardStyle) : Modifier.Node(), DrawModifierNode {
    /** Top and bottom of each card in view, one after the other. */
    private val cards = ArrayList<Float>()
    private val shifts = ArrayList<Float>()
    private val page = Path()
    private val whole = Path()
    private val cardPath = Path()

    /** Which cards have only page between them and the next card, or the end of the list. */
    private val alone = ArrayList<Int>()
    private var still = REST
    private var asked = false

    /** The space between two cards, as last seen. */
    private var between = 0f

    override fun onDetach() {
        asked = false
        still = REST
        groups.moving = false
    }

    /** Finds the cards from the places that the rows go to, and moves their edges as the item behind each edge moves now. True when a row is on its way. */
    private fun find(height: Float, beyond: Float): Boolean {
        cards.clear()
        alone.clear()
        val me = requireLayoutCoordinates()
        val info = groups.list.layoutInfo
        val items = info.visibleItemsInfo
        fun target(i: Int) = (items[i].offset - info.viewportStartOffset).toFloat()
        shifts.clear()
        items.indices.forEach { i ->
            val place = groups.parts[items[i].key]?.place
            shifts += if (place == null) 0f else (me.localPositionOf(place, Offset.Zero).y - target(i)).let { if (abs(it) < 0.6f) 0f else it }
        }
        fun rowEnd(i: Int) = target(i) + (groups.parts[items[i].key]?.place?.size?.height ?: items[i].size)
        var top = 0f
        var from = -1
        var closed = -2
        fun close(end: Int, bottom: Float) {
            cards += top
            cards += bottom
            for (i in from..end) groups.parts[items[i].key]?.let { row ->
                val y = target(i) + shifts[i]
                row.y = y
                row.cardTop = top - y
                row.cardBottom = bottom - y
                row.travels = shifts[i] != 0f && (row.cardTop > 3f || row.cardBottom < rowEnd(i) - target(i) - 3f)
            }
            from = -1
            closed = end
        }
        for (i in items.indices) {
            val part = groups.parts[items[i].key]
            // The last row can hear one frame late that it is the last one now. Until then it has no space below it.
            if (from >= 0 && (part == null || part.anchor || part.first)) close(i - 1, rowEnd(i - 1) + if (part == null) shifts[i - 1] else shifts[i] - if (part.first) between else 0f)
            if (closed == i - 1 && part != null && (part.first || part.anchor && i == items.lastIndex && items[i].size == 0)) alone += cards.size - 2
            if (part == null || part.anchor) continue
            if (from < 0) {
                from = i
                val before = if (i > 0) groups.parts[items[i - 1].key] else null
                // A card that began above the page has no corners in view.
                top = if (!part.first) minOf(target(i), 0f) - beyond else target(i) + if (before?.anchor == true) shifts[i - 1] else shifts[i]
            }
            if (part.last) {
                val after = if (i + 1 < items.size) groups.parts[items[i + 1].key] else null
                if (after?.first == true) between = target(i + 1) - rowEnd(i)
                close(i, rowEnd(i) + if (after != null) shifts[i + 1] else shifts[i])
            }
        }
        if (from >= 0) close(items.lastIndex, height + beyond)
        return shifts.any { it != 0f }
    }

    /** While rows are on their way the surface is drawn again on each frame. Scrolling alone asks for nothing. */
    private fun follow(moves: Boolean) {
        if (moves) still = 0 else if (still < REST) still++ else return
        if (asked) return
        asked = true
        coroutineScope.launch {
            withFrameNanos { }
            asked = false
            groups.moving = still < REST
            groups.frame++
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        follow(find(size.height, Beyond.toPx()))
        val left = edge.toPx()
        val line = style.lineWidth.toPx()
        val drop = 1.dp.toPx()
        clipRect {
            for (i in cards.indices step 2) {
                val box = Size(size.width - 2 * left, cards[i + 1] - cards[i])
                if (box.height > 0f && box.width > 0f) translate(left, cards[i]) { drawCardUnder(shape.createOutline(box, layoutDirection, this), colors, style, Color.Unspecified, drop) }
            }
        }
        val gaps = if (groups.moving) gaps(left) else null
        if (gaps == null) drawContent() else clipPath(gaps, ClipOp.Difference) { this@draw.drawContent() }
        clipRect {
            for (i in cards.indices step 2) {
                val box = Size(size.width - 2 * left - line, cards[i + 1] - cards[i] - line)
                if (box.height > 0f && box.width > 0f) translate(left, cards[i]) { drawCardEdge(shape.createOutline(box, layoutDirection, this), colors, style, Color.Unspecified, line) }
            }
        }
    }

    /** The page between the cards. A row that fades out stands still while its card closes, and must not show there. A row that crosses from card to card may. */
    private fun ContentDrawScope.gaps(left: Float): Path? {
        fun crossed(from: Float, to: Float) = groups.parts.values.any { it.travels && it.y < to && it.y + (it.place?.size?.height ?: 0) > from }
        if (alone.isEmpty()) return null
        page.reset()
        whole.reset()
        for (i in alone) {
            val below = if (i + 2 < cards.size) cards[i + 2] else maxOf(size.height, cards[i + 1])
            if (!crossed(cards[i + 1], below)) page.addRect(Rect(0f, cards[i + 1] - Beyond.toPx(), size.width, below + if (i + 2 < cards.size) Beyond.toPx() else 0f))
        }
        if (page.isEmpty) return null
        for (i in cards.indices step 2) {
            val box = Size(size.width - 2 * left, cards[i + 1] - cards[i])
            if (box.height > 0f && box.width > 0f) whole.addPath(cardPath.apply { reset(); addOutline(shape.createOutline(box, layoutDirection, this@gaps)) }, Offset(left, cards[i]))
        }
        return Path.combine(PathOperation.Difference, page, whole)
    }
}
