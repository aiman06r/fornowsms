package com.dhananjaytech.messages.data.index

import com.dhananjaytech.messages.data.alertsText
import com.dhananjaytech.messages.data.db.MessageDao
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.MoneyDao
import com.dhananjaytech.messages.data.db.MoneyRow
import com.dhananjaytech.messages.data.db.PaymentRow
import com.dhananjaytech.messages.data.db.ReminderDao
import com.dhananjaytech.messages.data.db.ReminderRow
import com.dhananjaytech.messages.data.detailOf
import com.dhananjaytech.messages.data.detailText
import com.dhananjaytech.messages.data.insightOf
import com.dhananjaytech.messages.data.json
import com.dhananjaytech.messages.data.repo.enumOr
import com.dhananjaytech.messages.data.search.SearchText
import com.dhananjaytech.messages.intel.AccountType
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.intel.SmsInsight
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.Repeat
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/**
 * Makes reminders from bills, trips, events and parcels. A reminder is worked out from all messages about it, so the order
 * in which they are read plays no role. [store] each message, then [settle] once, also after many batches. Runs inside the index's transaction.
 */
class ReminderBook(private val dao: ReminderDao, private val messages: MessageDao, private val money: MoneyDao, private val book: MoneyBook, private val clock: AppClock, private val autoPaid: () -> Boolean) {
    private val here get() = ZoneId.of(clock.zone)

    /** Dates without a zone were local to the phone when the ticket was first read. */
    suspend fun zones() = zones(dao.timedElsewhere(clock.zone))

    private fun zones(rows: Collection<ReminderRow>): Map<Long, String> = buildMap {
        for (row in rows) if (row.zone != null && row.zone != clock.zone && !row.allDay) {
            for (by in row.ownMessages()) put(by, row.zone)
        }
    }

    /** The senders with a new message about a parcel. */
    private val parcels = HashSet<String>()
    /** Numbers of couriers whose way ended now: the parcel can be one of another sender, see [endsOf]. */
    private val ended = HashSet<String>()
    /** Bookings (`bookingId`) with a new message, and the time of the oldest one. */
    private val bookings = HashSet<String>()
    private var booked = Long.MAX_VALUE
    /** The senders with a new message about a visit, a table or a show. */
    private val visits = HashSet<String>()
    /** The oldest new message about a bill or a payment. [settle] looks at what is near it. */
    private var bills: Long? = null

    /** [again] = the message was read before, so an old answer about a bill can be wrong now. */
    suspend fun store(row: MessageRow, insight: SmsInsight?, entry: MoneyRow?, again: Boolean = false, zone: String? = null) {
        // Old mail makes no reminder. This also keeps the first import of ten thousand messages quiet. Only a journey or a show is booked months before.
        val old = row.at < oldest()
        if (row.outgoing || old && (row.at < earliest() || insight?.detail !is Detail.Trip && insight?.detail !is Detail.Event)) return
        val part = partOf(row, insight)
        if (!old) if (again || part?.detail is Detail.Bill || (entry != null && (!entry.incoming || insight?.account?.type == AccountType.CREDIT_CARD) && entry.status == Detail.Transaction.Status.DONE.name)) bills = minOf(bills ?: row.at, row.at)
        when (part?.detail) {
            is Detail.Trip, is Detail.Event -> ticket(row, insight!!, part, zone)
            is Detail.Parcel -> { parcels += row.chat; (part.detail as Detail.Parcel).run { if (stage.ended) trackingId?.let { ended += it.uppercase() } } }
            else -> Unit
        }
    }

    /** Messages of these times came out of the bin. A payment closes no bill while it lies there, so [settle] looks at the bills near them again. */
    fun back(times: List<Long>) { times.filter { it >= oldest() }.minOrNull()?.let { bills = minOf(bills ?: it, it) } }

    /** A change failed. What it had settled may be open again, and the lists above are gone. */
    fun lost() { all = true }
    private var all = false

    /** Works out everything that can still change. For the end of a new engine, and when a long read was cut off. */
    suspend fun settleAll() {
        all = false
        val from = oldest()
        parcels += messages.chatsAbout("Parcel", from)
        bills = from
        bookings.clear()
        visits += messages.chatsAbout("Event", earliest())
        settle()
        journeys(null, earliest())
    }

    suspend fun settle() {
        if (all) return settleAll()
        for (numbers in ended.chunked(250)) parcels += dao.parcelSenders(numbers)
        ended.clear()
        val chats = parcels.toList().also { parcels.clear() }
        val since = bills.also { bills = null }
        var ends: List<Part>? = null
        for (chat in chats) parcels(chat) { ends ?: messages.parcelEnds(oldest()).mapNotNull(::partOf).filter { (it.detail as Detail.Parcel).trackingId != null }.also { ends = it } }
        if (bookings.isNotEmpty()) journeys(bookings.toSet().also { bookings.clear() }, if (booked < oldest()) earliest() else oldest())
        booked = Long.MAX_VALUE
        if (since != null) { bills(since - NEAR); payments(since - NEAR) }
        visits.toList().also { visits.clear() }.forEach { visits(it) }
    }

    /** An older message makes no reminder, but for a journey or an event that is still to come. */
    fun oldest() = clock.now() - 120 * DAY
    /** No flight or show is sold longer before. */
    private fun earliest() = clock.now() - 400 * DAY
    private fun Detail.isAhead() = (when (this) { is Detail.Trip -> departsAt; is Detail.Event -> at; else -> null } ?: 0) > clock.now() - DAY

