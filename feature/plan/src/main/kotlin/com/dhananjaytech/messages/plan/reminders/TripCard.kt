package com.dhananjaytech.messages.plan.reminders

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.CopyChip
import com.dhananjaytech.messages.design.component.RouteLine
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.RollingText
import com.dhananjaytech.messages.design.motion.Stamp
import com.dhananjaytech.messages.design.motion.StrikeText
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.plan.R
import com.dhananjaytech.messages.plan.common.WholeWords
import com.dhananjaytech.messages.plan.common.copy
import com.dhananjaytech.messages.plan.common.icon
import java.time.LocalTime
import kotlinx.coroutines.delay

/** A ticket: name and status, both times and places, the vehicle on its line, coach, seat and the PNR to copy. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TripCard(reminder: Reminder, trip: Detail.Trip, world: CardWorld, struck: () -> Float, opens: Modifier) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val type = AppTheme.type
    val color = world.colours.of(reminder.kind)
    val ink = { colors.tones(color).ink }
    val shape = AppTheme.shapes.card
    val off = trip.status == "Cancelled"
    val departs = trip.departsAt!!
    // Midnight is what the engine writes when the message named only the day.
    val timed = world.dates.localTime(departs) != LocalTime.MIDNIGHT
    val today = world.dates.date(departs) == world.today
    // The day of travel: the outline takes the trip's colour and the seat line rises, once.
    var greeted by rememberSaveable(reminder.id.value, departs) { mutableStateOf(!today || !motion.full) }
    val greeting = remember { Animatable(if (greeted) 1f else 0f) }
    LaunchedEffect(greeted) {
        if (!greeted) {
            greeting.animateTo(1f, motion.tween(220))
            greeted = true
        }
    }
    Column(
        Modifier.fillMaxWidth()
            .drawWithCache {
                val r = CornerRadius(shape.topStart.toPx(size, this))
                val from = lerp(colors.card, color, if (colors.isDark) 0.30f else 0.22f)
                val fill = Brush.linearGradient(0f to from, 0.75f to colors.card, start = Offset.Zero, end = Offset(size.width * 0.8f, size.height))
                val line = (if (today) 1.5.dp else 1.dp).toPx()
                onDrawBehind {
                    val tones = colors.tones(color)
                    drawRoundRect(fill, cornerRadius = r)
                    drawRoundRect(
                        if (off) colors.error else if (today) lerp(tones.line, tones.ink, greeting.value) else tones.line,
                        Offset(line / 2, line / 2), Size(size.width - line, size.height - line), r, Stroke(line),
                    )
                }
            }
            .clip(shape).then(opens).cardInset(),
    ) {
        val name = trip.name ?: trip.number ?: reminder.title
        // Large text: the status stands under the name, so the name keeps the whole width.
        val big = AppTheme.bigText
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            WholeWords(name, type.cardTitle, Modifier.weight(1f)) { StrikeText(name, struck, style = it, maxLines = if (big) 3 else 2) }
            if (!big) TripStatus(trip, color, stamp = reminder.waitlist.isNotEmpty())
        }
        if (big) TripStatus(trip, color, Modifier.padding(top = 4.dp), stamp = reminder.waitlist.isNotEmpty())
        reminder.snoozed(world)?.let { AppText(it, { colors.inkSoft }, Modifier.padding(top = 3.dp), type.sub) }
        val leaves = if (timed) world.dates.time(departs) else ""
        val arrives = trip.arrivesAt?.takeIf { timed }?.let(world.dates::time).orEmpty()
        // At large font scales even short station names can break across lines in half a card.
        if (big) Column(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
            Place(leaves, trip.from!!, TextAlign.Start, Modifier)
            Place(arrives, trip.to!!, TextAlign.Start, Modifier, arrival = true)
        } else Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(8.dp, Alignment.End)) {
            Place(leaves, trip.from!!, TextAlign.Start, Modifier.weight(1f))
            Place(arrives, trip.to!!, TextAlign.End, Modifier.weight(1f), arrival = true)
        }
        RouteLine(trip.mode.icon(), if (off) colors.inkSoft else color, Modifier.padding(top = 8.dp), at = trip.partDone(world.now), trip = reminder.id.value, size = 34.dp)
        if (timed && !off) tripTime(trip, world)?.let { AppText(it, ink, Modifier.fillMaxWidth().padding(top = 2.dp), type.label, align = TextAlign.Center) }
        val (coach, seat) = if (off) null to null else coachAndSeat(trip)
        val moved = reminder.waitlist.takeIf { it.size > 1 && !off }.orEmpty()
        // The seat came after the wait: "Confirmed" lands like a stamp, and coach and seat turn over. Once.
        val won = trip.status == "Confirmed" && reminder.waitlist.isNotEmpty()
        var turned by rememberSaveable(reminder.id.value, won) { mutableStateOf(!won || !motion.full) }
        val turn = remember(won) { Animatable(if (turned) 0f else 90f) }
        LaunchedEffect(won) {
            if (turned) return@LaunchedEffect
            turned = true
            // After the stamp.
            delay(motion.millis(200).toLong())
            turn.animateTo(0f, motion.tween(320))
        }
        if (coach != null || seat != null || trip.reference != null || moved.isNotEmpty()) FlowRow(
            Modifier.fillMaxWidth().padding(top = 10.dp)
                .drawBehind {
                    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
                    drawLine(colors.tones(color).line, Offset.Zero, Offset(size.width, 0f), 1.5.dp.toPx(), pathEffect = dash)
                }
                // The PNR is drawn a little higher than the room it takes.
                .padding(top = 10.dp, bottom = if (trip.reference == null) 0.dp else 4.dp)
                .graphicsLayer { translationY = 4.dp.toPx() * (1f - greeting.value) },
            Arrangement.spacedBy(14.dp), Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            val flip = Modifier.graphicsLayer { rotationX = turn.value }
            if (coach != null) Fact(stringResource(R.string.plan_coach), coach, flip)
            if (seat != null) Fact(stringResource(if (trip.seats.size > 1) DesignR.string.common_seats else DesignR.string.common_seat), seat, flip)
            if (moved.isNotEmpty() && !won) Waited(moved)
            Spacer(Modifier.weight(1f))
            trip.reference?.let { PnrChip(it, color) }
        }
    }
}

/** "Confirmed" with a check, trouble in red, and a waiting list or RAC in a pill, because that seat is not sure yet. */
@Composable
internal fun TripStatus(trip: Detail.Trip, color: Color, modifier: Modifier = Modifier, stamp: Boolean = false) {
    val said = trip.status ?: return
    val colors = AppTheme.colors
    val style = AppTheme.type.label
    val bad = said == "Cancelled" || said == "Delayed" || said == "Rescheduled"
    val good = said == "Confirmed" || said == "Arriving"
    if (stamp && said == "Confirmed") {
        // After a wait this is news, so it lands. Later it simply stands there.
        var landed by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(Unit) { landed = true }
        return Stamp(statusWords(said), landed, modifier)
    }
    val tint = { if (bad) colors.error else if (good) colors.tones(color).ink else colors.warn }
    val pill = if (bad || good) Modifier else Modifier.drawBehind { drawRoundRect(colors.warnSoft, cornerRadius = CornerRadius(size.height / 2)) }.padding(start = 8.dp, end = 10.dp, top = 3.dp, bottom = 3.dp)
    Row(modifier.then(pill), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        AppIcon(if (bad) LineIcons.Alert else if (good) LineIcons.Check else LineIcons.Clock, tint, size = 15.dp)
        val place = said.substringAfter("Waitlist ", "").trim()
        val number = place.toIntOrNull()
        if (number == null) return@Row AppText(statusWords(said), tint, style = style, maxLines = 1)
        // Only the number rolls when the list moves.
        val words = stringResource(DesignR.string.common_waiting_list_number, "\u0000").split('\u0000')
        val whole = statusWords(said)
        Row(Modifier.clearAndSetSemantics { contentDescription = whole }, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            words.first().trim().takeIf { it.isNotEmpty() }?.let { AppText(it, tint, style = style, maxLines = 1) }
            RollingText(place, number.toDouble(), style = style, color = colors.warn)
            words.last().trim().takeIf { it.isNotEmpty() }?.let { AppText(it, tint, style = style, maxLines = 1) }
        }
    }
}

