package com.dhananjaytech.messages.data.repo

import com.dhananjaytech.messages.data.MessageIds
import com.dhananjaytech.messages.data.alertsOf
import com.dhananjaytech.messages.data.alertsText
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.PlaceRow
import com.dhananjaytech.messages.data.db.ReminderRow
import com.dhananjaytech.messages.data.detailOf
import com.dhananjaytech.messages.data.detailText
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.data.index.Senders
import com.dhananjaytech.messages.data.index.after
import com.dhananjaytech.messages.data.index.cancelled
import com.dhananjaytech.messages.data.index.day
import com.dhananjaytech.messages.data.index.faceOf
import com.dhananjaytech.messages.data.index.factId
import com.dhananjaytech.messages.data.index.held
import com.dhananjaytech.messages.data.index.isRound
import com.dhananjaytech.messages.data.index.isWithDoctor
import com.dhananjaytech.messages.data.index.localAt
import com.dhananjaytech.messages.data.index.ownMessages
import com.dhananjaytech.messages.data.index.owners
import com.dhananjaytech.messages.data.index.partsOf
import com.dhananjaytech.messages.data.index.waitlistOf
import com.dhananjaytech.messages.data.insightOf
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.Repeat
import com.dhananjaytech.messages.model.UndoKind
import com.dhananjaytech.messages.model.alertTimes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** One alert to show at [at]. Telephony shows it as a notification. */
data class ReminderDue(val reminder: Reminder, val at: Long)

class RealReminders(private val indexer: Indexer, private val messages: RealMessages, private val undo: UndoCenter, private val clock: AppClock, private val mapper: Mapper, private val cover: Cover, scope: CoroutineScope) : ReminderRepository {
    private val dao = indexer.db.reminders()
    private val here get() = ZoneId.of(clock.zone)

    private fun today() = Instant.ofEpochMilli(clock.now()).atZone(here).let { it.toLocalDate() to it.zone }

    /**
     * "Upcoming" also changes when a day ends, or when the user sets the clock or travels. A long delay would miss all
     * three after the phone slept, so this looks each minute, and only while a screen shows the list.
     */
    private val days: Flow<Pair<LocalDate, ZoneId>> = flow {
        while (true) {
            val now = Instant.ofEpochMilli(clock.now()).atZone(here)
            emit(now.toLocalDate() to now.zone)
            delay(minOf(MINUTE, now.toLocalDate().plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli() - now.toInstant().toEpochMilli() + 1_000))
        }
    }.distinctUntilChanged()

    /**
     * One reading of all reminders, for every section, badge and page. [seen] = the changes of the index that were over
     * when it began. The rows and [places] tell whether anything that a reminder shows has changed. [good] = the time
     * in which no reminder ends by itself, apart from the end of the [day].
     */
    private class Known(val seen: Long, val rows: List<ReminderRow>, val places: Map<Long, PlaceRow>, val day: Pair<LocalDate, ZoneId>, val good: LongRange, val locked: Set<String>, val list: List<Reminder>)

    private val reading = Mutex()
    @Volatile private var latest: Known? = null

    /** [changed] = a table changed, so the rows are read in any case. Else what is known is good when nothing was written since. */
    private suspend fun look(changed: Boolean): Known {
        val now = clock.now()
        val day = today()
        val locked = cover.chats.first()
        fun Known.fits() = day == this.day && locked == this.locked && now in good
        fun good() = latest?.takeIf { !changed && it.seen >= indexer.changes && it.fits() }
        return good() ?: reading.withLock {
            good()?.let { return@withLock it }
            val old = latest
            val seen = indexer.changes
            val rows = dao.now()
            val places = placesOf(rows.flatMap { it.messages(locked) })
            val same = old != null && old.fits() && old.places == places && old.rows == rows
            (if (same) Known(seen, old.rows, old.places, day, old.good, locked, old.list) else Known(seen, rows, places, day, now..(rows.mapNotNull { it.endsAfter(now) }.minOrNull() ?: Long.MAX_VALUE), locked, shown(rows, places, locked))).also { latest = it }
        }
    }

    private suspend fun shown(rows: List<ReminderRow>, places: Map<Long, PlaceRow>, locked: Set<String>): List<Reminder> {
        val ids = places.ids()
        val titles = HashMap<String, String>()
        return rows.map { it.shown(places, locked, ids, titles) }
    }