    /** Trips and events say themselves which one they are. One booking can hold several journeys, so these wait for [settle]. */
    private suspend fun ticket(row: MessageRow, insight: SmsInsight, part: Part, zone: String?) {
        val booking = (part.detail as? Detail.Trip)?.let(::bookingId)
        if (booking != null) { bookings += booking; booked = minOf(booked, row.at); return }
        if (row.at < oldest() && !part.detail.isAhead()) return
        (part.detail as? Detail.Event)?.let { visit ->
            visits += row.chat
            if (visit.cancelled || visit.isWithDoctor) return
        }
        val id = factId(row.chat, row.at, insight.sender.name ?: row.address, part.detail, zone?.let(ZoneId::of) ?: here) ?: return
        val old = dao.byId(id)
        write(id, old, (old?.let(::partsOf).orEmpty().filter { it.by != part.by } + part).sortedWith(ORDER))
    }

    /**
     * A cancelled visit takes its reminder along, and so does the old day of a moved one. What the user changed stays, and so does a
     * visit that was booked again after it. As with [parcels] this comes from all messages each time: when an older one arrives, or the
     * cancellation is ignored, a visit that is not off after all is there again.
     */
    private suspend fun visits(chat: String) {
        val ignored = book.fixes().ignored
        val said = messages.about("Event", chat, earliest()).mapNotNull(::partOf).filter { it.by !in ignored }
        val offs = said.mapNotNull { part -> (part.detail as Detail.Event).calledOff?.let { part to it } }
        val rows = dao.events(chat).associateBy { it.id }
        val zones = zones(rows.values)
        val read = said.filter { !(it.detail as Detail.Event).cancelled && (it.at >= oldest() || it.detail.isAhead()) }.groupBy { factId(it.chat, it.at, it.name, it.detail, zones[it.by]?.let(ZoneId::of) ?: here) }
        val doctors = read.filter { (id, parts) -> id != null && parts.any { (it.detail as Detail.Event).isWithDoctor } }
        // The second visit of a day has "@" and its first message behind the id. All is sorted once: a clinic can have written for years.
        fun doctorOf(id: String) = id.takeIf { it in doctors } ?: id.substringBeforeLast('@').takeIf { it in doctors }
        val ofDoctor = rows.values.groupBy { doctorOf(it.id) }
        val others = (rows.keys + read.keys.filterNotNull()).filter { doctorOf(it) == null }
        val messages = said.mapTo(HashSet()) { it.by }
        val offOn = said.filter { it.detail.let { d -> d is Detail.Event && d.cancelled && d.at != null } }.groupBy { day((it.detail as Detail.Event).at!!, here) }
        val known = doctors.flatMap { (id, parts) -> visits(id!!, ofDoctor[id].orEmpty(), parts, messages, offOn[day((parts.first().detail as Detail.Event).at!!, here)].orEmpty()) } + others.mapNotNull { id ->
            val row = rows[id]
            val parts = row?.let(::partsOf)?.ifEmpty { null } ?: read[id].orEmpty().sortedWith(ORDER)
            ((row?.let { detailOf(it.detail) } ?: parts.ifEmpty { null }?.let { factsOf(it, here) }) as? Detail.Event)?.takeIf { it.at != null }?.let { Visit(id, row, parts, it, day(it.at!!, here)) }
        }
        val days = known.groupBy { it.day }
        for (visit in known) {
            if (visit.row?.touched == true) { if (visit.isNew) write(visit.id, visit.row, visit.parts); continue }
            val newest = visit.parts.booked()?.at ?: 0
            // A visit that was booked after the cancellation cannot be the one that it means, and none of the others that it could mean.
            val off = offs.any { (told, off) -> newest <= told.at && visit.parts.none { it.by == told.by } && isCalledOff(off, visit.of, here) { days.getValue(visit.day).filter { it !== visit && (it.parts.firstOrNull()?.at ?: 0) <= told.at }.map { it.of } } }
            if (off) { if (visit.row != null) dao.remove(visit.id) } else if (visit.isNew) write(visit.id, visit.row, visit.parts)
        }
    }

    /** [isNew] = its reminder is not there, or does not know all [parts]. */
    private class Visit(val id: String, val row: ReminderRow?, val parts: List<Part>, val of: Detail.Event, val day: String, val isNew: Boolean = row == null)

    /** The visits to one doctor on one day. [id] = the one of the first of them, [said] = all messages of the sender about visits, [off] = the cancellations of that day. */
    private suspend fun visits(id: String, rows: List<ReminderRow>, read: List<Part>, said: Set<Long>, off: List<Part>): List<Visit> {
        val pile = Pile(rows, read)
        val now = read.mapTo(HashSet()) { it.by }
        // Until 0.3.4 two times of a day were one reminder. What the user changed in it stays with the visit that it showed.
        val apart = pile.mine.map { g -> g to unmixed(g, off, now, here) }
        val groups = groupVisits(apart.map { it.second }, pile.free.filter { it.by in now || it.by !in said } + apart.flatMap { (all, own) -> all.parts - own.parts.toSet() }, off, here)
        // A visit keeps its reminder. One from a backup can have only the name of its message, or only its time when that message was deleted.
        val before = pile.others.toMutableMap()
        val bare = rows.filterTo(ArrayList()) { partsOf(it).isEmpty() }
        val old = groups.associateWith { g ->
            g.row ?: before.entries.firstOrNull { (_, parts) -> parts.any { part -> g.parts.any { it.by == part.by } } }?.key?.also { before -= it }
                ?: bare.firstOrNull { row -> g.parts.any { it.by == row.sourceFingerprint } || row.sourceFingerprint == null && row.at == (factsOf(g.parts, here) as Detail.Event).at }?.also { bare -= it }
        }
        before.keys.forEach { dao.remove(it.id) }
        var free = old.values.none { it?.id == id } && bare.none { it.id == id }
        return groups.map { g ->
            val row = old[g]
            val facts = factsOf(g.parts, here) as Detail.Event
            val parts = g.parts.map { it.late(row?.touched == true && it.by !in pile.kept) }
            Visit(row?.id ?: if (free) id.also { free = false } else "$id@${g.parts.first().by}", row, parts, facts, day(facts.at!!, here), row == null || row.parts != partsText(parts))
        }
    }

