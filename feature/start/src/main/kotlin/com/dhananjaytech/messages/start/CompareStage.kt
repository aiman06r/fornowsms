package com.dhananjaytech.messages.start

import android.graphics.BlurMaskFilter
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.Amount
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.AppHaptics
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.Curves
import com.dhananjaytech.messages.design.theme.AppTheme
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val Top = 0.02f
private const val Bottom = 0.98f

/**
 * The line between the old list and the sorted one. [position] is its place, 0 at the top to 1 at the bottom.
 * [rows] are the messages of the card: all six, or five on a short screen.
 */
@Stable
internal class Seam(sweeps: Boolean, private val scope: CoroutineScope, val rows: List<SortedRow> = SortedRows) {
    /** Where the seam lies when nothing moves it: under the last row but two, so two old rows stay in view. */
    private val rest = (rows.size - 2f) / rows.size
    var position by mutableFloatStateOf(if (sweeps) Top else rest)
        private set
    var height by mutableIntStateOf(0)

    /** One scale for each row's icon: it grows once when the seam first passes it. */
    val icons = List(rows.size) { Animatable(1f) }
    private val grown = BooleanArray(rows.size)
    private var above = sortedAt(position)
    private var sweep: Job? = null
    var swept = !sweeps
        private set

    /** Rows above the seam. */
    val sorted: Int get() = sortedAt(position)

    private fun sortedAt(at: Float) = floor(at * rows.size + 0.25f).toInt().coerceIn(0, rows.size)

    /** Moves the seam. [byHand] gives one tick for each row the finger passes. */
    fun moveTo(next: Float, motion: AppMotion, haptics: AppHaptics?, byHand: Boolean) {
        position = next.coerceIn(Top, Bottom)
        val now = sortedAt(position)
        if (now == above) return
        if (now > above && motion.full) {
            for (row in above until now) {
                if (grown[row]) continue
                grown[row] = true
                scope.launch {
                    icons[row].snapTo(0.85f)
                    icons[row].animateTo(1f, motion.tween(140))
                }
            }
        }
        above = now
        if (byHand) haptics?.tick()
    }

    /** The first look at the page: the seam sweeps down by itself, once. A touch takes over. */
    fun sweep(motion: AppMotion) {
        if (swept) return
        swept = true
        if (!motion.full) return moveTo(rest, motion, null, false)
        sweep = scope.launch {
            animate(Top, rest, animationSpec = motion.tween(600, easing = Curves.Morph)) { value, _ -> moveTo(value, motion, null, false) }
        }
    }

    /** A finger took the seam: the sweep stops where it is. */
    fun hold() {
        swept = true
        sweep?.cancel()
        sweep = null
    }

    /** A tap elsewhere: the sweep ends at once. */
    fun finish(motion: AppMotion) {
        if (sweep?.isActive == true || !swept) {
            hold()
            moveTo(rest, motion, null, false)
        }
    }
}

@Composable
internal fun rememberSeam(played: Boolean): Seam {
    val motion = AppTheme.motion
    val scope = rememberCoroutineScope()
    // A short screen leaves the last row out: five taller rows read better than six thin ones.
    val rows = if (shortScreen()) SortedRows.dropLast(1) else SortedRows
    return remember(rows.size) { Seam(sweeps = motion.full && !played, scope, rows) }
}

/**
 * Page 2. The raw list lies below, the sorted list above it is cut off at the seam. Drag anywhere on the card:
 * the seam follows the finger. TalkBack moves it one row at a time.
 */
