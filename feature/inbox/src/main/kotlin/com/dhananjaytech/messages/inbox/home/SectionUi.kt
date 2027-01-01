package com.dhananjaytech.messages.inbox.home

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.component.OrdersColor
import com.dhananjaytech.messages.inbox.R
import com.dhananjaytech.messages.inbox.row.Fact
import com.dhananjaytech.messages.inbox.row.Picture
import com.dhananjaytech.messages.inbox.row.RowMaker
import com.dhananjaytech.messages.inbox.row.RowUi
import com.dhananjaytech.messages.inbox.row.picture
import com.dhananjaytech.messages.inbox.text.HIDDEN_AMOUNT
import com.dhananjaytech.messages.inbox.text.spaced
import com.dhananjaytech.messages.inbox.text.text
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.design.text.withPay
import com.dhananjaytech.messages.model.About
import com.dhananjaytech.messages.model.AccountKind
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.HomeContent
import com.dhananjaytech.messages.model.HomeShortcut
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.figure
import com.dhananjaytech.messages.model.payee
import com.dhananjaytech.messages.model.settings.HomeSection
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.SectionSize

/** A tab of the inbox, ready to draw. */
@Immutable
internal data class TabUi(val id: CategoryId, val name: String, val icon: IconRef, val color: Color, val unread: Int = 0)

/** One section above the message list, ready to draw. */
@Immutable
internal sealed interface SectionUi {
    val kind: HomeSectionKind
    val size: SectionSize

    /** The user's own heading and colour. Null: no heading, and the colour of the look. */
    val title: String? get() = null
    val color: Color? get() = null
}

@Immutable
internal data class TicketUi(
    override val size: SectionSize, val messageId: MessageId, val chat: ConversationId, val purpose: AnnotatedString, val code: String, val shown: String,
    /** [purpose] without the amount, for the lock on Money. */ val quiet: String, val from: String, val receivedAt: Long, val expiresAt: Long?, /** When the ticket goes, even if the code still works. */ val leavesAt: Long?, val hidden: Boolean,
    override val color: Color? = null,
) : SectionUi {
    override val kind get() = HomeSectionKind.CODE_TICKET
}

/** On the day of travel, while no code is live, the trip stands where the code ticket stands. Copy takes the PNR. */
@Immutable
internal data class TripTicketUi(
    override val size: SectionSize, val messageId: MessageId?, val reminder: ReminderId, val chat: ConversationId?, val way: String, val time: String, /** "C2 41 · PNR 0000000123" */ val meta: String, val pnr: String,
    val spoken: String, override val color: Color, /** When the trip is over and the ticket goes. */ val endsAt: Long,
) : SectionUi {
    override val kind get() = HomeSectionKind.CODE_TICKET
}

/** Bills, trips, parcels, reminders or balances. */
@Immutable
internal data class CardsUi(override val kind: HomeSectionKind, override val size: SectionSize, val cards: List<CardUi>, override val title: String? = null, override val color: Color? = null) : SectionUi

@Immutable
internal data class PinnedUi(override val size: SectionSize, val rows: List<RowUi>, override val title: String? = null) : SectionUi {
    override val kind get() = HomeSectionKind.PINNED
}

@Immutable
internal data class UnreadUi(override val size: SectionSize, val rows: List<RowUi>, val total: Int, override val title: String? = null) : SectionUi {
    override val kind get() = HomeSectionKind.UNREAD
}

@Immutable
internal data class ShortcutsUi(override val size: SectionSize, val items: List<Pair<HomeShortcut, Int>>, override val color: Color? = null) : SectionUi {
    override val kind get() = HomeSectionKind.SHORTCUTS
}

@Immutable
internal data class CardUi(
    val key: String,
    val kind: HomeSectionKind,
    val title: String,
    val sub: String,
    val picture: Picture.Icon,
    val reminder: ReminderId? = null,
    val message: MessageId? = null,
    /** The figure of the large card. */
    val figure: String? = null,
    /** More lines of the large card: minimum due, coach, account. */
    val more: String? = null,
    /** "Mark as paid" or "Done"; null when there is nothing to finish. */
    val finish: String? = null,
    /** True for a bill: it gets the Paid stamp. */
    val pays: Boolean = false,
    /** A payment of the same amount came in: ask before it counts as paid. */
    val asks: Boolean = false,
    val code: Fact.Code? = null,
    /** Seat or coach. */
    val seat: String? = null,
    val leg: Leg? = null,
    /** 0 ordered, 1 shipped, 2 out for delivery, 3 delivered. */
    val step: Int? = null,
    /** The user has just finished it: stamp, strike and fold, then it is gone. */
    val leaving: Boolean = false,
    /** The chat of [message]. Known only when the user locks chosen chats. */
    val chat: ConversationId? = null,
    /** The same card without amounts, for the lock on Money. Null when that lock is not used. */
    val quiet: CardUi? = null,
    /** When it is due, leaves or comes. The strip stands in this order. */
    val at: Long? = null,
    /** The words in [sub] and [more] that say a bill is late: they are red. */
    val late: String? = null,
)