    private val shared: SharedFlow<Known> = combine(indexer.db.invalidationTracker.createFlow("reminder", "message"), days, cover.chats) { _, _, _ -> look(changed = true) }
        .distinctUntilChanged { old, new -> old.list === new.list && old.rows === new.rows }
        .flowOn(Dispatchers.Default).shareIn(scope, SharingStarted.WhileSubscribed(5_000), 1)

    /** Starts with a list that is not older than this call: a page opens with what is known, but never with what was true before a change. */
    private val known: Flow<Known> = flow {
        val before = shared.replayCache.firstOrNull()
        val first = look(changed = false)
        emit(first)
        emitAll(shared.filter { it !== before || it === first })
    }.flowOn(Dispatchers.Default)

    private val all: Flow<List<Reminder>> = known.map { it.list }.distinctUntilChanged { old, new -> old === new || old == new }

    private fun ReminderRow.messages(locked: Set<String>) = buildList {
        addAll(listOfNotNull(sourceFingerprint, paidByFingerprint, maybePaidBy))
        if (locked.isNotEmpty()) addAll(partIds())
    }

    private fun ReminderRow.partIds() = parts?.let { BY.findAll(it).mapNotNull { m -> m.groupValues[1].toLongOrNull() }.toList() }.orEmpty()

    private suspend fun placesOf(fingerprints: List<Long>): Map<Long, PlaceRow> =
        fingerprints.distinct().chunked(500).flatMap { indexer.db.messages().places(it) }.associateBy { it.fingerprint }

    private fun Map<Long, PlaceRow>.ids(): Map<Long, MessageId> = mapValues { (_, place) -> MessageIds.of(place.source, place.providerId, place.outbox) }

    /** The locked chat this reminder comes from. Its message can be gone; then the sender tells. */
    private fun ReminderRow.lockedBy(places: Map<Long, PlaceRow>, locked: Set<String>): String? {
        if (locked.isEmpty()) return null
        fun from(by: Long?, sender: String?): String? {
            val chat = places[by]?.conversation
            return if (chat != null) chat.takeIf { it in locked } else sender?.let { locked.firstOrNull { Senders.chatOf(it) == sender } }
        }
        return from(sourceFingerprint, senderKey) ?: partsOf(this).firstNotNullOfOrNull { from(it.by, it.chat) }
    }

    /** The reminder of a locked chat stays in the list and still rings, but says only from whom it is and when. */
    private suspend fun ReminderRow.shown(places: Map<Long, PlaceRow>, locked: Set<String>, ids: Map<Long, MessageId> = places.ids(), titles: HashMap<String, String> = HashMap()): Reminder {
        val plain = model(ids)
        val chat = lockedBy(places, locked) ?: return plain
        val title = titles.getOrPut(chat) { indexer.db.conversations().summary(chat)?.let { mapper.title(it) }.orEmpty() }
        return plain.copy(title = title, amount = null, minimumDue = null, note = null, detail = null, accountId = null, waitlist = emptyList(), covered = true)
    }

    override fun reminders(filter: ReminderFilter): Flow<List<Reminder>> = combine(all, days) { list, _ ->
        when (filter) {
            ReminderFilter.UPCOMING -> list.filter { !it.done }.sortedBy { it.at ?: Long.MAX_VALUE }
            ReminderFilter.DONE -> list.filter { it.done }.sortedByDescending { it.doneAt ?: it.at ?: 0 }
            ReminderFilter.ALL -> list.sortedBy { it.at ?: Long.MAX_VALUE }
        }
    }.distinctUntilChanged()

