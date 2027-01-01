package com.dhananjaytech.messages.chat.talk

import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.TicketBack
import com.dhananjaytech.messages.chat.common.TurnOver
import com.dhananjaytech.messages.chat.common.icon
import com.dhananjaytech.messages.chat.common.rememberTurned
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.chat.text.daysFrom
import com.dhananjaytech.messages.chat.text.groupCode
import com.dhananjaytech.messages.chat.text.happened
import com.dhananjaytech.messages.chat.text.text
import com.dhananjaytech.messages.chat.text.weekdayTime
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.Amount
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.CodeTicket
import com.dhananjaytech.messages.design.component.CopyChip
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.Money
import com.dhananjaytech.messages.design.component.OrdersColor
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.cardSurface
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.spendIcon
import com.dhananjaytech.messages.design.motion.Stamp
import com.dhananjaytech.messages.design.motion.StrikeText
import com.dhananjaytech.messages.design.motion.shared
import com.dhananjaytech.messages.design.text.withPay
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.hasCode
import com.dhananjaytech.messages.model.payee
import java.util.Locale
import kotlinx.coroutines.delay

/** One message of a company: what matters is large, the full text is under it, a tap opens the details. */
@Composable
internal fun CompanyItem(message: Message, older: Message?, ui: ChatUi, detail: Detail?, reminder: Reminder?, firstCode: Boolean, flash: Boolean, modifier: Modifier = Modifier) {
    val time = LocalTimeText.current
    val starts = startsBlock(message, older, ui, time::date)
    Column(modifier.fillMaxWidth()) {
        if (starts) Separator(message, ui) else Box(Modifier.heightIn(min = 10.dp))
        val scam = ui.scamWarnings && message.insight?.scamReasons?.isNotEmpty() == true
        when {
            scam || message.waiting != null -> Plain(message, ui, flash)
            detail is Detail.Otp -> CodeCard(message, detail, ui, firstCode, flash)
            detail is Detail.Parcel && detail.deliveryCode != null && detail.stage != Detail.Parcel.Stage.DELIVERED -> ParcelCode(message, detail, ui, flash)
            else -> facts(message, detail, ui, reminder, timed = !starts)?.let { FactCard(message, it, ui, reminder, flash) } ?: Plain(message, ui, flash)
        }
        if (scam) ScamStrip({ ui.actions.open(message.id) })
        StarMark(message.starred, Modifier.padding(start = 6.dp, top = 4.dp))
    }
}

/** The card of a message grows into the top of its detail page. */
@Composable
internal fun Modifier.sharedMessage(id: MessageId): Modifier = shared("message-${id.value}", sameContent = false)

/** True for a short time after a copy, for the check mark. */
@Composable
internal fun rememberCopied(): Pair<Boolean, () -> Unit> {
    var count by remember { mutableStateOf(0) }
    var on by remember { mutableStateOf(false) }
    LaunchedEffect(count) {
        if (count == 0) return@LaunchedEffect
        delay(1_600)
        on = false
    }
    return on to { on = true; count++ }
}

/** What a code is for: "₹2,499 at Myntra", with the amount and the merchant marked for their colours. */
@Composable
internal fun purposeOf(otp: Detail.Otp, hideAmount: Boolean = false): AnnotatedString {
    val amount = otp.amount?.text()?.takeIf { !hideAmount }
    val purpose = otp.purpose
    val text = when {
        amount != null && purpose != null -> stringResource(DesignR.string.common_amount_at, amount, purpose)
        else -> purpose ?: amount ?: stringResource(DesignR.string.common_code)
    }
    return remember(text, amount, otp) { text.withPay(amount, otp.payee) }
}

/** "4:12 left", and how much of the code's life is left. */
@Composable
internal fun codeLife(otp: Detail.Otp, message: Message, now: Long): Pair<String?, Float> {
    val end = otp.expiresAt ?: return null to 1f
    val left = end - now
    if (left <= 0) return stringResource(R.string.chat_expired) to 0f
    val seconds = (left + 999) / 1000
    val text = if (seconds >= 3600) stringResource(R.string.chat_hours_left, seconds / 3600, (seconds % 3600) / 60) else stringResource(DesignR.string.common_time_left, "%d:%02d".format(Locale.ENGLISH, seconds / 60, seconds % 60))
    val life = (end - message.at).coerceAtLeast(1)
    return text to (left.toFloat() / life).coerceIn(0.02f, 1f)
}