@Composable
internal fun CompareStage(seam: Seam, source: String, active: Boolean, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val haptics = AppTheme.haptics
    LaunchedEffect(active, motion.level) {
        if (active && motion.full) seam.sweep(motion)
        else if (active) seam.finish(motion)
        else if (seam.swept) seam.hold()
    }

    val label = stringResource(R.string.start_compare)
    val state = stringResource(R.string.start_compare_state, seam.sorted, seam.rows.size)
    val shape = RoundedCornerShape(28.dp)
    BoxWithConstraints(
        modifier
            .onSizeChanged { seam.height = it.height }
            .drawWithCache {
                // A soft shadow that only shows under the card: narrower than the card and blurred, made once.
                val low = 26.dp.toPx()
                val round = 28.dp.toPx()
                val soft = Paint().apply { color = OldShadow.copy(alpha = 0.5f) }
                soft.asFrameworkPaint().maskFilter = BlurMaskFilter(36.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
                onDrawBehind {
                    drawIntoCanvas { it.drawRoundRect(low, 2f * low, size.width - low, size.height, round, round, soft) }
                    val line = 1.dp.toPx()
                    drawRoundRect(OldShadow, Offset(-line, -line), Size(size.width + 2f * line, size.height + 2f * line), CornerRadius(round + line), alpha = 0.08f)
                }
            }
            .clip(shape)
            .pointerInput(seam, motion, haptics) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    seam.hold()
                    val drag = awaitVerticalTouchSlopOrCancellation(down.id) { change, over ->
                        change.consume()
                        seam.moveTo(seam.position + over / size.height, motion, haptics, true)
                    }
                    if (drag != null) {
                        verticalDrag(drag.id) { change ->
                            seam.moveTo(seam.position + change.positionChange().y / size.height, motion, haptics, true)
                            change.consume()
                        }
                    }
                }
            }
            .semantics {
                contentDescription = label
                stateDescription = state
                progressBarRangeInfo = ProgressBarRangeInfo(seam.sorted.toFloat(), 0f..seam.rows.size.toFloat(), seam.rows.size - 1)
                setProgress { rows ->
                    seam.hold()
                    seam.moveTo((rows.roundToInt() - 0.2f) / seam.rows.size, motion, haptics, true)
                    true
                }
            },
    ) {
        // On short rows the handle is low and sits a little above the line: it then ends before the sender's code
        // below it and starts under the fact above it, so it touches no text.
        val roomy = maxHeight / seam.rows.size >= 60.dp
        Rows(seam.rows, Modifier.drawBehind { drawRect(OldPaper) }, OldLine) { row -> RawRow(row) }
        Rows(
            seam.rows,
            Modifier.drawWithContent {
                clipRect(bottom = size.height * seam.position) {
                    drawRect(colors.card)
                    this@drawWithContent.drawContent()
                }
            },
            colors.lineSoft,
        ) { row -> SortedLine(row) { seam.icons[seam.rows.indexOf(row)].value } }

        // The seam itself: a glow above, the line, and the handle with the name of the old app.
        Box(
            Modifier.fillMaxWidth().height(44.dp)
                .offset { IntOffset(0, (seam.position * seam.height - 22.dp.toPx()).roundToInt()) }
                .drawBehind {
                    val y = size.height / 2f
                    val glow = 44.dp.toPx()
                    drawRect(
                        Brush.verticalGradient(listOf(Color.Transparent, colors.accent.copy(alpha = 0.34f)), y - glow, y),
                        Offset(0f, y - glow), Size(size.width, glow),
                    )
                    drawRect(colors.accent, Offset(0f, y - 1.5.dp.toPx()), Size(size.width, 3.dp.toPx()))
                }
                .clearAndSetSemantics { },
            Alignment.CenterEnd,
        ) {
            Row(
                Modifier.padding(end = 12.dp).offset(y = if (roomy) 0.dp else (-5).dp).height(if (roomy) 34.dp else 24.dp)
                    .drawBehind { drawRoundRect(colors.accent, cornerRadius = CornerRadius(size.height / 2f)) }
                    .padding(start = 10.dp, end = 14.dp),
                Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
            ) {
                Column {
                    val arrow = if (roomy) 12.dp else 10.dp
                    AppIcon(LineIcons.ChevronUp, size = arrow, tint = colors.onAccent)
                    AppIcon(LineIcons.ChevronDown, size = arrow, tint = colors.onAccent)
                }
                AppText(source, style = AppTheme.type.label.capped(1.2f), color = colors.onAccent, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Rows(rows: List<SortedRow>, modifier: Modifier, line: Color, row: @Composable (SortedRow) -> Unit) {
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        rows.forEachIndexed { index, item ->
            Box(
                Modifier.weight(1f).fillMaxWidth().drawBehind {
                    if (index > 0) drawRect(line, size = Size(size.width, 1.dp.toPx()))
                },
                Alignment.CenterStart,
            ) { row(item) }
        }
    }
}

// The old list is the same dull grey paper in every look: light, dark and black. The sorted list above it is the app's.
private val OldPaper = Color(0xFFD9DBE1)
private val OldLine = Color(0x1A14162B)
private val OldFace = Color(0xFFA9ADB8)
private val OldLetter = Color(0xFF14162B)
private val OldSender = Color(0xFF2A2E3D)
private val OldText = Color(0xFF3D4252)
private val OldShadow = Color(0xFF14162B)

/** A message the way the old app showed it: a letter, the sender's code and the raw text. */
@Composable
private fun RawRow(row: SortedRow) {
    val sender = stringResource(row.sender)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).drawBehind { drawCircle(OldFace) }, Alignment.Center) {
            AppText(sender.substringAfter('-').take(1), style = AppTheme.type.bodyStrong.capped(1.2f), color = OldLetter, maxLines = 1)
        }
        Column(Modifier.weight(1f)) {
            AppText(sender, style = AppTheme.type.value.capped(1.3f), color = OldSender, maxLines = 1)
            AppText(stringResource(row.raw), style = AppTheme.type.sub.capped(1.3f), color = OldText, maxLines = 1)
        }
    }
}

/** The same message, read: its icon, who it is from and the one fact that matters. */
@Composable
private fun SortedLine(row: SortedRow, scale: () -> Float) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(
            row.icon.ref,
            Modifier.graphicsLayer {
                val s = scale()
                scaleX = s
                scaleY = s
            },
            color = row.icon.color,
        )
        AppText(stringResource(row.name), Modifier.weight(1f), style = AppTheme.type.nameUnread.capped(1.3f), maxLines = 1)
        Amount(stringResource(row.fact), row.money, style = AppTheme.type.figureSmall.capped(1.3f))
    }
}