    override fun reminder(id: ReminderId): Flow<Reminder?> = combine(dao.watch(id.value), days, cover.chats) { row, _, locked ->
        row?.shown(placesOf(row.messages(locked)), locked)
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    override fun forMessage(id: MessageId): Flow<Reminder?> = forMessages(setOf(id)).map { it[id] }.distinctUntilChanged()

    /** One reading for all bubbles on the screen. */
    override fun forMessages(ids: Set<MessageId>): Flow<Map<MessageId, Reminder>> = if (ids.isEmpty()) flowOf(emptyMap()) else combine(known, indexer.db.messages().watchAny()) { known, _ ->
        val finder = finder?.takeIf { it.rows === known.rows } ?: Finder(known.rows).also { finder = it }
        val refs = messages.refs(ids)
        val found = refs.associateWithTo(HashMap()) { finder.of(it.fingerprint) }
        // Only for these the words of the message are needed.
        val others = refs.filter { found[it] == null && it.detail in ABOUT }.map { it.row }.chunked(500).flatMap { indexer.db.messages().byRows(it) }.associateBy { it.row }
        // As many ids as asked: a sent message can have two.
        buildMap { for (ref in refs) (found[ref] ?: others[ref.row]?.let(finder::aboutTheSame))?.let { put(MessageIds.of(ref), known.list[it]) } }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    @Volatile private var finder: Finder? = null

    /** From a message to the place of its reminder in the list. The first one in the list wins, as if the list was searched. */
    private inner class Finder(val rows: List<ReminderRow>) {
        private val bySource = first { listOfNotNull(it.sourceFingerprint) }
        /** One of the messages it was made from. Looked for in the text: to decode it all takes ten times longer. */
        private val byPart = first { it.partIds() }
        private val byId = HashMap<String, Int>().apply { rows.forEachIndexed { i, row -> putIfAbsent(row.id, i) } }
        private val byPayment = first { listOfNotNull(it.paidByFingerprint) }
        /** The second visit of a day has "@" and its first message behind the id. */
        private val visits = rows.indices.filter { rows[it].id.startsWith("event:") && '@' in rows[it].id }.groupBy { rows[it].id.substringBeforeLast('@') }

        private fun first(of: (ReminderRow) -> List<Long>) = HashMap<Long, Int>().apply { rows.forEachIndexed { i, row -> of(row).forEach { putIfAbsent(it, i) } } }

        fun of(message: Long): Int? = bySource[message] ?: byPart[message]

        /** "Your payment is received" leads to its bill, though it is no part of it. */
        fun aboutTheSame(message: MessageRow): Int? {
            val insight = insightOf(message.insight) ?: return null
            val facts = insight.detail ?: return null
            val id = factId(message.chat, message.at, insight.sender.name ?: message.address, facts, here)
            if (facts is Detail.Event && facts.isWithDoctor) return id?.let { visit(it, facts) }
            return id?.let(byId::get) ?: byPayment[message.fingerprint]?.takeIf { facts is Detail.Bill }
        }

        /** The doctor and the day are not enough: with another time it is another visit, and that one can still be on. */
        private fun visit(id: String, said: Detail.Event): Int? = (listOfNotNull(byId[id]) + visits[id].orEmpty()).filter { i ->
            val its = detailOf(rows[i].detail) as? Detail.Event
            said.dayOnly || its?.dayOnly == true || (its?.at ?: rows[i].at) == said.at
        }.singleOrNull()
    }

    override suspend fun save(reminder: Reminder): ReminderId {
        val id = reminder.id.value.ifBlank { "own:" + UUID.randomUUID() }
        val source = reminder.sourceMessageId?.let { messages.rowNow(it) }
        val locked = cover.chats.first()
        indexer.change {
            val old = dao.byId(id)?.held()
            dao.put(rowOf(if (old == null) reminder else uncovered(reminder, old, locked), id, source, old))
        }
        return ReminderId(id)
    }

    /** A form that was filled while the chat was locked must not replace the words it could not show. */
    private suspend fun uncovered(new: Reminder, old: ReminderRow, locked: Set<String>): Reminder {
        val places = placesOf(old.messages(locked))
        if (old.lockedBy(places, locked) == null) return new
        val seen = old.shown(places, locked)
        val kept = old.model(emptyMap())
        return new.copy(title = if (new.title == seen.title) kept.title else new.title, amount = new.amount ?: kept.amount, minimumDue = new.minimumDue ?: kept.minimumDue, note = new.note ?: kept.note, detail = new.detail ?: kept.detail)
    }

    private fun rowOf(reminder: Reminder, id: String, source: MessageRow?, old: ReminderRow?): ReminderRow {
        // "Its day passed" is worked out each time. Only what the user or a message said is stored as done.
        val done = reminder.done && !reminder.over
        val doneChanged = old != null && old.done != done
        return ReminderRow(
            id = id, kind = reminder.kind.name, title = reminder.title, at = reminder.at, allDay = reminder.allDay, amount = reminder.amount?.minor,
            currency = (reminder.amount ?: reminder.minimumDue)?.currency, minimumDue = reminder.minimumDue?.minor, note = reminder.note, repeat = reminder.repeat.name,
            alerts = alertsText(chosen(reminder.alerts, old)), snoozedUntil = reminder.snoozedUntil, done = done, doneAt = reminder.doneAt.takeIf { done },
            sourceFingerprint = source?.fingerprint ?: old?.sourceFingerprint, paidByFingerprint = old?.paidByFingerprint, detail = if (old != null && reminder.detail == old.facts()) old.detail else detailText(reminder.detail) ?: old?.detail,
            edited = true, doneByUser = old?.doneByUser == true || doneChanged || (old == null && done), senderKey = old?.senderKey ?: source?.chat ?: reminder.roundOf?.substringAfter('@') ?: reminder.sender, ending = old?.ending ?: reminder.roundOf?.substringBefore('@')?.ifEmpty { null },
            sourceAt = old?.sourceAt ?: source?.at ?: 0, createdAt = old?.createdAt ?: clock.now(), maybePaidBy = old?.maybePaidBy.takeIf { !done && !doneChanged }, zone = clock.zone, parts = old?.parts,
        )
    }

    override suspend fun billOf(round: Reminder): Reminder? {
        val whose = round.roundOf ?: return null
        val row = indexer.reminders.billOf(round.id.value, whose.substringAfter('@'), whose.substringBefore('@').ifEmpty { null }, round.at ?: return null) ?: return null
        return reminder(ReminderId(row.id)).first()
    }

    /** For a backup: what the user made or changed, with the fingerprints of the two messages it names. Of several senders it names the one whose chat is [locked]. */
    suspend fun ofUser(locked: Set<String> = emptySet()): List<Triple<Reminder, Long?, Long?>> = dao.ofUser().map { row ->
        val sender = partsOf(row).map { it.chat }.firstOrNull { chat -> locked.any { Senders.chatOf(it) == chat } } ?: row.senderKey
        val reminder = row.model(emptyMap()).copy(ignored = row.deleted, detail = detailOf(row.detail), sender = sender)
        val source = if (row.id.startsWith("own:")) row.sourceFingerprint else row.ownMessages().lastOrNull()
        Triple(if (reminder.over) reminder.copy(done = false, doneAt = null, over = false) else reminder, source, row.paidByFingerprint)
    }

    /** From a backup. A reminder the user already changed or removed on this phone stays as it is. */
    suspend fun keep(reminder: Reminder, source: MessageRow?, paidBy: MessageRow?) = indexer.change {
        // The first journey indexed on each phone gets the booking id. It may be a different journey.
        val id = reminder.id.value
        val message = source?.fingerprint?.takeUnless { id.startsWith("own:") }
        val found = if (message == null) dao.byId(id) else dao.owners(message).firstOrNull()
        val old = found?.takeUnless { message == null && it.isOtherJourney(reminder) }
        // The restored message mark may already have hidden the generated row. Its edits still have to come from the backup.
        if (old != null && (old.deleted && !reminder.ignored || old.edited || old.doneByUser || old.snoozedUntil != null || old.sourceFingerprint == null)) return@change
        val target = old?.id ?: if (found == null && (message == null || dao.byId(id) == null)) id else {
            val separate = if (message == null && found?.isVisit == true) "$id@kept" else "$id:${message ?: "kept"}"
            if (dao.byId(separate) != null) return@change
            separate
        }
        val row = rowOf(reminder, target, source, old).copy(edited = reminder.edited, deleted = reminder.ignored)
        val next = when {
            row.done -> row.copy(doneByUser = true, paidByFingerprint = paidBy?.fingerprint ?: old?.paidByFingerprint)
            // "Not paid": then no payment belongs to it, and none is a question.
            reminder.doneByHand -> row.copy(doneByUser = true, paidByFingerprint = null, maybePaidBy = null)
            // Nobody said it. What this phone read in its messages counts.
            else -> row.copy(doneByUser = false, done = old?.done == true, doneAt = old?.doneAt, paidByFingerprint = old?.paidByFingerprint, maybePaidBy = old?.maybePaidBy)
        }
        if (old == null && next.isRound) indexer.reminders.putRound(next) else dao.put(next)
    }

    private val ReminderRow.isVisit get() = id.startsWith("event:") && (detailOf(detail) as? Detail.Event)?.isWithDoctor == true

    /** No message says which journey of the booking or which visit of the day it is. When in doubt it is another one: a card too many is better than a hidden journey. */
    private fun ReminderRow.isOtherJourney(reminder: Reminder): Boolean {
        val here = at ?: return false
        val there = reminder.at ?: return false
        // Without a time it may be any visit of the day: it takes no time away, and it closes or hides no other one.
        if (isVisit) return here != there && (!allDay || reminder.ignored || reminder.done)
        if (!id.startsWith("trip:")) return false
        return if (reminder.ignored) here != there else ZoneId.of(clock.zone).let { day(here, it) != day(there, it) }
    }

    override suspend fun delete(id: ReminderId) {
        val old = dao.byId(id.value) ?: return
        indexer.change { if (old.sourceFingerprint == null) dao.remove(old.id) else dao.put(old.held().copy(deleted = true)) }
        undo.offer(UndoKind.REMINDER_DELETE, 1) { indexer.change { dao.put(old) } }
    }

    override suspend fun setDone(id: ReminderId, done: Boolean) {
        val old = dao.byId(id.value) ?: return
        val later = if (done != old.done) old.after(here) else null
        val next = if (done && later != null) indexer.reminders.next(old, later) else null
        // "Not done": then its next round goes too, unless the user changed that one.
        val early = indexer.change {
            val made = if (!done && later != null) indexer.reminders.untouched(old) else null
            dao.put(old.held().copy(done = done, doneAt = clock.now().takeIf { done }, snoozedUntil = null, doneByUser = true, maybePaidBy = null,
                // "Paid" is also the answer to "was it this payment?", and "not paid" the other one.
                paidByFingerprint = (old.paidByFingerprint ?: old.maybePaidBy).takeIf { done }))
            if (next != null) dao.put(next.row)
            made?.also { dao.remove(it.id) }
        }
        undo.offer(UndoKind.REMINDER_DONE, 1) { indexer.change { dao.put(old); if (early != null) dao.put(early); if (next != null) next.was?.let { dao.put(it) } ?: dao.remove(next.row.id) } }
    }

    override suspend fun snooze(id: ReminderId, until: Long) = indexer.change { dao.byId(id.value)?.let { dao.put(it.held().copy(snoozedUntil = until)) }; Unit }

    // ---- Alerts

    /** All alerts after [from] and not after [until], soonest first. A snooze replaces the alerts before it. */
    suspend fun alertsBetween(from: Long, until: Long): List<ReminderDue> {
        val open = look(changed = false).list.filter { !it.done }
        return open.flatMap { r -> r.alertTimes(here).map { ReminderDue(r, it) } }.filter { it.at > from && it.at <= until }.sortedBy { it.at }
    }

    suspend fun nextAlertAfter(from: Long): Long? = look(changed = false).list.filter { !it.done }.flatMap { it.alertTimes(here) }.filter { it > from }.minOrNull()

    /** Nobody touched a reminder that is not [ReminderRow.edited], so its alerts are the app's own. */
    private fun ReminderRow.alertsNow(): List<ReminderAlert> = alertsOf(alerts).map { if (!edited && sourceFingerprint != null) it.copy(automatic = true) else it }

    /** A form gives alerts back without saying who chose them: one that is as it was stays the app's own. */
    private fun chosen(alerts: List<ReminderAlert>, old: ReminderRow?): List<ReminderAlert> {
        val own = old?.alertsNow().orEmpty().filterTo(HashSet()) { it.automatic }
        return alerts.map { alert -> alert.copy(automatic = true).takeIf { it in own } ?: alert }
    }

    // ---- Mapping

    /** What the messages said, with the day and time that the user gave it. The row keeps them apart, so that a later message can still tell what the user changed. */
    private fun ReminderRow.facts(): Detail? {
        val said = detailOf(detail)
        val face = faceOf(said, zone?.let(ZoneId::of) ?: here)
        if (!edited || face == null || face.at == at && face.allDay == allDay) return said
        return when (said) {
            // Nobody knows when it arrives now.
            is Detail.Trip -> said.copy(departsAt = at, arrivesAt = said.arrivesAt.takeIf { at == said.departsAt }, dayOnly = allDay)
            is Detail.Event -> said.copy(at = at, dayOnly = allDay, dayGuessed = false)
            else -> said
        }
    }

    private fun ReminderRow.model(ids: Map<Long, MessageId>): Reminder {
        val kind = enumOr(kind, ReminderKind.OWN)
        val facts = facts()
        val ended = !done && isOver(kind, facts.cancelled)
        val at = localAt(here)
        return Reminder(
            id = ReminderId(id), kind = kind, title = title, at = at, allDay = allDay, amount = amount?.let { Money(it, currency ?: "INR") },
            minimumDue = minimumDue?.let { Money(it, currency ?: "INR") }, note = note, repeat = enumOr(repeat, Repeat.NONE), 
            // A train that does not go needs no alert, but one that the user set still rings.
            alerts = alertsNow().filter { !it.automatic || !facts.cancelled },
            snoozedUntil = snoozedUntil, done = done || ended, doneAt = if (ended) at ?: createdAt else doneAt, sourceMessageId = sourceFingerprint?.let(ids::get),
            paidByMessageId = paidByFingerprint?.let(ids::get),
            maybePaidByMessageId = maybePaidBy?.takeIf { !done && !ended }?.let(ids::get), detail = facts, edited = edited,
            // A trip ends with its day. But that a bill was paid or a parcel came, somebody must say.
            over = ended && kind in OPEN_ENDED, waitlist = if (facts is Detail.Trip) waitlistOf(partsOf(this)) else emptyList(), doneByHand = doneByUser,
            roundOf = if (isRound) "${ending.orEmpty()}@$senderKey" else null, byApp = sourceFingerprint != null && !id.startsWith("own:"),
            // As `MoneyBook` names the account of a bill.
            accountId = (facts as? Detail.Bill)?.accountEnding?.let { digits -> senderKey?.let { AccountId("$it:$digits") } },
        )
    }

    /** A trip or event is over when its day ends. A bill stays for a week after its date, a month while the app asks "Paid?", and an own reminder until it is done. */
    private fun ReminderRow.isOver(kind: ReminderKind, cancelled: Boolean): Boolean {
        if (kind == ReminderKind.OWN || kind == ReminderKind.CALL_BACK || doneByUser) return false
        val now = clock.now()
        fun date(time: Long) = Instant.ofEpochMilli(time).atZone(here).toLocalDate()
        // A snooze to tomorrow morning still has to ring then, also when the phone was off or asleep at that minute.
        if (snoozedUntil != null && date(now) <= date(snoozedUntil + LATE)) return false
        val at = localAt(here) ?: return if (cancelled) date(now) > date(sourceAt).plusDays(1) else now - createdAt > patience(kind)
        return date(now) > date(at).plusDays(if (kind !in OPEN_ENDED) 0 else if (maybePaidBy != null) 31 else 7)
    }

    /** How long a reminder without a date waits. */
    private fun patience(kind: ReminderKind) = (if (kind == ReminderKind.PARCEL) 14 else 40) * DAY

    /** The next moment that counts in [isOver], if it is not the end of a day. */
    private fun ReminderRow.endsAfter(now: Long): Long? =
        if (done || doneByUser || at != null) null else (createdAt + patience(enumOr(kind, ReminderKind.OWN))).takeIf { it >= now }

    private companion object {
        const val MINUTE = 60_000L
        const val DAY = 86_400_000L
        /** An alarm of the last hour of a day can come after midnight. */
        const val LATE = 60 * MINUTE
        /** Details that say themselves which reminder they are about. */
        val ABOUT = setOf("Bill", "Trip", "Event")
        /** The fingerprint in a stored `Part`. */
        val BY = Regex(""""by":(-?\d+)""")
        val OPEN_ENDED = setOf(ReminderKind.BILL, ReminderKind.CARD, ReminderKind.INSURANCE, ReminderKind.PARCEL)
    }
}