@Immutable
internal data class Leg(val from: String, val to: String, val leaves: String, val arrives: String?, val vehicle: ImageVector)

/** Writes the sections in words. Pure, runs in the background. */
internal class SectionMaker(private val rows: RowMaker) {
    private val words = rows.words
    private val today = rows.today
    private val orders = rows.categories.firstOrNull { it.id == CategoryId.ORDERS }?.let { Color(it.colour) } ?: OrdersColor.Category

    fun ticket(c: HomeContent.Code): TicketUi {
        val otp = c.otp
        val amount = otp.amount?.takeIf { !rows.prefs.hideAmounts }?.text()
        val purpose = otp.purpose
        val quiet = if (purpose != null) words.get(R.string.inbox_code_for, purpose) else words.get(R.string.inbox_one_time_code)
        return TicketUi(
            c.section.size, c.message.id, c.message.conversationId,
            purpose = when {
                amount != null && purpose != null -> words.get(DesignR.string.common_amount_at, amount, purpose)
                amount != null -> words.get(R.string.inbox_code_for, amount)
                else -> quiet
            }.withPay(amount, otp.payee),
            code = otp.code, shown = spaced(otp.code, rows.prefs.grouping), quiet = quiet, from = c.senderTitle, receivedAt = c.message.at, expiresAt = otp.expiresAt,
            leavesAt = listOfNotNull(otp.expiresAt, rows.prefs.ticketMinutes?.let { c.message.at + it * 60_000L }).minOrNull(), hidden = rows.prefs.hideCodes, color = c.section.colour?.let(::Color),
        )
    }

    fun reminder(r: Reminder, kind: HomeSectionKind, chat: ConversationId? = null): CardUi =
        words(r, kind).copy(chat = chat, quiet = rows.quiet?.let { SectionMaker(it).words(r, kind).copy(chat = chat) })

    private fun words(r: Reminder, kind: HomeSectionKind): CardUi {
        val at = r.at
        val date = at?.let { words.date(it) }
        val sum = r.amount?.let(::money)
        val base = CardUi("r-" + r.id.value, kind, rows.plain(r.title), "", r.picture(orders), r.id, r.sourceMessageId, at = at)
        return when (kind) {
            HomeSectionKind.BILLS -> base.copy(
                sub = listOfNotNull(sum, date?.let { words.left(it, today) }).joinToString(", "), figure = sum,
                more = listOfNotNull(
                    date?.let { words.get(R.string.inbox_due, words.day(it, today), words.left(it, today)) },
                    r.minimumDue?.let { words.get(R.string.inbox_minimum, money(it)) },
                ).joinToString("\n"),
                finish = words.get(if (r.maybePaidByMessageId != null) R.string.inbox_paid_ask else DesignR.string.common_mark_paid), pays = true, asks = r.maybePaidByMessageId != null,
                late = date?.takeIf { it < today }?.let { words.left(it, today) },
            )
            HomeSectionKind.TRIPS -> {
                val trip = r.detail as? Detail.Trip
                val from = trip?.from
                val to = trip?.to
                val departs = trip?.departsAt ?: at
                base.copy(
                    title = if (from != null && to != null) words.get(DesignR.string.common_route, from, to) else r.way(trip),
                    sub = whenText(at, r.allDay || trip?.dayOnly == true), seat = trip?.seats?.joinToString(" ")?.ifEmpty { null } ?: r.note,
                    more = listOfNotNull(date?.let { words.near(it, today) }, listOfNotNull(trip?.number, trip?.name).joinToString(" ").ifEmpty { null }, trip?.status?.let(words::tripStatus)).joinToString(" · "),
                    leg = if (from != null && to != null && departs != null && !trip.dayOnly) Leg(from, to, words.time(departs), trip.arrivesAt?.let { words.time(it) }, r.kind.vehicle()) else null,
                )
            }
            HomeSectionKind.PARCELS -> {
                val parcel = r.detail as? Detail.Parcel
                val code = parcel?.deliveryCode
                base.copy(
                    sub = when {
                        parcel?.stage == Detail.Parcel.Stage.DELIVERED -> words.get(DesignR.string.common_parcel_delivered)
                        at == null -> words.get(DesignR.string.common_parcel_on_the_way)
                        else -> words.arrival(at, today, r.allDay || parcel?.dayOnly == true)
                    },
                    code = code?.let { rows.code(it, CategoryId.ORDERS, DesignR.string.common_delivery_code) },
                    more = parcel?.courier,
                    step = when (parcel?.stage) {
                        null -> null
                        Detail.Parcel.Stage.ORDERED -> 0
                        Detail.Parcel.Stage.SHIPPED, Detail.Parcel.Stage.DELAYED -> 1
                        Detail.Parcel.Stage.OUT_FOR_DELIVERY -> 2
                        Detail.Parcel.Stage.DELIVERED, Detail.Parcel.Stage.RETURNED -> 3
                    },
                )
            }
            else -> base.copy(
                sub = whenText(at, r.allDay), figure = sum, more = r.note?.let { rows.plain(it) },
                finish = words.get(DesignR.string.common_mark_done).takeIf { r.kind == ReminderKind.OWN || r.kind == ReminderKind.CALL_BACK },
            )
        }
    }