    /** The [bookings], or all of them, from the messages since then and from what their reminders know. */
    private suspend fun journeys(bookings: Set<String>?, since: Long) {
        val read = messages.about("Trip", null, since).mapNotNull(::partOf).groupBy { bookingId(it.detail as Detail.Trip) }
        val keys = bookings ?: read.keys.filterNotNull()
        // A colon in a reference can make two booking prefixes overlap. Keep their original order of reads and writes.
        val bulk = if (keys.size < 2 || keys.any { it.count { c -> c == ':' } != 2 }) null else
            dao.journeys().groupBy { it.id.split(':', limit = 4).take(3).joinToString(":") }
        for (booking in keys) journeys(booking, read[booking].orEmpty(), if (bulk == null) dao.journeys(booking) else bulk[booking].orEmpty())
    }

    /** The journeys of one booking: the way there, the way back, another plane. As with [parcels] only what the user touched is taken from before. */
    private suspend fun journeys(booking: String, read: List<Part>, stored: List<ReminderRow>) {
        val now = read.associateBy { it.by }
        val rows = stored.map { row -> Group(row, partsOf(row).filter { it.detail is Detail.Trip }.mapTo(ArrayList()) { now[it.by] ?: it }.apply { sortWith(ORDER) }) }
        // One from a backup has the user's values, and its messages are still to come.
        val (mine, others) = rows.partition { it.row!!.touched || it.parts.isEmpty() }
        val before = others.associateTo(HashMap()) { it.row!!.id to it.row }
        // What was here when its day passed stays, however old its messages are now.
        val past = others.filter { (it.row!!.at ?: 0) <= clock.now() - DAY }.flatMapTo(HashSet()) { g -> g.parts.map { it.by } }
        var main = mine.none { it.row!!.id == booking }
        for (g in groupJourneys(mine.sortedBy { it.row!!.id }, (rows.flatMap { it.parts } + read).associateBy { it.by }.values, here, book.fixes().ignored)) {
            if (g.row != null) { if (g.parts.isNotEmpty()) write(g.row.id, g.row, g.parts); continue }
            if (g.parts.none { it.at >= oldest() || it.by in past } && !factsOf(g.parts, here).isAhead()) continue
            var id = if (main) booking else "$booking:${g.parts.first().by}"
            main = false
            if (mine.any { it.row!!.id == id }) id += ":2"
            write(id, before.remove(id), g.parts)
        }
        before.keys.forEach { dao.remove(it) }
    }

    // ---- Parcels and bills: which messages belong together

    /** The user changed, closed or removed it: its messages stay with it. */
    private val ReminderRow.touched get() = edited || doneByUser || deleted || snoozedUntil != null || repeat != Repeat.NONE.name || id.startsWith("own:")

    /** Reminders and messages of one kind: what the user touched [mine], the other reminders, and the messages that are in none of [mine]. */
    private inner class Pile(rows: List<ReminderRow>, read: List<Part>) {
        private val now = read.associateBy { it.by }
        private val stored = rows.associateWith { row -> partsOf(row).map { now[it.by]?.late(it.late) ?: it }.sortedWith(ORDER) }.filterValues { it.isNotEmpty() }
        val mine = stored.filterKeys { it.touched }.map { (row, parts) -> Group(row, parts.filterNotTo(ArrayList()) { it.late }.ifEmpty { parts.toMutableList() }) }.sortedBy { it.row!!.id }
        val kept = mine.flatMapTo(HashSet()) { g -> g.parts.map { it.by } }
        val others = stored.filterKeys { !it.touched }
        val free = (stored.values.flatten() + read).associateBy { it.by }.values.filter { it.by !in kept }.map { it.late(false) }

        /** Keep a bill when its SMS went away, but drop the old reading of a present SMS that is no longer a bill. */
        suspend fun currentBills(from: Long): List<Part> {
            val missing = free.filter { it.at >= from && it.by !in now }.map { it.by }
            if (missing.isEmpty()) return free
            val changed = missing.chunked(500).flatMap { messages.places(it) }.mapTo(HashSet()) { it.fingerprint }
            return free.filterNot { it.by in changed }
        }
    }

    /**
     * The parcels of one sender, from all its messages about parcels. Only what the user touched is taken from before; all
     * else, the ids too, comes from the messages alone. So the same messages give the same parcels, whatever was read first.
     */
    private suspend fun parcels(chat: String, ends: suspend () -> List<Part>) {
        val rows = dao.parcels(chat, oldest() - NEAR)
        val read = messages.about("Parcel", chat, oldest()).mapNotNull(::partOf)
        val pile = Pile(rows, read + endsOf(read + rows.flatMap(::partsOf).filter { it.chat == chat && it.detail is Detail.Parcel }, chat, ends))
        val before = pile.others.keys.associateByTo(HashMap()) { it.id }
        for (g in groupParcels(pile.mine, pile.free, here, book.fixes().ignored)) {
            if (g.row != null) { write(g.row.id, g.row, g.parts.map { it.late(it.by !in pile.kept) }, of = chat); continue }
            // No other message was before the first one, so a parcel keeps its id when the next ones come.
            val own = "parcel:$chat:" + g.parts.first().by
            // One that the user changed on another phone can come from a backup with this id, but without its messages.
            val id = if (own !in before && dao.byId(own) != null) "$own:2" else own
            write(id, before.remove(id), g.parts, of = chat)
        }
        before.keys.forEach { dao.remove(it) }
    }

