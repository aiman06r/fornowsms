package com.dhananjaytech.messages.chat.detail

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.TicketBack
import com.dhananjaytech.messages.chat.common.TurnOver
import com.dhananjaytech.messages.chat.common.icon
import com.dhananjaytech.messages.chat.common.rememberCue
import com.dhananjaytech.messages.chat.common.rememberTurned
import com.dhananjaytech.messages.chat.talk.rememberCopied
import com.dhananjaytech.messages.chat.text.LinkKind
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.chat.text.TextLink
import com.dhananjaytech.messages.chat.text.daysFrom
import com.dhananjaytech.messages.chat.text.groupReference
import com.dhananjaytech.messages.chat.text.placeOfAll
import com.dhananjaytech.messages.chat.text.placeOfClock
import com.dhananjaytech.messages.chat.text.placeOfDay
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.RouteLine
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.Tones
import com.dhananjaytech.messages.design.theme.mixInto
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.AppClock
import kotlinx.coroutines.delay

/** What the words on a ticket are called for each way to travel. */
private class TripWords(@param:StringRes val title: Int, @param:StringRes val number: Int, @param:StringRes val seat: Int, @param:StringRes val reference: Int) {
    val seats get() = if (seat == R.string.chat_coach_seat) R.string.chat_coach_seats else DesignR.string.common_seats
}

private fun Detail.Trip.Mode.words(): TripWords = when (this) {
    Detail.Trip.Mode.TRAIN -> TripWords(R.string.chat_train_ticket, DesignR.string.common_train, R.string.chat_coach_seat, R.string.chat_pnr)
    Detail.Trip.Mode.FLIGHT -> TripWords(R.string.chat_flight_ticket, DesignR.string.common_flight, DesignR.string.common_seat, R.string.chat_pnr)
    Detail.Trip.Mode.BUS -> TripWords(R.string.chat_bus_ticket, DesignR.string.common_bus, DesignR.string.common_seat, R.string.chat_pnr)
    Detail.Trip.Mode.CAB -> TripWords(R.string.chat_cab, R.string.chat_number_plate, DesignR.string.common_seat, R.string.chat_booking_number)
    Detail.Trip.Mode.METRO -> TripWords(R.string.chat_metro_ticket, R.string.chat_metro, DesignR.string.common_seat, R.string.chat_booking_number)
    Detail.Trip.Mode.SHIP -> TripWords(R.string.chat_ferry_ticket, R.string.chat_ferry, DesignR.string.common_seat, R.string.chat_booking_number)
}

@StringRes
internal fun Detail.Trip.Mode.ticketTitle(): Int = words().title

/** The engine's English status in the user's language. A waiting list keeps its number. */
@Composable
private fun statusWords(status: String): String = when {
    status == "Confirmed" -> stringResource(DesignR.string.common_trip_confirmed)
    status == "Cancelled" -> stringResource(DesignR.string.common_trip_cancelled)
    status == "Rescheduled" -> stringResource(DesignR.string.common_trip_new_time)
    status == "Delayed" -> stringResource(DesignR.string.common_parcel_delayed)
    status == "Arriving" -> stringResource(DesignR.string.common_trip_arriving)
    status == "Waitlist" -> stringResource(DesignR.string.common_trip_waiting_list)
    status.startsWith("Waitlist ") -> stringResource(DesignR.string.common_waiting_list_number, status.removePrefix("Waitlist ").trim())
    else -> status
}

/** The time, each minute while the page is in front. */
@Composable
private fun rememberMinutes(clock: AppClock): Long {
    var now by remember(clock) { mutableLongStateOf(clock.now()) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, clock) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                now = clock.now()
                delay(60_000 - now % 60_000)
            }
        }
    }
    return now
}

@Composable
private fun length(millis: Long): String {
    val minutes = (millis / 60_000).toInt()
    return when {
        minutes < 60 -> pluralStringResource(R.plurals.chat_minutes, minutes, minutes)
        minutes % 60 == 0 -> pluralStringResource(R.plurals.chat_hours, minutes / 60, minutes / 60)
        else -> stringResource(DesignR.string.common_hours_minutes, minutes / 60, minutes % 60)
    }
}

/** The screen stays on: the ticket is in the user's hand on the platform. */
@Composable
private fun StaysOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/**
 * A ticket for a train, flight, bus, cab or ferry. On the day of travel the vehicle stands where the timetable says it
 * should be; before that it rests in the middle of the line. It never claims to know the real place.
 */