    /** A train without a route and a name is called by its number. */
    private fun Reminder.way(trip: Detail.Trip?): String = if (trip != null && title == trip.number) rows.number(title, trip) else title

    /** The first trip that leaves today, with its PNR. A trip without one has nothing to copy and stays a card. */
    fun tripOfToday(items: List<Reminder>, section: HomeSection, now: Long, chat: ConversationId?): TripTicketUi? {
        val r = items.filter { r ->
            val trip = r.detail as? Detail.Trip
            val leaves = trip?.departsAt
            leaves != null && !trip.dayOnly && !trip.reference.isNullOrBlank() && trip.status != "Cancelled" && words.date(leaves) == today && trip.endsAt(leaves) > now
        }.minByOrNull { (it.detail as Detail.Trip).departsAt!! } ?: return null
        val trip = r.detail as Detail.Trip
        val from = trip.from
        val to = trip.to
        val way = if (from != null && to != null) words.get(DesignR.string.common_route, from, to) else r.way(trip)
        val pnr = trip.reference!!
        val time = words.time(trip.departsAt!!)
        val meta = listOfNotNull(trip.seats.joinToString(" ").ifEmpty { null }, words.get(DesignR.string.common_pnr_number, pnr)).joinToString(" · ")
        return TripTicketUi(
            section.size, r.sourceMessageId, r.id, chat, way, time, if (section.size == SectionSize.SMALL) way else meta, pnr,
            listOf(way, time, meta).joinToString(", "), rows.colour(CategoryId.TRAVEL), trip.endsAt(trip.departsAt!!),
        )
    }

    private fun Detail.Trip.endsAt(leaves: Long): Long = arrivesAt ?: (leaves + HOUR)

    fun account(a: MoneyAccount): CardUi {
        val card = a.kind == AccountKind.CREDIT_CARD
        val figure = a.figure(null, false, today, words::date)
        val sum = figure?.amount
        val asOf = (if (figure?.about == About.AVAILABLE) a.availableAt else a.asOf)?.let { at ->
            when (val date = words.date(at)) {
                today -> words.get(DesignR.string.common_as_of, words.time(at))
                today.minusDays(1) -> words.get(R.string.inbox_as_of_yesterday)
                else -> words.get(DesignR.string.common_as_of, words.day(date, today))
            }
        }
        return CardUi(
            "a-" + a.id.value, HomeSectionKind.BALANCES, listOfNotNull(a.name, a.ending).joinToString(" "), sum?.let(::money) ?: words.get(DesignR.string.common_no_balance_yet),
            Picture.Icon((if (card) LineIcons.Card else LineIcons.Wallet).ref, rows.colour(CategoryId.MONEY)), figure = sum?.let(::money),
            more = listOfNotNull(when (figure?.about) {
                About.DUE, About.LATE -> words.get(R.string.inbox_due_now)
                About.PAID -> words.get(DesignR.string.common_paid)
                About.AVAILABLE -> words.get(DesignR.string.common_available)
                About.BALANCE, null -> null
            }, asOf).joinToString(" · "),
        )
    }

    private companion object {
        const val HOUR = 3_600_000L
    }

    private fun money(m: Money) = if (rows.prefs.hideAmounts) HIDDEN_AMOUNT else m.text()

    private fun whenText(at: Long?, allDay: Boolean): String {
        if (at == null) return words.get(DesignR.string.common_no_date)
        val day = words.near(words.date(at), today)
        return if (allDay) day else words.get(DesignR.string.common_pair, day, words.time(at))
    }
}

private fun ReminderKind.vehicle(): ImageVector = when (this) {
    ReminderKind.FLIGHT -> LineIcons.Plane
    ReminderKind.BUS -> LineIcons.Bus
    else -> LineIcons.Train
}

internal fun HomeSectionKind.title(): Int = when (this) {
    HomeSectionKind.CODE_TICKET -> DesignR.string.common_code_ticket
    HomeSectionKind.BILLS -> DesignR.string.common_category_bills
    HomeSectionKind.TRIPS -> DesignR.string.common_trips
    HomeSectionKind.PARCELS -> DesignR.string.common_parcels
    HomeSectionKind.REMINDERS -> DesignR.string.common_reminders
    HomeSectionKind.BALANCES -> DesignR.string.common_balances
    HomeSectionKind.PINNED -> DesignR.string.common_pinned
    HomeSectionKind.UNREAD -> DesignR.string.common_unread_messages
    HomeSectionKind.SHORTCUTS -> DesignR.string.common_shortcuts
}

/** The large picture of an empty tab. */
internal val emptyPicture: IconRef = TileIcon.SmsInbox.ref