    /**
     * The shop writes "sent", and "delivered" comes from the courier. That ends the shop's parcel with exactly the same number, when the
     * courier is the one that the shop named, or when nobody names another one and the number is too long to be there twice by chance.
     * It says only that the way ended: everything else about the parcel comes from the shop.
     */
    private suspend fun endsOf(own: List<Part>, chat: String, ends: suspend () -> List<Part>): List<Part> {
        val couriers = HashMap<String, HashSet<String>>()
        for (part in own) (part.detail as Detail.Parcel).run { trackingId?.let { couriers.getOrPut(it.uppercase()) { HashSet() } += listOfNotNull(courier) } }
        if (couriers.isEmpty()) return emptyList()
        return ends().filter { it.chat != chat }.mapNotNull { end ->
            val said = end.detail as Detail.Parcel
            val number = said.trackingId!!.uppercase()
            val named = couriers[number] ?: return@mapNotNull null
            val agrees = named.any { sameName(it, said.courier) || sameName(it, end.name) }
            if (!agrees && (number.length < UNIQUE || named.isNotEmpty() && said.courier != null)) return@mapNotNull null
            Part(end.at, end.by, end.kind, end.chat, end.name, Detail.Parcel(null, null, said.trackingId, said.stage, null, null).json())
        }
    }

    /** What lies in the bin still tells which message is about which bill: to tidy up is not to say that it was wrong. */
    private suspend fun billMessages(since: Long, binned: Boolean = true) = messages.about("Bill", null, maxOf(since, oldest())).filter { binned || !it.binned }.mapNotNull(::partOf)

    /** Puts messages and bills together again. A reminder keeps its id as long as it has one of its messages. */
    private suspend fun bills(since: Long) {
        val read = billMessages(since).filter { (it.detail as Detail.Bill).run { !paid && (dueAt != null || amount != null) } }
        val pile = Pile(dao.billsSince(since).filter { !it.isRound }, read)
        val others = pile.others
        val groups = groupBills(pile.mine, pile.currentBills(maxOf(since, oldest())), here, book.fixes().ignored) { part, from, until ->
            (part.detail as Detail.Bill).run { money.paid(amount!!.minor, amount!!.currency, from, until) }
        }

        val rowOf = HashMap<Group, ReminderRow>()
        groups.forEach { g -> g.row?.let { rowOf[g] = it } }
        val placeOf = HashMap<Long, MutableList<Int>>()
        groups.forEachIndexed { i, g -> g.parts.forEach { placeOf.getOrPut(it.by) { ArrayList(1) } += i } }
        for ((row, parts) in others.entries.sortedWith(compareBy({ it.key.createdAt }, { it.key.id }))) {
            // The free group with the most of its messages; of two, the first.
            val home = parts.mapTo(HashSet()) { it.by }.flatMap { placeOf[it].orEmpty() }.filter { groups[it] !in rowOf }
                .groupingBy { it }.eachCount().entries.minWithOrNull(compareBy({ -it.value }, { it.key }))?.let { groups[it.key] }
            if (home != null) rowOf[home] = row else dao.remove(row.id)
        }
        for (g in groups) {
            val old = rowOf[g]
            if (old != null) { write(old.id, old, g.parts); continue }
            val facts = factsOf(g.parts, here)
            val round = (facts as? Detail.Bill)?.takeIf { g.parts.none { it.by in book.fixes().ignored } }?.let { roundFor(g.parts.last().chat, it.accountEnding, it.dueAt ?: g.parts.first().at) }
            var id = factId(g.parts.last().chat, g.parts.first().at, g.parts.last().name, facts, here)!!
            // Another bill of that month without a date.
            if (dao.byId(id) != null) id += ":" + g.parts.first().by
            write(id, null, g.parts, round)
            if (round != null) dao.remove(round.id)
        }
    }

    // ---- The next round of a bill that the user repeats

    private suspend fun roundFor(chat: String, ending: String?, due: Long): ReminderRow? =
        dao.billsBetween(chat, due - ROUND, due + ROUND).filter { it.isRound && it.ending == ending }.minByOrNull { abs(it.at!! - due) }

    /** The next bill has another amount, so the next round has none until the bill comes. Null when it is here already. */
    class Next(val row: ReminderRow, /** The bill that was here before it got the repeat. */ val was: ReminderRow?)

    /** What to store when this reminder is done and repeats [at] a later time. */
    suspend fun next(done: ReminderRow, at: Long): Next? {
        val row = round(done, at, here)
        val real = if (done.id.startsWith("bill:")) billOf(done, at) else null
        if (real != null) return Next(real.copy(repeat = done.repeat, edited = true), real).takeIf { real.repeat == Repeat.NONE.name }
        return Next(row, null).takeIf { dao.byId(row.id) == null }
    }

    /** The round that [next] made, as long as nobody changed, snoozed or finished it and its bill did not come. It is worked out where it was made: a day begins at another moment elsewhere. */
    suspend fun untouched(done: ReminderRow): ReminderRow? = dao.startingWith(done.id.substringBefore("#") + "#").firstOrNull { row ->
        val there = row.zone?.let(ZoneId::of) ?: here
        done.after(there)?.let { row == round(done, it, there).copy(createdAt = row.createdAt) } == true
    }

    private fun round(done: ReminderRow, at: Long, zone: ZoneId): ReminderRow {
        val row = done.copy(
            id = done.id.substringBefore("#") + "#" + day(at, zone), at = at, snoozedUntil = null, sourceFingerprint = null, paidByFingerprint = null, done = false, doneAt = null, doneByUser = false,
            createdAt = clock.now(), maybePaidBy = null, zone = zone.id, parts = null,
        )
        if (!done.id.startsWith("bill:")) return row
        val bill = (detailOf(done.detail) as? Detail.Bill)?.copy(amount = null, minimumDue = null, dueAt = at, paid = false)
        return row.copy(amount = null, minimumDue = null, detail = detailText(bill))
    }

