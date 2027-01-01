package com.dhananjaytech.messages.data.repo

import com.dhananjaytech.messages.data.MessageIds
import com.dhananjaytech.messages.data.db.CODES
import com.dhananjaytech.messages.data.db.SimKey
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.HomeContent
import com.dhananjaytech.messages.model.HomeRepository
import com.dhananjaytech.messages.model.HomeShortcut
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.figure
import com.dhananjaytech.messages.model.settings.HomeSection
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest

@OptIn(ExperimentalCoroutinesApi::class)
class RealHome(
    private val indexer: Indexer, private val conversations: RealConversations, private val reminders: RealReminders, private val money: RealMoney, private val messages: RealMessages,
    private val mapper: Mapper, private val settings: SettingsRepository, private val clock: AppClock, private val cover: Cover,
) : HomeRepository {

    private data class Layout(val sections: List<HomeSection>, val ticket: Boolean, val minutes: Int?, val balances: Boolean)

    /** Only sections that are switched on are read from the database. */
    override fun content(sim: SimFilter): Flow<List<HomeContent>> = settings.settings
        .map { s -> Layout(s.home.sections.filter { it.on }, s.otp.codeTicket, s.otp.ticketMinutes, s.money.balances) }.distinctUntilChanged()
        .flatMapLatest { layout ->
            val parts = layout.sections.map { section(it, sim, layout) }
            if (parts.isEmpty()) flowOf(emptyList()) else combine(parts) { it.filterNotNull() }
        }.distinctUntilChanged().flowOn(Dispatchers.Default)

    private fun section(s: HomeSection, sim: SimFilter, layout: Layout): Flow<HomeContent?> {
        val n = s.count.coerceAtLeast(1)
        fun coming(vararg kinds: ReminderKind, make: (List<Reminder>) -> HomeContent): Flow<HomeContent?> =
            reminders.reminders().map { list -> list.filter { it.kind in kinds }.on(sim).take(n).ifEmpty { null }?.let(make) }.distinctUntilChanged()
        return when (s.kind) {
            HomeSectionKind.CODE_TICKET -> if (layout.ticket) code(s, sim, layout.minutes) else flowOf(null)
            // What is to pay belongs to Money: while that is locked, Home shows the bill and its day.
            HomeSectionKind.BILLS -> combine(coming(ReminderKind.BILL, ReminderKind.CARD, ReminderKind.INSURANCE) { HomeContent.Bills(s, it) }, cover.money) { bills, locked ->
                if (locked && bills is HomeContent.Bills) bills.copy(items = bills.items.map { it.copy(amount = null, minimumDue = null, detail = (it.detail as? Detail.Bill)?.copy(amount = null, minimumDue = null)) }) else bills
            }
            HomeSectionKind.TRIPS -> coming(ReminderKind.TRAIN, ReminderKind.FLIGHT, ReminderKind.BUS) { HomeContent.Trips(s, it) }
            HomeSectionKind.PARCELS -> coming(ReminderKind.PARCEL) { HomeContent.Parcels(s, it) }
            HomeSectionKind.REMINDERS -> coming(ReminderKind.FILM, ReminderKind.EVENT, ReminderKind.DOCTOR, ReminderKind.CALL_BACK, ReminderKind.OWN) { HomeContent.Reminders(s, it) }
            HomeSectionKind.BALANCES -> if (!layout.balances) flowOf(null) else money.accounts.map { list -> val zone = ZoneId.systemDefault(); val today = Instant.ofEpochMilli(clock.now()).atZone(zone).toLocalDate(); list.filter { a -> (sim == SimFilter.All || (a.simId?.value ?: SimKey.UNKNOWN) == sim.key()) && !a.hidden && !a.closed && a.figure(null, false, today) { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } != null }.take(n).ifEmpty { null }?.let { HomeContent.Balances(s, it) } }
            HomeSectionKind.PINNED -> conversations.top(ConversationFilter(sim = sim, pinned = true), n).map { list -> list.ifEmpty { null }?.let { HomeContent.Pinned(s, it) } }
            HomeSectionKind.UNREAD -> ConversationFilter(sim = sim, unreadOnly = true).let { filter ->
                combine(conversations.top(filter, n), conversations.count(filter)) { list, total -> list.ifEmpty { null }?.let { HomeContent.Unread(s, it, total) } }
            }
            HomeSectionKind.SHORTCUTS -> flowOf(HomeContent.Shortcuts(s, HomeShortcut.entries.take(n)))
        }
    }

    /** Only what surely came on another SIM is left out. The user's own note, and a card whose message is gone or names no SIM, are in every view: a bill must not be missed. */
    private suspend fun List<Reminder>.on(sim: SimFilter): List<Reminder> {
        if (sim == SimFilter.All) return this
        val sims = messages.refs(mapNotNull { it.sourceMessageId }).associate { MessageIds.of(it) to it.sim }
        return filter { r -> (r.sourceMessageId?.let(sims::get) ?: SimKey.UNKNOWN).let { it == sim.key() || it == SimKey.UNKNOWN } }
    }

    private fun code(s: HomeSection, sim: SimFilter, minutes: Int?): Flow<HomeContent?> = flow {
        val again = MutableStateFlow(0)
        emitAll(combine(cover.chats, again) { locked, _ -> locked }.flatMapLatest { locked -> indexer.db.messages().codes(clock.now() - 24 * 3_600_000L, clock.now(), minutes?.let { it * 60_000L }, USUAL, sim.key(), Cover.text(locked)) }.transformLatest { rows ->
            var ended = false
            for (row in rows) {
                val left = ends(row.codeExpiresAt, row.at, minutes) - clock.now()
                if (left <= 0) { ended = true; continue }
                val message = mapper.message(row)
                val otp = message.insight?.detail as? Detail.Otp ?: continue
                emit(HomeContent.Code(s, message, otp, message.insight?.sender?.name ?: row.address))
                // The ticket leaves by itself when the code is too old, and an older one that is still good takes its place.
                delay(left + 200)
                ended = true
            }
            // There can be more than one page of codes: the next ones are asked for with the time of now.
            if (ended && rows.size == CODES) again.value++ else emit(null)
        })
    }.distinctUntilChanged()

    /** Many messages do not say how long the code is good. Ten minutes is the usual time of Indian banks. */
    private fun ends(expiresAt: Long?, at: Long, minutes: Int?) =
        if (minutes == null) expiresAt ?: (at + USUAL) else minOf(expiresAt ?: Long.MAX_VALUE, at + minutes * 60_000L)

    private companion object { const val USUAL = 10 * 60_000L }
}