@Composable
private fun CodeCard(message: Message, otp: Detail.Otp, ui: ChatUi, first: Boolean, flash: Boolean) {
    val now = rememberSeconds(ui.clock, otp.expiresAt)
    val (life, share) = codeLife(otp, message, now)
    var torn by rememberSaveable(message.id.value) { mutableStateOf(false) }
    val purpose = purposeOf(otp, ui.hideAmounts)
    val code = groupCode(otp.code, ui.grouping)
    val copy = { torn = true; ui.actions.copyCode(otp.code, message.id) }
    if (first) {
        val meta = listOfNotNull(ui.chat.title, life).joinToString(" · ")
        Ticket(message, ui, AppTheme.colors.accentTone, flash) { CodeTicket(purpose, code, meta, copy, it, timeLeft = share, copied = torn) }
    } else {
        // The header names the sender; for an old code the hour says more.
        val meta = listOfNotNull(LocalTimeText.current.time(message.at), life).joinToString(" · ")
        Hold(message, ui) { touch -> QuietCode(purpose, code, meta, torn, copy, Modifier.sharedMessage(message.id).flashRing(flash, AppTheme.shapes.card).then(touch)) }
    }
}

/** A code that works now: the ticket, and under it the first words of the SMS. Pulled to a side it shows the whole SMS on its back. */
@Composable
private fun Ticket(message: Message, ui: ChatUi, color: Color, flash: Boolean, ticket: @Composable (Modifier) -> Unit) {
    val turned = rememberTurned(message.id)
    val words = shownText(message, ui)
    Hold(message, ui) { touch ->
        Column(Modifier.fillMaxWidth().then(touch)) {
            TurnOver(turned, { turn -> Box(Modifier.sharedMessage(message.id).flashRing(flash, RoundedCornerShape(AppTheme.shapes.ticketRadius)).then(turn)) { ticket(Modifier) } }) { turn -> TicketBack(words, color, turn, code = message.otp) }
            if (!turned.value && words.isNotBlank()) BubbleText(
                words, AppTheme.colors.inkSoft, ui.scale, Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp), AppTheme.type.words, maxLines = 2,
                code = message.otp.takeIf { !ui.labelGround }, ground = AppTheme.colors.background, onLink = null,
            )
        }
    }
}

@Composable
private fun ParcelCode(message: Message, parcel: Detail.Parcel, ui: ChatUi, flash: Boolean) {
    var torn by rememberSaveable(message.id.value) { mutableStateOf(false) }
    val code = parcel.deliveryCode ?: return
    val item = parcel.item ?: ui.chat.title
    val shown = groupCode(code, ui.grouping)
    val meta = listOfNotNull((parcel.courier ?: ui.chat.title).takeIf { it != item }, parcelTime(parcel, ui.today)).joinToString(" · ")
    val copy = { torn = true; ui.actions.copyCode(code, message.id) }
    if (parcel.codeIsOver(message, ui.today)) Hold(message, ui) { touch -> QuietCode(AnnotatedString(item), shown, meta, torn, copy, Modifier.sharedMessage(message.id).flashRing(flash, AppTheme.shapes.card).then(touch)) }
    else Ticket(message, ui, OrdersColor.Ticket, flash) { CodeTicket(item, shown, meta, copy, it, copied = torn, color = OrdersColor.Ticket) }
}

/** "today by 7 PM", or the day when no hour is known. */
@Composable
internal fun parcelTime(parcel: Detail.Parcel, now: Long): String? {
    val time = LocalTimeText.current
    val at = parcel.expectedAt ?: return null
    if (parcel.stage == Detail.Parcel.Stage.DELIVERED) return null
    val day = time.near(at, now)
    val hour = time.dateTime(at).hour
    return if (!parcel.dayOnly && hour in 1..22) stringResource(DesignR.string.common_day_by_time, day, time.shortTime(at)) else day
}

/** The few facts a card shows. */
private class Facts(
    val icon: IconRef, val title: String, val line: String?, val amount: String? = null, val money: Money = Money.Plain,
    val coupon: String? = null, val color: Color? = null, /** A bill of the user's reminders that waits to be paid. */ val bill: Boolean = false, val paid: Boolean = false,
)