    /** The bill that already came for the round at that time. */
    private suspend fun billOf(row: ReminderRow, at: Long): ReminderRow? =
        dao.billsBetween(row.senderKey.orEmpty(), at - ROUND, at + ROUND).firstOrNull { it.id != row.id && !it.isRound && it.ending == row.ending }

    /** The bill that took the place of this round, also when it is paid already. */
    suspend fun billOf(round: String, chat: String, ending: String?, at: Long): ReminderRow? =
        dao.billsSince(at - NEAR).filter { it.senderKey == chat && it.ending == ending && !it.isRound && !it.deleted && it.id != round.substringBefore('#') && it.at != null && abs(it.at - at) <= ROUND }.minByOrNull { abs(it.at!! - at) }

    /** A round from a backup. When its bill is here already, that one takes the repeat. */
    suspend fun putRound(round: ReminderRow) {
        val real = round.at?.let { billOf(round, it) } ?: return dao.put(round)
        if (real.repeat == Repeat.NONE.name) dao.put(real.copy(repeat = round.repeat, edited = true, snoozedUntil = real.snoozedUntil ?: round.snoozedUntil.takeIf { !real.done && !real.doneByUser }))
    }

    // ---- Which payment paid which bill

    /** A bill while the payments go by, oldest first. */
    private class Open(val row: ReminderRow, val parts: List<Part>) {
        /** Before that nobody knew this bill. */
        val from = parts.firstOrNull()?.at ?: minOf(row.createdAt, row.sourceAt.takeIf { it > 0 } ?: Long.MAX_VALUE)
        /** Less than one billing period after its day: a later payment is for the next bill. */
        val until = (row.at ?: maxOf(row.sourceAt, from)) + 20 * DAY
        /** The number of its card or account, the same for all bills of one card: see [cardNumbers]. */
        var ending = row.ending
        var paidBy: Long? = null
        var paidAt: Long? = null
        var maybe: Long? = null
        /** What was paid of a card's bill before the whole sum, for example the minimum: the message and its payment. */
        val some = HashMap<Long, Some>()
        /** After a part of it the rest is enough. */
        fun isWhole(paid: Long): Boolean = paid == row.amount || some.isNotEmpty() && paid <= row.amount!! && paid >= row.amount - some.values.sumOf { it.sum }
    }

    private class Some(val sum: Long, val at: Long, var reference: String?)

    /** A message that says "paid": of a bank or wallet ([payment]), or of the biller itself ([thanks]). The first message of a payment takes the [payment] of the next one. */
    private class Paid(val at: Long, val by: Long, val chat: String, val sum: Money?, val to: String?, var payment: PaymentRow?, val thanks: Part?, val reference: String? = null) {
        constructor(p: PaymentRow) : this(p.at, p.fingerprint, p.chat, Money(p.amount, p.currency), p.counterparty, p, null)
        constructor(p: Part, reference: String? = null) : this(p.at, p.by, p.chat, p.detail.let { it as Detail.Bill }.amount, p.detail.let { it as Detail.Bill }.biller ?: p.name, null, p, reference)
        val number get() = (thanks?.detail as? Detail.Bill)?.accountEnding
        /** Those who wrote about this payment. */
        val told = hashSetOf(chat)
        /** The bill for which it looked like a part that was told twice. */
        var again: Open? = null
    }

    /**
     * Goes through the payments since then, oldest first, as if they came one by one. A link stays as it is when the user
     * said "paid" or "not paid", and when its payment is no longer on the phone or lies in the bin.
     */
    private suspend fun payments(since: Long) {
        if (!autoPaid()) return
        val near = dao.billsNotAnswered().filter { !it.isRound }.map { Open(it, partsOf(it)) }.filter { it.until >= since }
        if (near.isEmpty()) return
        val here = near.mapNotNull { it.row.paidByFingerprint }.chunked(500).flatMapTo(HashSet()) { messages.notBinned(it) }
        // The older bill first.
        val open = near.filter { it.row.paidByFingerprint?.let(here::contains) ?: !it.row.done }.sortedWith(compareBy({ it.row.at ?: it.from }, { it.row.id }))
        val ours = open.mapTo(HashSet()) { it.row.id }
        val used = dao.links().filter { it.id !in ours }.mapTo(HashSet()) { it.paidByFingerprint }
        val from = (open.minOfOrNull { it.from } ?: return) - ECHO
        val numbers = cardNumbers(open)
        for (bill in open) numbers[bill.row.senderKey.orEmpty() to bill.row.ending.orEmpty()]?.let { bill.ending = it }
        val cards = cardReceipts(numbers, from)
        val told = cards.mapTo(HashSet()) { it.by }
        val said = money.payments(from).filter { it.fingerprint !in told }.map { Paid(it) } + cards +
            billMessages(from, binned = false).filter { (it.detail as Detail.Bill).paid && it.by !in book.fixes().ignored }.map { Paid(it.named(numbers)) }
        val first = HashMap<Money, ArrayDeque<Paid>>()
        val tellers = said.mapNotNull { it.payment }.groupBy({ it.one }, { it.fingerprint })
        for (p in said.sortedWith(compareBy({ it.at }, { it.by }))) {
            // The bank, the wallet and the biller each write about one payment. It must not pay two bills.
            val candidates = p.sum?.let { first.getOrPut(it) { ArrayDeque() } }
            if (candidates != null) while (candidates.isNotEmpty() && p.at - candidates.first().at > ECHO) candidates.removeFirst()
            val same = candidates?.firstOrNull { p.chat !in it.told && sameName(it.to, p.to) && !twoPayments(it.payment, p.payment) }
            val payment = p.payment
            if (same != null) { same.told += p.chat; if (same.payment == null && payment != null) { same.payment = payment; open.forEach { bill -> bill.some[same.by]?.let { it.reference = it.reference ?: paymentNumber(payment.reference) } }
                // Its own number can show now that it was another part.
                if (paymentNumber(payment.reference) != null) same.again?.takeIf { it.paidBy == null }?.take(payment.amount, p.at, same.by, payment.reference)
            } } else candidates?.addLast(p)
            if (p.by in used) continue
            if (p.thanks != null && (same == null || p.number != null)) p.again = received(p.thanks, open, same?.by, p.reference)
            if (payment != null && same == null && tellers.getValue(payment.one).none { by -> by in used || open.any { it.paidBy == by || by in it.some } }) payBill(payment, open)
        }
        for (bill in open) {
            val old = bill.row
            if (bill.paidBy == old.paidByFingerprint && (bill.paidBy != null || bill.maybe == old.maybePaidBy)) continue
            // The payment was not for this bill after all. Then its next round goes too, unless the user changed that one.
            if (bill.paidBy == null && old.done && old.after(this.here) != null) untouched(old)?.let { dao.remove(it.id) }
            dao.put(old.copy(done = bill.paidBy != null, doneAt = bill.paidAt, paidByFingerprint = bill.paidBy, maybePaidBy = bill.maybe.takeIf { bill.paidBy == null }, snoozedUntil = old.snoozedUntil.takeIf { bill.paidBy == null }))
            if (bill.paidBy != null && !old.done) old.after(this.here)?.let { next(old, it) }?.let { dao.put(it.row) }
        }
    }