/** The engine's English status in the user's language. */
@Composable
private fun statusWords(status: String): String = when {
    status == "Confirmed" -> stringResource(DesignR.string.common_trip_confirmed)
    status == "Cancelled" -> stringResource(DesignR.string.common_trip_cancelled)
    status == "Rescheduled" -> stringResource(DesignR.string.common_trip_new_time)
    status == "Delayed" -> stringResource(DesignR.string.common_parcel_delayed)
    status == "Arriving" -> stringResource(DesignR.string.common_trip_arriving)
    status == "RAC" -> stringResource(R.string.plan_trip_rac)
    status == "Waitlist" -> stringResource(DesignR.string.common_trip_waiting_list)
    status.startsWith("Waitlist ") -> stringResource(DesignR.string.common_waiting_list_number, status.removePrefix("Waitlist ").trim())
    else -> status
}

@Composable
private fun Place(time: String, place: String, align: TextAlign, modifier: Modifier, arrival: Boolean = false) {
    Column(modifier, Arrangement.spacedBy(2.dp), if (align == TextAlign.End) Alignment.End else Alignment.Start) {
        if (time.isNotEmpty()) WholeWords(time, (if (arrival) AppTheme.type.cardFigure else AppTheme.type.figure).capped(1.12f), oneLine = true) { AppText(time, style = it, maxLines = 1) }
        WholeWords(place, AppTheme.type.cardTitle) { AppText(place, style = it, maxLines = 3, align = align) }
    }
}

