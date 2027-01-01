package com.dhananjaytech.messages.chat.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.TicketBack
import com.dhananjaytech.messages.chat.common.TurnOver
import com.dhananjaytech.messages.chat.common.rememberTurned
import com.dhananjaytech.messages.chat.talk.QuietCode
import com.dhananjaytech.messages.chat.talk.codeLife
import com.dhananjaytech.messages.chat.talk.endFor
import com.dhananjaytech.messages.chat.talk.purposeOf
import com.dhananjaytech.messages.chat.talk.rememberCopied
import com.dhananjaytech.messages.chat.talk.rememberPassed
import com.dhananjaytech.messages.chat.talk.rememberSeconds
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.chat.text.groupCode
import com.dhananjaytech.messages.chat.text.placeOfAll
import com.dhananjaytech.messages.chat.text.placeOfClock
import com.dhananjaytech.messages.chat.text.placeOfDay
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.CodeTicket
import com.dhananjaytech.messages.design.component.CopyChip
import com.dhananjaytech.messages.design.component.DetailHeader
import com.dhananjaytech.messages.design.component.HeaderStub
import com.dhananjaytech.messages.design.component.Tag
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.settings.OtpAutoDelete

/** The same ticket as in the inbox, so a code looks and copies the same everywhere. */
@Composable
internal fun CodeTop(ui: DetailUi, otp: Detail.Otp) {
    val now = rememberSeconds(ui.graph.clock, otp.expiresAt)
    val (life, share) = codeLife(otp, ui.message, now)
    var torn by rememberSaveable { mutableStateOf(false) }
    val purpose = purposeOf(otp, ui.hides)
    val code = groupCode(otp.code, ui.settings.otp.grouping)
    val meta = listOfNotNull(ui.title, life).joinToString(" · ")
    val copy = { torn = true; ui.copy(otp.code, true) }
    if (rememberPassed(ui.graph.clock, otp.endFor(ui.message))) QuietCode(purpose, code, meta, torn, copy)
    else TurnOver(rememberTurned(ui.message.id), { turn -> CodeTicket(purpose, code, meta, copy, turn, timeLeft = share, copied = torn) }) { turn ->
        TicketBack(ui.text, AppTheme.colors.accentTone, turn, code = otp)
    }
}

@Composable
internal fun OtpAutoDelete.words(): String = when (val hours = hours) {
    null -> stringResource(DesignR.string.common_never)
    in 1..24 -> pluralStringResource(R.plurals.chat_after_hours, hours, hours)
    else -> pluralStringResource(R.plurals.chat_after_days, hours / 24, hours / 24)
}

@Composable
internal fun OfferTop(ui: DetailUi, offer: Detail.Offer) {
    val time = LocalTimeText.current
    val ends = offer.expiresAt?.let { time.day(it, ui.today) }
    val (copied, copy) = rememberCopied()
    DetailHeader(
        offer.title ?: ui.title, ui.title.takeIf { offer.title != null && offer.coupon == null }, ui.tint,
        ends?.let { HeaderStub(stringResource(R.string.chat_ends), it, LineIcons.Tag.ref, stringResource(R.string.chat_offer)) }, smallHero = true,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (offer.expiresAt != null && offer.expiresAt!! < ui.graph.clock.now()) Tag(stringResource(R.string.chat_expired), AppTheme.colors.inkSoft, icon = LineIcons.Clock)
            offer.coupon?.let { code -> CopyChip(code, ui.tint, { copy(); ui.copy(code, false) }, copied = copied) }
        }
    }
}

/** A film, a table, a doctor or a visit. */
@Composable
internal fun EventTop(ui: DetailUi, event: Detail.Event) {
    val colors = AppTheme.colors
    val time = LocalTimeText.current
    val kind = ui.state.reminder?.kind
    val film = kind == ReminderKind.FILM || (kind == null && event.seats.isNotEmpty())
    val doctor = kind == ReminderKind.DOCTOR
    val icon = if (film) CategoryIcon.Entertainment.ref else if (doctor) CategoryIcon.Health.ref else LineIcons.Calendar.ref
    val label = stringResource(if (film) DesignR.string.common_film else if (doctor) R.string.chat_doctor else DesignR.string.common_event)
    val at = event.at
    val words = remember(ui.text, event) {
        val came = time.dateTime(ui.message.at)
        event.at?.let { at -> (if (event.dayOnly) null else ui.text.placeOfClock(time.dateTime(at))) ?: ui.text.placeOfDay(time.dateTime(at), came) } to ui.text.placeOfAll(event.seats)
    }
    DetailHeader(
        event.title ?: ui.title, if (event.title != null) ui.title.takeIf { it != event.place } else null, ui.tint,
        if (at == null) null else HeaderStub(time.day(at, ui.today), if (event.dayOnly) time.weekday(time.date(at)) else time.time(at), icon, label), Modifier.pointsTo(ui, words.first), smallHero = true,
        tag = event.place?.let { place -> { Tag(place, ui.tint, icon = LineIcons.Place) } },
    )
    Facts(
        listOfNotNull(
            event.seats.takeIf { it.isNotEmpty() }?.let { Fact(LineIcons.Film.ref, ui.tint, stringResource(DesignR.string.common_seats), it.joinToString(", "), arrow = false, onClick = words.second?.let { place -> { ui.point(place) } }) },
            event.reference?.let { copyFact(ui, stringResource(R.string.chat_booking_number), it) },
            event.place?.let { Fact(LineIcons.OpenExternal.ref, colors.moneyIn, stringResource(R.string.chat_directions)) { ui.openNow("geo:0,0?q=" + android.net.Uri.encode(it)) } },
            remindFact(ui), correctFact(ui),
        ),
    )
}