@Composable
private fun facts(message: Message, detail: Detail?, ui: ChatUi, reminder: Reminder?, /** No line with the time stands right above. */ timed: Boolean): Facts? {
    val time = LocalTimeText.current
    val hidden = stringResource(R.string.chat_hidden_amount)
    fun money(it: com.dhananjaytech.messages.intel.Money?) = it?.let { m -> if (ui.hideAmounts) hidden else m.text() }
    fun moment(named: Long?): String? {
        val at = time.happened(named, message.at)
        return if (time.daysFrom(message.at, at) != 0) time.day(at, ui.today) else if (timed) time.time(at) else null
    }
    return when (detail) {
        is Detail.Transaction -> {
            val account = detail.accountEnding?.let { stringResource(R.string.chat_account, it) }
            val status = when (detail.status) {
                Detail.Transaction.Status.DONE -> null
                Detail.Transaction.Status.FAILED -> stringResource(DesignR.string.common_payment_failed)
                Detail.Transaction.Status.PENDING -> stringResource(DesignR.string.common_payment_pending)
                Detail.Transaction.Status.UPCOMING -> stringResource(DesignR.string.common_payment_upcoming)
            }
            val done = detail.status == Detail.Transaction.Status.DONE
            val sure = done && detail.directionSure
            Facts(
                (spendIcon(detail.spendCategory) ?: CategoryIcon.Other).ref, detail.counterparty ?: ui.chat.title, listOfNotNull(status, account, moment(detail.at)).joinToString(" · "),
                money(detail.amount)?.let { if (!sure) it else if (detail.incoming) "+$it" else "−$it" },
                if (!sure) Money.Plain else if (detail.incoming) Money.In else Money.Out,
            )
        }
        // Nothing came or went: no sign and no colour of a payment.
        is Detail.Balance -> Facts(
            LineIcons.Wallet.ref, stringResource(DesignR.string.common_balance), listOfNotNull(detail.accountEnding?.let { stringResource(R.string.chat_account, it) }, moment(detail.at)).joinToString(" · "),
            money(detail.balance), color = TileTint.Teal,
        )
        is Detail.Bill -> {
            val paid = detail.paid || reminder?.settled == true
            Facts(
                (spendIcon(detail.spendCategory) ?: CategoryIcon.Other).ref, detail.biller ?: ui.chat.title,
                if (paid) null else detail.dueAt?.let { stringResource(DesignR.string.common_due_on, time.day(it, ui.today)) },
                money(detail.amount), bill = !paid && reminder != null, paid = paid,
            )
        }
        is Detail.Trip -> Facts(
            detail.mode.icon().ref, listOfNotNull(detail.from, detail.to).takeIf { it.isNotEmpty() }?.joinToString(" → ") ?: detail.name ?: ui.chat.title,
            listOfNotNull(detail.departsAt?.let { if (detail.dayOnly) time.weekdayAndDay(time.date(it)) else time.weekdayTime(it) }, detail.number, detail.seats.joinToString(", ").takeIf { it.isNotEmpty() }).joinToString(" · "), color = ui.tint,
        )
        is Detail.Parcel -> Facts((spendIcon(message.insight?.topic) ?: CategoryIcon.Shopping).ref, detail.item ?: ui.chat.title, listOfNotNull(stringResource(detail.stage.words()), parcelTime(detail, ui.today)).joinToString(" · "))
        is Detail.Event -> Facts(
            spendIcon(message.insight?.topic)?.ref ?: CategoryIcon.Entertainment.ref.takeIf { detail.seats.isNotEmpty() } ?: LineIcons.Calendar.ref, detail.title ?: ui.chat.title,
            listOfNotNull(detail.at?.let { if (detail.dayOnly) time.weekdayAndDay(time.date(it)) else time.weekdayTime(it) }, detail.place, detail.seats.joinToString(", ").takeIf { it.isNotEmpty() }).joinToString(" · "), color = ui.tint,
        )
        is Detail.Offer -> Facts(
            LineIcons.Tag.ref, detail.title ?: ui.chat.title, detail.expiresAt?.let { stringResource(R.string.chat_until, time.day(it, ui.today)) }, coupon = detail.coupon, color = ui.tint,
        )
        else -> null
    }
}