@Composable
internal fun TripTop(ui: DetailUi, trip: Detail.Trip) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val time = LocalTimeText.current
    val now = rememberMinutes(ui.graph.clock)
    val words = trip.mode.words()
    val tones = colors.tones(ui.tint)
    val leaves = trip.departsAt
    val arrives = trip.arrivesAt?.takeIf { leaves != null && it > leaves }
    val cancelled = trip.status == "Cancelled"
    val today = !cancelled && leaves != null && (time.daysFrom(now, leaves) == 0 || (arrives != null && now in leaves..arrives))
    val timed = !cancelled && !trip.dayOnly && leaves != null && arrives != null
    val onWay = timed && now in leaves..arrives
    val rest = when {
        !timed -> 0.5f
        now > arrives -> 1f
        today -> ((now - leaves).toFloat() / (arrives - leaves)).coerceIn(0f, 1f)
        else -> 0.5f
    }
    var played by rememberSaveable { mutableStateOf(false) }
    val lift = remember { Animatable(if (today && !played && motion.lively) 0f else 1f) }
    LaunchedEffect(today) {
        played = true
        lift.animateTo(1f, motion.tween(220))
    }
    // On the day the vehicle does not drive in: its place says how far the trip is.
    // A trip that ends on another day turns the corner of a calendar page instead.
    val otherDay = if (arrives == null || time.date(arrives) == time.date(leaves!!)) null
    else time.day(arrives, leaves).let { if (time.daysFrom(leaves, arrives) == 1) stringResource(R.string.chat_next_day, it) else it }
    if (today && (arrives == null || now < arrives)) StaysOn()
    val cab = trip.mode == Detail.Trip.Mode.CAB
    val came = time.dateTime(ui.message.at)
    val places = remember(ui.text, trip) {
        val body = ui.text
        TripPlaces(
            day = leaves?.let { body.placeOfDay(time.dateTime(it), came) }, leaves = leaves?.takeIf { !trip.dayOnly }?.let { body.placeOfClock(time.dateTime(it)) },
            arrives = arrives?.takeIf { !trip.dayOnly }?.let { body.placeOfClock(time.dateTime(it)) }, seats = body.placeOfAll(trip.seats),
        )
    }
    val route: @Composable () -> Unit = { RouteLine(trip.mode.icon(), ui.tint, at = rest, trip = if (today || otherDay != null) null else ui.message.id.value, size = 36.dp) }

    val ticket: @Composable (Modifier) -> Unit = { turn -> Column(turn.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().ticketHalf(true, ui.tint, tones).padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 18.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                AppText(trip.name ?: ui.title, Modifier.weight(1f), AppTheme.type.bodyStrong)
                trip.status?.let { status ->
                    val bad = cancelled || status == "Delayed" || status == "Rescheduled"
                    val ink = if (bad) colors.error else if (status == "Confirmed" || status == "Arriving") tones.ink else colors.warn
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(if (bad) LineIcons.Alert else if (ink == tones.ink) LineIcons.Check else LineIcons.Clock, size = 17.dp, tint = ink)
                        AppText(statusWords(status), style = AppTheme.type.label, color = ink)
                    }
                }
            }
            // At the kerb the plate is what the eye looks for.
            if (cab && trip.number != null) Plate(trip.number!!, stringResource(words.number), tones.ink)
            if (leaves != null || trip.from != null || trip.to != null) {
                val starts = leaves?.takeIf { !trip.dayOnly }
                val ends = arrives?.takeIf { !trip.dayOnly }
                if (AppTheme.bigText) {
                    Stop(starts, trip.from, null, false, Modifier.padding(top = 12.dp).pointsTo(ui, places.leaves))
                    route()
                    Stop(ends, trip.to, otherDay, false, Modifier.pointsTo(ui, places.arrives), tint = ui.tint)
                } else {
                    Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp)) {
                        Stop(starts, trip.from, null, false, Modifier.weight(1f).pointsTo(ui, places.leaves), ends != null)
                        Stop(ends, trip.to, otherDay, true, Modifier.weight(1f).pointsTo(ui, places.arrives), starts != null, ui.tint)
                    }
                    route()
                }
                if (timed) {
                    val text = if (onWay) stringResource(DesignR.string.common_time_left, length(arrives - now + 59_999)) else length(arrives - leaves)
                    AppText(text, Modifier.fillMaxWidth().padding(top = 6.dp), AppTheme.type.label, tones.ink, align = TextAlign.Center)
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().graphicsLayer { translationY = 4.dp.toPx() * (1f - lift.value) }.ticketHalf(false, ui.tint, tones)
                .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 18.dp),
            Arrangement.spacedBy(14.dp),
        ) {
            val cells = listOfNotNull(
                leaves?.let { Cell(stringResource(DesignR.string.common_date), if (time.daysFrom(now, it) == 0) time.near(it, now) else time.weekdayAndDay(time.date(it)), marked = today, place = places.day) },
                trip.number?.takeIf { !cab }?.let { Cell(stringResource(words.number), it) },
                trip.seats.takeIf { it.isNotEmpty() }?.let { seats -> Cell(stringResource(if (seats.size > 1) words.seats else words.seat), seats.joinToString(" · ") { it.trim().replace(" ", ", ") }, large = today, place = places.seats) },
                trip.reference?.let { Cell(stringResource(words.reference), groupReference(it)) },
            )
            cells.chunked(if (AppTheme.bigText) 1 else 2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                    pair.forEach { FactCell(it, tones, lift, Modifier.weight(1f).pointsTo(ui, it.place)) }
                    if (pair.size == 1 && !AppTheme.bigText) Spacer(Modifier.weight(1f))
                }
            }
            val (copied, copy) = rememberCopied()
            val remind: @Composable (Modifier) -> Unit = { each ->
                val set = ui.state.reminder?.done == false
                TicketButton(stringResource(if (set) R.string.chat_reminder_set else DesignR.string.common_remind_me), if (set) LineIcons.Check else LineIcons.Bell, tones.soft, tones.ink, each) { ui.nav.editReminder(ui.state.reminder?.id, ui.message.id) }
            }
            val number = if (cab) trip.number ?: trip.reference else trip.reference
            val copies: @Composable (Modifier) -> Unit = { each ->
                val label = stringResource(if (copied) DesignR.string.common_copied else if (words.reference == R.string.chat_pnr) DesignR.string.common_copy_pnr else R.string.chat_copy_number)
                TicketButton(label, if (copied) LineIcons.Check else LineIcons.Copy, colors.track, colors.ink, each) { copy(); ui.copy(number.orEmpty(), false) }
            }
            // A cab that is about to stop needs no reminder.
            val reminds = !(cab && trip.status == "Arriving")
            when {
                number == null -> if (reminds) remind(Modifier.fillMaxWidth())
                reminds -> ButtonPair(first = copies, second = remind)
                else -> copies(Modifier.fillMaxWidth())
            }
        }
    } }
    TurnOver(rememberTurned(ui.message.id), ticket) { turn -> TicketBack(ui.text, ui.tint, turn, AppTheme.shapes.cardRadius) }
    Facts(
        listOfNotNull(
            if (trip.mode == Detail.Trip.Mode.TRAIN && !cancelled) Fact(LineIcons.OpenExternal.ref, ui.tint, stringResource(R.string.chat_live_status)) { ui.show(DetailOver.Link(LiveTrains, false)) } else null,
            correctFact(ui),
        ),
    )
}