    /** The cards of these [bills] in each number that the bank writes, "XX4321" and "XX321", and the one number that stands for the card. */
    private suspend fun cardNumbers(bills: List<Open>): Map<Pair<String, String>, String> {
        val cards = bills.filter { it.row.kind == ReminderKind.CARD.name && it.row.ending != null && it.row.senderKey != null }.mapTo(LinkedHashSet()) { it.row.senderKey!! to it.row.ending!! }
        if (cards.isEmpty()) return emptyMap()
        val accounts = AccountFacts.groups(money.accountsNow())
        return buildMap {
            for (card in cards) {
                val (chat, ending) = card
                val account = accounts.firstOrNull { g -> g.rows.any { it.id == "$chat:$ending" } }
                val one = account?.main?.ending ?: ending
                account?.rows?.forEach { if (it.ending != null && it.id.substringBeforeLast(':') == chat) put(chat to it.ending, one) }
                put(card, one)
            }
        }
    }

    /** With the number that stands for the card. */
    private fun Part.named(numbers: Map<Pair<String, String>, String>): Part {
        val bill = detail as Detail.Bill
        val ending = numbers[chat to (bill.accountEnding ?: return this)] ?: return this
        return if (ending == bill.accountEnding) this else Part(at, by, kind, chat, name, bill.copy(accountEnding = ending).json())
    }

    /** "Payment of Rs 5,000 credited to your Credit Card XX4321", from the bank of the card: the thanks for its bill. Money counts it in the same way. */
    private suspend fun cardReceipts(numbers: Map<Pair<String, String>, String>, since: Long): List<Paid> = numbers.flatMap { (card, ending) ->
        val (chat, written) = card
        (money.accountMessagesSince(chat, written, since) + money.messagesOf("$chat:$written", since)).distinctBy { it.row }.filter { !it.binned }.mapNotNull { m ->
            val paid = book.paidOnCard(m, chat, written) ?: return@mapNotNull null
            Paid(Part(m.at, m.fingerprint, ReminderKind.CARD, chat, insightOf(m.insight)?.sender?.name ?: m.address, Detail.Bill(null, Money(paid.amount, paid.currency), null, null, ending, "bills", paid = true).json()), paid.reference)
        }
    }

    /** Two banks with two numbers of a payment. A shop or an app can give another number to what the bank wrote about. */
    private fun twoPayments(one: PaymentRow?, other: PaymentRow?): Boolean {
        val number = paymentNumber(one?.reference) ?: return false
        val otherNumber = paymentNumber(other?.reference) ?: return false
        return number != otherNumber && one!!.one != other!!.one && one.byBank == other.byBank
    }

    private fun Open.pay(at: Long, by: Long) { paidAt = at; paidBy = by }

    /** This payment is for this bill. A part of the sum leaves it open, with its whole amount, and the page asks. A part that is told twice is paid once, as in Money: `MoneyBook.paid`; then this is false. */
    private fun Open.take(paid: Long, at: Long, by: Long, reference: String?): Boolean {
        val number = paymentNumber(reference)
        val again = paid != row.amount && some.values.any { it.sum == paid && if (it.reference != null && number != null) it.reference == number else at - it.at < DAY }
        if (again) return false
        if (isWhole(paid)) pay(at, by) else { some[by] = Some(paid, at, number); maybe = by }
        return true
    }

    /** It fits several bills equally well, or not surely: the page asks. Two payments ask about two bills. */
    private fun ask(bills: List<Open>, by: Long) { (bills.firstOrNull { it.maybe == null } ?: bills.firstOrNull())?.maybe = by }

    /**
     * "Thank you, your payment is received", written by the biller itself. It closes the one bill whose card or account is
     * the same and whose amount fits. [same] = the message of the bank about this payment, when that came first. Gives back the bill for which it only seems to be told again.
     */
    private fun received(p: Part, bills: List<Open>, same: Long?, reference: String?): Open? {
        val d = p.detail as Detail.Bill
        val sum = d.amount
        // The bank wrote about this part of the sum before.
        if (same != null && bills.any { same in it.some }) return null
        val open = bills.filter { b -> b.paidBy == null && (sum == null || b.row.amount == null || b.row.currency == sum.currency) && (b.row.senderKey == p.chat || b.parts.any { it.chat == p.chat }) && b.from <= p.at && b.until >= p.at && (d.accountEnding == null || b.ending == null || b.ending == d.accountEnding) }
        val fits = open.filter { enough(sum?.minor, it) }
        // The number decides before any date.
        val named = if (d.accountEnding == null) fits else fits.filter { it.ending == d.accountEnding }
        val one = named.singleOrNull()?.takeIf { it.ending == d.accountEnding }
        if (one != null) {
            if (same != null) bills.filter { it.maybe == same }.forEach { it.maybe = null }
            if (!one.take(sum!!.minor, p.at, p.by, reference)) return one
        } else if (same == null) ask(named.ifEmpty { fits }.ifEmpty { open.filter { sum == null || it.row.amount == null } }, p.by)
        return null
    }