internal fun Detail.Parcel.Stage.words(): Int = when (this) {
    Detail.Parcel.Stage.ORDERED -> DesignR.string.common_parcel_packed
    Detail.Parcel.Stage.SHIPPED -> DesignR.string.common_parcel_on_the_way
    Detail.Parcel.Stage.OUT_FOR_DELIVERY -> DesignR.string.common_parcel_out
    Detail.Parcel.Stage.DELIVERED -> DesignR.string.common_parcel_delivered
    Detail.Parcel.Stage.DELAYED -> DesignR.string.common_parcel_delayed
    Detail.Parcel.Stage.RETURNED -> DesignR.string.common_parcel_returned
}

@Composable
private fun FactCard(message: Message, facts: Facts, ui: ChatUi, reminder: Reminder?, flash: Boolean) {
    val colors = AppTheme.colors
    val shape = AppTheme.shapes.card
    val motion = AppTheme.motion
    val (copied, copy) = rememberCopied()
    Hold(message, ui, facts.money) { touch ->
        Column(Modifier.fillMaxWidth().sharedMessage(message.id).flashRing(flash, shape).cardSurface(shape).clip(shape).then(touch).padding(14.dp), Arrangement.spacedBy(10.dp)) {
            val end: @Composable () -> Unit = {
                when {
                    facts.coupon != null -> CopyChip(facts.coupon, facts.color ?: colors.accentTone, { copy(); ui.actions.copyCode(facts.coupon, message.id) }, copied = copied)
                    facts.amount != null -> Amount(facts.amount, facts.money, style = AppTheme.type.figureSmall)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (facts.color == null) IconTile(facts.icon) else IconTile(facts.icon, color = facts.color)
                Column(Modifier.weight(1f)) {
                    StrikeText(facts.title, facts.paid)
                    if (!facts.line.isNullOrBlank()) AppText(facts.line, style = AppTheme.type.sub, color = colors.inkSoft, maxLines = 3)
                    if (AppTheme.bigText) Box(Modifier.padding(top = 4.dp)) { end() }
                }
                if (!AppTheme.bigText) end()
            }
            BubbleText(shownText(message, ui), colors.inkSoft, ui.scale, style = AppTheme.type.words) { ui.actions.link(message, it) }
            if (facts.bill || facts.paid) Box(Modifier.fillMaxWidth()) {
                androidx.compose.animation.AnimatedVisibility(
                    facts.bill, enter = fadeIn(motion.fade()) + expandVertically(motion.tween(180)), exit = fadeOut(motion.fade(120)) + shrinkVertically(motion.tween(180)),
                ) { SmallButton(stringResource(DesignR.string.common_mark_paid), { if (reminder != null) ui.actions.paid(reminder.id) }) }
                Stamp(stringResource(DesignR.string.common_paid), facts.paid, Modifier.align(Alignment.CenterEnd), colors.moneyIn)
            }
        }
    }
}

/** A message without facts, or one that we warn about: just its words. */
@Composable
private fun Plain(message: Message, ui: ChatUi, flash: Boolean) {
    val shape = AppTheme.shapes.bubble(mine = false)
    val parts = remember(message.parts) { message.parts.visible() }
    Hold(message, ui) { touch ->
        Box(Modifier.atMost(0.92f).widthIn(min = 60.dp).flashRing(flash, shape).cardSurface(shape, AppTheme.colors.card).clip(shape).then(touch).padding(horizontal = 14.dp, vertical = 10.dp)) {
            BubbleContent(message, parts, AppTheme.colors.ink, ui)
        }
    }
}

@Composable
private fun Hold(message: Message, ui: ChatUi, money: Money = Money.Plain, content: @Composable (Modifier) -> Unit) {
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val time = LocalTimeText.current.nearTime(message.at, ui.today)
    val spoken = if (money == Money.Plain) time else stringResource(DesignR.string.common_pair,
        stringResource(if (money == Money.In) DesignR.string.common_received else DesignR.string.common_paid), time)
    content(
        Modifier.hiddenWhenShared(message.hasCode).pickedHere().onPlaced { place[0] = it }
            // While it is held it is drawn above the menu, and a message is never there twice.
            .graphicsLayer { alpha = if (ui.actions.held() == message.id) 0f else 1f }
            .touch(stringResource(R.string.chat_open_details), stringResource(R.string.chat_message_menu), { ui.actions.open(message.id) }) { ui.actions.hold(message) { place[0]?.takeIf { it.isAttached }?.boundsInRoot() } }
            .semantics(mergeDescendants = true) { stateDescription = spoken },
    )
}