/** The railway's own page. Nothing about the ticket is put in the address. */
private val LiveTrains = TextLink(0..0, LinkKind.WEB, "https://enquiry.indianrail.gov.in/mntes/", "enquiry.indianrail.gov.in")

@Composable
private fun Stop(at: Long?, place: String?, day: String?, end: Boolean, modifier: Modifier = Modifier, gap: Boolean = false, tint: Color = Color.Unspecified) {
    val time = LocalTimeText.current
    val align = if (end) TextAlign.End else TextAlign.Start
    Column(modifier.semantics(mergeDescendants = true) { }, horizontalAlignment = if (end) Alignment.End else Alignment.Start) {
        // Without a time the place still stands level with the other place.
        if (at != null || gap) AppText(at?.let { time.time(it) }.orEmpty(), style = AppTheme.type.figure.capped(1.5f), maxLines = 1, align = align)
        if (place != null) AppText(place, style = AppTheme.type.value, align = align)
        if (day != null) Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            // On the inner side of the words, so that nothing is missing at the edge when the page has gone.
            if (end) NextPage(tint)
            AppText(day, style = AppTheme.type.section, color = AppTheme.colors.inkSoft, align = align)
            if (!end) NextPage(tint)
        }
    }
}

/** The number plate of a cab, framed like the plate itself. */
@Composable
private fun Plate(number: String, label: String, ink: Color) {
    AppText(
        number,
        Modifier.padding(top = 12.dp).drawBehind {
            val line = 1.5.dp.toPx()
            drawRoundRect(ink, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(8.dp.toPx()), Stroke(line))
        }.padding(horizontal = 12.dp, vertical = 6.dp).semantics { contentDescription = "$label $number" },
        AppTheme.type.figure.capped(1.5f), maxLines = 1,
    )
}