    /** Closes the one bill that fits. When several do, the number of the account or customer in the message decides. The account that paid, the number of the payment, sums and dates say nothing about the bill. */
    private suspend fun payBill(p: PaymentRow, bills: List<Open>) {
        val fits = bills.filter { it.paidBy == null }.map { it to fit(p, it) }
        val sure = fits.filter { it.second == Fit.SURE }.map { it.first }
        val named = if (sure.size < 2) sure else {
            val words = messages.byFingerprint(p.fingerprint).firstOrNull()?.let { SearchText.words(it.body.replace(NO_NUMBER, " ")) }.orEmpty().mapTo(ArrayList()) { it.text }
            p.reference?.let { number -> words.removeAll { it.equals(number, ignoreCase = true) } }
            p.ending?.let { own -> words.indexOfFirst { it.endsWith(own) }.takeIf { it >= 0 }?.let(words::removeAt) }
            sure.filter { bill -> bill.row.ending?.let { number -> words.any { it.endsWith(number) } } == true }
        }
        val one = named.singleOrNull()
        if (one != null) one.take(p.amount, p.at, p.fingerprint, p.reference) else ask(named.ifEmpty { sure }.ifEmpty { fits.filter { it.second == Fit.LIKELY }.map { it.first } }, p.fingerprint)
    }

    private enum class Fit { SURE, LIKELY, NO }

    /** A wrong "paid" is worse than a missed one: without the biller's name the same amount is only a question. */
    private fun fit(p: PaymentRow, bill: Open): Fit {
        val row = bill.row
        if (row.currency != p.currency || p.at < bill.from || p.at > bill.until || p.fingerprint == row.sourceFingerprint || bill.parts.any { it.by == p.fingerprint }) return Fit.NO
        return when {
            enough(p.amount, bill) && sameName(p.counterparty, (detailOf(row.detail) as? Detail.Bill)?.biller ?: row.title) -> Fit.SURE
            p.amount == row.amount -> Fit.LIKELY
            else -> Fit.NO
        }
    }

    /** The whole sum or what is left of it, or for a card anything from the minimum due on. */
    private fun enough(paid: Long?, bill: Open): Boolean {
        val whole = bill.row.amount
        if (paid == null || whole == null) return false
        return bill.isWhole(paid) || (bill.row.minimumDue != null && paid in bill.row.minimumDue..whole)
    }

    /** Every word of the shorter name is in the longer one: "Airtel" and "Airtel Postpaid", but not "HDFC Bank" and "ICICI Bank". */
    private fun sameName(one: String?, other: String?): Boolean {
        fun words(name: String?) = SearchText.words(name.orEmpty()).map { it.text }.filter { it.length > 2 && it !in COMMON }
        val (few, many) = listOf(words(one), words(other)).sortedBy { it.size }
        return few.isNotEmpty() && few.all { a -> many.any { b -> a == b || (a.length > 4 && b.startsWith(a)) || (b.length > 4 && a.startsWith(b)) } }
    }

    // ---- The reminder itself