@Composable
internal fun Fact(label: String, value: String, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    AppText(
        buildAnnotatedString {
            append("$label ")
            withStyle(SpanStyle(color = colors.ink, fontWeight = FontWeight(650))) { append(value) }
        },
        modifier,
        style = AppTheme.type.sub, color = colors.inkSoft,
    )
}

/** How the waiting list moved: "24 → 12 → 3". The last four numbers are enough. */
@Composable
private fun Waited(numbers: List<Int>) {
    val colors = AppTheme.colors
    val spoken = stringResource(DesignR.string.common_waiting_list_number, numbers.joinToString(", "))
    AppText(
        buildAnnotatedString {
            append(numbers.takeLast(4).dropLast(1).joinToString("") { "$it → " })
            withStyle(SpanStyle(color = colors.ink, fontWeight = FontWeight(650))) { append(numbers.last().toString()) }
        },
        Modifier.semantics { contentDescription = spoken }, AppTheme.type.sub, color = colors.inkSoft,
    )
}

/** "C2 41" is coach C2, seat 41. Several seats of one coach share it; anything else is shown as it came. */
internal fun coachAndSeat(trip: Detail.Trip): Pair<String?, String?> {
    if (trip.seats.isEmpty()) return null to null
    val parts = trip.seats.map { it.trim().split(Regex("[ /,]+")) }
    val coach = parts.first().first()
    return if (parts.all { it.size == 2 && it.first() == coach }) coach to parts.joinToString(", ") { it[1] } else null to trip.seats.joinToString(", ")
}

/** The vehicle stands where the timetable puts it, 0 to 1: at the start before the trip, on the way during it. */
internal fun Detail.Trip.partDone(now: Long): Float {
    val from = departsAt ?: return 0f
    return arrivesAt?.takeIf { it > from }?.let { ((now - from).toFloat() / (it - from)).coerceIn(0f, 1f) } ?: 0f
}

@Composable
private fun tripTime(trip: Detail.Trip, world: CardWorld): String? {
    val from = trip.departsAt!!
    val to = trip.arrivesAt?.takeIf { it > from } ?: return null
    return if (world.now in from until to) stringResource(DesignR.string.common_time_left, world.dates.duration((to - world.now + 59_999) / 60_000 * 60_000))
    else world.dates.duration(to - from)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PnrChip(pnr: String, color: Color) {
    val context = LocalContext.current
    var copied by remember(pnr) { mutableStateOf(0) }
    LaunchedEffect(copied) {
        if (copied > 0) {
            delay(1_600)
            copied = 0
        }
    }
    // The whole number: people read it to the ticket checker. With large text "PNR" stands before it, not inside.
    val big = AppTheme.bigText
    val chip: @Composable (String) -> Unit = { CopyChip(it, color, { if (context.copy(pnr)) copied++ }, copied = copied > 0, small = true) }
    if (!big) return chip(stringResource(DesignR.string.common_pnr_number, pnr))
    FlowRow(Modifier, Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        AppText(stringResource(DesignR.string.common_pnr_number, "").trim(), style = AppTheme.type.sub, color = AppTheme.colors.inkSoft)
        chip(pnr)
    }
}