/** A calendar page that turns its corner once and goes: the trip ends on another day. */
@Composable
private fun NextPage(tint: Color) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    var over by rememberSaveable { mutableStateOf(false) }
    if (over || !motion.marks(editing = false)) return
    val turn = rememberCue(true, 210, editing = false)
    val stays = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        delay(600)
        stays.animateTo(0f, motion.fade())
        over = true
    }
    val page = remember { Path() }
    val corner = remember { Path() }
    Spacer(
        Modifier.size(13.dp, 14.dp).graphicsLayer { alpha = turn.alpha * stays.value }.drawBehind {
            val ink = colors.tones(tint).ink
            val line = 1.5.dp.toPx()
            val side = turn.size(0f, 4f, 9f, 7f).dp.toPx()
            val edge = line / 2
            val right = size.width - edge
            val bottom = size.height - edge
            page.rewind()
            page.apply { moveTo(edge, edge); lineTo(right - side, edge); lineTo(right, edge + side); lineTo(right, bottom); lineTo(edge, bottom); close() }
            drawPath(page, ink, style = Stroke(line, join = StrokeJoin.Round))
            corner.rewind()
            corner.apply { moveTo(right - side, edge); lineTo(right - side, edge + side); lineTo(right, edge + side); close() }
            drawPath(corner, ink)
        },
    )
}

private class Cell(val label: String, val value: String, val marked: Boolean = false, /** Read while walking along the train. */ val large: Boolean = false, val place: IntRange? = null)

/** Where the SMS says each part of a ticket. */
private class TripPlaces(val day: IntRange?, val leaves: IntRange?, val arrives: IntRange?, val seats: IntRange?)

@Composable
private fun FactCell(cell: Cell, tones: Tones, lift: Animatable<Float, *>, modifier: Modifier) {
    Column(
        modifier.semantics(mergeDescendants = true) { }.then(
            if (!cell.marked) Modifier else Modifier.drawBehind {
                val out = 8.dp.toPx()
                drawRoundRect(tones.ink.copy(alpha = lift.value), Offset(-out, -out * 0.75f), Size(size.width + out, size.height + out * 1.5f), CornerRadius(12.dp.toPx()), Stroke(1.5.dp.toPx()))
            },
        ),
    ) {
        AppText(cell.label, style = AppTheme.type.value, color = AppTheme.colors.inkSoft)
        AppText(cell.value, style = if (cell.large) AppTheme.type.figure.capped(1.5f) else AppTheme.type.bodyStrong)
    }
}

@Composable
private fun TicketButton(text: String, icon: ImageVector, fill: Color, ink: Color, modifier: Modifier, label: String? = null, onClick: () -> Unit) {
    Row(
        modifier.clip(CircleShape).tap(label = label, onClick = onClick).drawBehind { drawRect(fill) }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        AppIcon(icon, size = 19.dp, tint = ink)
        AppText(text, style = AppTheme.type.tabSelected, color = ink, maxLines = 2)
    }
}

/** The upper, coloured half of a ticket or its lower, plain half, with a round bite on both sides of the tear. */
@Composable
private fun Modifier.ticketHalf(upper: Boolean, tint: Color, tones: Tones): Modifier {
    val colors = AppTheme.colors
    val radius: Dp = AppTheme.shapes.cardRadius
    return drawWithCache {
        val corner = CornerRadius(radius.toPx())
        val none = CornerRadius.Zero
        val w = size.width
        val h = size.height
        val body = Path().apply {
            addRoundRect(RoundRect(Rect(0f, 0f, w, h), if (upper) corner else none, if (upper) corner else none, if (upper) none else corner, if (upper) none else corner))
        }
        val tear = if (upper) h else 0f
        val bites = Path().apply {
            addOval(Rect(Offset(0f, tear), 9.dp.toPx()))
            addOval(Rect(Offset(w, tear), 9.dp.toPx()))
        }
        val shape = Path.combine(PathOperation.Difference, body, bites)
        val brush = if (upper) Brush.verticalGradient(listOf(tint.mixInto(colors.card, 0.30f), tint.mixInto(colors.card, 0.18f))) else Brush.verticalGradient(listOf(colors.card, colors.card))
        val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
        onDrawBehind {
            drawPath(shape, brush)
            if (!upper) drawLine(tones.line, Offset(18.dp.toPx(), 0f), Offset(w - 18.dp.toPx(), 0f), 1.5.dp.toPx(), pathEffect = dash)
        }
    }
}