    /** One reminder from all messages about it. Keeps what the user changed. [round] = the empty next round of this bill, with the user's name, repeat and alerts. [of] = the reminder belongs to this chat, also when another one wrote last. */
    private suspend fun write(id: String, old: ReminderRow?, parts: List<Part>, round: ReminderRow? = null, of: String? = null) {
        val ownParts = parts.forIgnore()
        val ignored = book.fixes().ignored
        val gone = ownParts.any { (of == null || it.chat == of) && it.by in ignored }
        // What comes later about something ignored is ignored too, also for the next engine and in a backup. A parcel message can still turn out to be about another one.
        if (gone) {
            val more = ownParts.filter { it.detail !is Detail.Parcel && it.by !in ignored }.map { it.by }
            book.ignore(more)
            // A new statement has already set the account's figures before it finds its ignored bill.
            if (more.isNotEmpty() && parts.first().detail is Detail.Bill) book.recount(more.chunked(500).flatMap { messages.byFingerprints(it) })
        }
        if (old?.deleted == true) { partsText(parts).let { if (it != old.parts) dao.put(old.copy(parts = it)) }; return }
        val zone = old?.zone?.let(ZoneId::of) ?: here
        val facts = factsOf(parts, zone)
        val same = old != null && !old.allDay && (facts is Detail.Trip || facts is Detail.Event) && parts.last().by == old.sourceFingerprint
        val face = faceOf(facts, if (same) zone else here)!!
        // What the messages said until now. The facts of the row can have a correction of the user in them.
        val before = old?.let(::partsOf).orEmpty()
        val was = faceOf(if (before.isEmpty()) detailOf(old?.detail ?: round?.detail) else factsOf(before, zone), zone)
        // In an edited reminder only the values that the user really changed stay.
        val own = old?.takeIf { it.edited } ?: round?.takeIf { it.edited }
        fun <T> value(new: T, mine: (ReminderRow) -> T, theirs: (Face) -> T): T = if (own != null && (was == null || mine(own) != theirs(was))) mine(own) else new
        fun List<Part>.newest() = lastOrNull { of == null || it.chat == of } ?: lastOrNull()
        val last = parts.newest()!!
        val sender = last.name
        val base = old ?: round
        // The due day of the empty round was only a guess, so it never counts as chosen by the user.
        val at = if (round != null) face.at to face.allDay else value(face.at to face.allDay, { it.at to it.allDay }, { it.at to it.allDay })
        val kind = kindOf(parts)
        val end = parts.firstOrNull { (it.detail as? Detail.Parcel)?.stage?.ended == true }
        val next = ReminderRow(
            id = id, kind = if (own != null && before.isNotEmpty() && own.kind != kindOf(before).name) own.kind else kind.name,
            title = value(face.title ?: sender, { it.title }, { it.title ?: before.newest()?.name ?: sender }),
            at = at.first, allDay = at.second, zone = if (old != null && (at.first == old.at || same && !at.second)) old.zone else clock.zone,
            amount = if (round != null) face.amount?.minor else value(face.amount?.minor, { it.amount }, { it.amount?.minor }),
            currency = own?.currency ?: (face.amount ?: face.minimumDue)?.currency ?: old?.currency,
            minimumDue = if (round != null) face.minimumDue?.minor else value(face.minimumDue?.minor, { it.minimumDue }, { it.minimumDue?.minor }),
            note = value(face.note, { it.note }, { it.note }), repeat = base?.repeat ?: Repeat.NONE.name, alerts = base?.alerts ?: alertsText(alertsFor(facts)), snoozedUntil = base?.snoozedUntil,
            done = if (facts is Detail.Parcel && old?.doneByUser != true) end != null else old?.done == true, doneAt = if (facts is Detail.Parcel && old?.doneByUser != true) end?.at else old?.doneAt, doneByUser = old?.doneByUser == true,
            sourceFingerprint = last.by, paidByFingerprint = old?.paidByFingerprint, maybePaidBy = old?.maybePaidBy,
            detail = detailText(facts), edited = own != null, senderKey = last.chat, ending = (facts as? Detail.Bill)?.accountEnding,
            sourceAt = last.at, createdAt = if (facts is Detail.Parcel || facts is Detail.Trip) parts.first().at else minOf(parts.first().at, old?.createdAt ?: Long.MAX_VALUE), parts = partsText(parts), deleted = gone,
        )
        if (next != old) dao.put(next)
    }

    private fun alertsFor(facts: Detail) = when (facts) { is Detail.Bill -> BILL_ALERTS; is Detail.Trip -> TRIP_ALERTS; is Detail.Event -> EVENT_ALERTS; else -> emptyList() }

    companion object {
        private const val DAY = 86_400_000L
        /** Longer than a billing period, a parcel and the time to pay: what lies further away has nothing to do with a new message. */
        private const val NEAR = 60 * DAY
        /** The bank and the biller write about the same payment within this time. */
        private const val ECHO = 3 * DAY
        /** A courier's number of this length is not there twice by chance: the short ones of Indian couriers have 9 signs. */
        private const val UNIQUE = 9
        /** A bill this near to an empty round is that round. */
        private const val ROUND = 15 * DAY
        /** Sums, dates and the number to call: their digits are no number of a customer. */
        private val NO_NUMBER = Regex("""(?:\brs\b\.?|\binr\b|₹) ?\d[\d,]*(?:\.\d+)?|\b\d[\d,]*(?:\.\d+)? ?(?:rs\b|inr\b|rupees\b|/-)|\b\d{4}[-/.]\d{1,2}[-/.]\d{1,2}(?!\d)|\b\d{1,2}[-/. ]?(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*[-/., ]{0,2}\d{2,4}\b|\b\d{1,2}[-/. ](?:\d{1,2}|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*)[-/., ]{1,2}\d{2,4}\b|\b(?:call|dial|sms to|helpline)\b[^\d.!?\n]{0,12}[\d -]{6,}""", RegexOption.IGNORE_CASE)
        /** Words that many billers have in their names. */
        private val COMMON = setOf("bank", "card", "credit", "debit", "bill", "bills", "payment", "payments", "pay", "ltd", "limited", "pvt", "private", "india", "the", "and", "services", "service", "company", "upi", "account")
        private fun automatic(days: Int, hour: Int) = ReminderAlert(days, hour * 60, automatic = true)
        val BILL_ALERTS = listOf(automatic(2, 9), automatic(0, 9))
        val TRIP_ALERTS = listOf(automatic(1, 18), automatic(0, 7))
        val EVENT_ALERTS = listOf(automatic(1, 18), automatic(0, 9))
    }
}

/** The next round of a bill, made before the bill itself came: "#" and no amount. */
internal val ReminderRow.isRound: Boolean get() = id.startsWith("bill:") && '#' in id && sourceFingerprint == null && amount == null

/** The next time of a reminder that repeats. */
internal fun ReminderRow.after(zone: ZoneId): Long? {
    val t = Instant.ofEpochMilli(localAt(zone) ?: return null).atZone(zone)
    return when (enumOr(repeat, Repeat.NONE)) {
        Repeat.NONE -> null
        Repeat.DAILY -> t.plusDays(1)
        Repeat.WEEKLY -> t.plusWeeks(1)
        Repeat.EVERY_28_DAYS -> t.plusDays(28)
        Repeat.MONTHLY -> t.plusMonths(1)
        Repeat.EVERY_84_DAYS -> t.plusDays(84)
        Repeat.YEARLY -> t.plusYears(1)
    }?.toInstant()?.toEpochMilli()
}

/** "28 December" is 28 December everywhere, but a train leaves at one moment. */
internal fun ReminderRow.localAt(here: ZoneId): Long? {
    val made = zone?.let(ZoneId::of) ?: return at
    return if (at == null || !allDay || made == here) at else Instant.ofEpochMilli(at).atZone(made).toLocalDateTime().atZone(here).toInstant().toEpochMilli()
}
