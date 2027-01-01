package com.dhananjaytech.messages.data.index

import com.dhananjaytech.messages.data.DetailJson
import com.dhananjaytech.messages.data.dataJson
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.ReminderDao
import com.dhananjaytech.messages.data.db.ReminderRow
import com.dhananjaytech.messages.data.decodeOrNull
import com.dhananjaytech.messages.data.detailOf
import com.dhananjaytech.messages.data.insightOf
import com.dhananjaytech.messages.data.json
import com.dhananjaytech.messages.data.model
import com.dhananjaytech.messages.data.repo.enumOr
import com.dhananjaytech.messages.data.search.SearchText
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.SmsInsight
import com.dhananjaytech.messages.model.ReminderKind
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.time.ZoneId
import kotlin.math.abs

/**
 * What one message says about a reminder. A reminder keeps all its parts and is worked out from them, oldest first. So it
 * does not matter in which order the messages were read, and what a message said stays when the message is gone.
 */
@Serializable
internal class Part(
    val at: Long, /** Fingerprint of the message. */ val by: Long, val kind: ReminderKind, val chat: String, val name: String, private val facts: DetailJson,
    /** It came to a parcel that the user had touched before. Unlike what was there then, it can still turn out to belong to another one. */
    val late: Boolean = false,
    /** One cancellation can belong to several journeys. It carries facts, never another journey's Ignore. */
    val shared: Boolean = false,
    /** The message says that a visit has another time now. */
    val moved: Boolean = false,
    /** It only reminds of the day of a visit, and books none. */
    val reminds: Boolean = false,
) {
    val detail: Detail by lazy(LazyThreadSafetyMode.NONE) { facts.model() }
    fun late(late: Boolean) = if (late == this.late) this else Part(at, by, kind, chat, name, facts, late, shared, moved, reminds)
    fun shared() = if (shared) this else Part(at, by, kind, chat, name, facts, late, shared = true, moved, reminds)
}

/** The message that booked it last. "See you on the 28th" books nothing, so it does not bring back what was cancelled before it. */
internal fun List<Part>.booked(): Part? = lastOrNull { !it.reminds } ?: firstOrNull()

internal val ORDER = compareBy<Part>({ it.at }, { it.by })

internal fun partsText(parts: List<Part>): String = dataJson.encodeToString(ListSerializer(Part.serializer()), parts)

/** For what the user does with a reminder: all that it is made of now stays with it. */
internal fun ReminderRow.held(): ReminderRow = if (parts?.contains(LATE) == true) copy(parts = parts.replace(LATE, "")) else this
private const val LATE = ",\"late\":true"

/** A row of an older version, or from a backup, has only its facts: they count as one part. */
internal fun partsOf(row: ReminderRow): List<Part> = decodeOrNull(ListSerializer(Part.serializer()), row.parts)
    ?: detailOf(row.detail)?.takeIf { row.sourceFingerprint != null }?.let { listOf(Part(row.sourceAt, row.sourceFingerprint!!, enumOr(row.kind, ReminderKind.OWN), row.senderKey.orEmpty(), row.title, it.json())) }.orEmpty()

/** A cancellation for the whole booking may be read before the other journey, or come from an older index. */
internal fun List<Part>.forIgnore(): List<Part> = filterNot { part ->
    val trip = part.detail as? Detail.Trip
    part.shared || size > 1 && trip != null && trip.cancelled && trip.reference != null && trip.number == null && trip.from == null && trip.to == null && trip.departsAt == null
}

internal fun ReminderRow.ownMessages(): List<Long> {
    val parts = partsOf(this)
    return if (parts.isEmpty()) listOfNotNull(sourceFingerprint) else parts.forIgnore().map { it.by }.distinct()
}

internal suspend fun ReminderDao.owners(message: Long, deleted: Boolean? = null): List<ReminderRow> =
    withMessage(message, deleted).filter { message in it.ownMessages() }

/** Null when this message is about nothing that comes. */
internal fun partOf(row: MessageRow, insight: SmsInsight? = insightOf(row.insight)): Part? {
    if (row.outgoing || insight == null || insight.kind == MessageKind.SPAM || insight.kind == MessageKind.SCAM) return null
    val kind = when (val d = insight.detail) {
        is Detail.Bill -> when {
            d.spendCategory == "insurance" || SearchText.words(row.body).mapTo(HashSet()) { it.text }.let { "premium" in it && (d.spendCategory != "health" || "policy" in it || "insurance" in it) } -> ReminderKind.INSURANCE
            d.minimumDue != null -> ReminderKind.CARD
            // "Policy 4128 lapses on 9 January. Renewal amount Rs 6,720", from the insurer.
            insight.sender.sector == "insurance" && d.spendCategory != "emi/loan" -> ReminderKind.INSURANCE
            else -> ReminderKind.BILL
        }
        is Detail.Trip -> when (d.mode) {
            Detail.Trip.Mode.TRAIN -> ReminderKind.TRAIN
            Detail.Trip.Mode.FLIGHT -> ReminderKind.FLIGHT
            Detail.Trip.Mode.BUS -> ReminderKind.BUS
            Detail.Trip.Mode.SHIP -> ReminderKind.EVENT
            // A cab or metro ride is now, not later.
            Detail.Trip.Mode.CAB, Detail.Trip.Mode.METRO -> return null
        }
        is Detail.Event -> when (d.type) {
            Detail.Event.Type.FILM, Detail.Event.Type.SHOW -> ReminderKind.FILM
            Detail.Event.Type.DOCTOR -> ReminderKind.DOCTOR
            // Every booking is an appointment for the engine, but no doctor has seats.
            null -> if (d.seats.isNotEmpty()) ReminderKind.FILM else if (insight.kind == MessageKind.APPOINTMENT) ReminderKind.DOCTOR else ReminderKind.EVENT
            else -> ReminderKind.EVENT
        }
        is Detail.Parcel -> ReminderKind.PARCEL
        else -> return null
    }
    return Part(row.at, row.fingerprint, kind, row.chat, insight.sender.name ?: row.address, insight.detail!!.json(), moved = insight.detail is Detail.Event && isMoved(row.body),
        reminds = insight.detail.let { it is Detail.Event && it.dayOnly && !it.cancelled } && onlyReminds(row.body))
}

/** "Reminder for your visit on the 28th", "Dear Asha, this is a reminder", "See you on the 28th". But "Your visit is booked. We will send you a reminder" books one. With a time it always counts: a card too many is better than a visit that is gone. */
internal fun onlyReminds(body: String): Boolean = !isMoved(body) && (REMINDER.containsMatchIn(body) || !BOOKS.containsMatchIn(REMINDED.replace(body, " ")) && body.split('.', '!', '?', '\n', '।').any { REMINDS.containsMatchIn(it) && !LATER.containsMatchIn(it) })

private val REMINDER = Regex("""^\W*(?:(?:(?!book|confirm|schedul|fixed|moved)[^.!?,:;\n]){1,40}[.!?,:;\n-]\W*){0,2}(?:(?:this is )?an? )?(?:gentle |friendly |kind |quick )?reminder\b(?! (?:will|shall|follows)\b)""", RegexOption.IGNORE_CASE)
/** "We remind you that your appointment is scheduled for the 28th" books nothing: what stands behind "remind you" is known already. */
private val REMINDED = Regex("""\bremind(?:ing)? (?:you|u) (?:that|of|about|abt|for|regarding)\b(?:(?<=\b(?:[a-z]|dr|mr|ms|mrs|smt|shri|prof))\.|[^.!?\n।])*""", RegexOption.IGNORE_CASE)
private val LATER = Regex("""\b(?:will|shall)\b|['’]ll\b""", RegexOption.IGNORE_CASE)
private val BOOKS = Regex("""\b(?:re-?)?(?:book(?:ed|ing)|confirm(?:ed|ation)|scheduled(?! (?:appointment|visit|consultation|session|check))|fixed)\b|बुक|कन्फर्म|બુક|ਬੁੱਕ|ಬುಕ್|বুক|பதிவு|బుక్|ബുക്ക""", RegexOption.IGNORE_CASE)
private val REMINDS = Regex("""\bremind|\bsee you\b|\bdon['’]?t forget\b|याद|आठवण|स्मरण|યાદ|ਯਾਦ|ನೆನಪ|মনে|நினைவ|గుర్తు|ഓർമ""", RegexOption.IGNORE_CASE)

/** The message says that this visit has another time. "Appointments cannot be rescheduled" and "To book a new slot, call us" move nothing. */
internal fun isMoved(body: String): Boolean = MOVED.findAll(body).any { found ->
    val before = body.substring(0, found.range.first).takeLastWhile { it !in ".!?\n।" }
    val after = body.substring(found.range.last + 1).takeWhile { it !in ".!?\n।" }
    !MAY_MOVE.containsMatchIn(before) && !NOT_MOVED.containsMatchIn(after)
}
private val MAY_MOVE = Regex("""(?:\b(?:can|could|may|might|must|cannot|not|never)|n['’]t) (?:(?:neither|either|not|no longer|only|also|still) )?(?:(?:be|been|get) (?:(?:either |neither )?[a-z]+(?:,? (?:or|and|nor)(?: be)? |, ?| ?/ ?)){0,4})?(?:[a-z]+ly )?$|\bto (?:be|get|have) (?:\w+ ){0,2}$|\b(?:if|unless) (?:\w+ ){0,4}$|\b(?:book|choose|pick|select|request|need|want|any) (?:(?:an?|your|the|another) )?$""", RegexOption.IGNORE_CASE)
/** "It cannot be changed" in the languages where the "not" comes behind. */
private val NOT_MOVED = Regex("नहीं|नाही|નહીં|નહિ|નથી|ਨਹੀਂ|ಇಲ್ಲ|ಸಾಧ್ಯವಿಲ್ಲ| না(?:\\s|$)| নয়|முடியாது|இல்லை|లేదు|కాదు|కుదరదు|ഇല്ല|കഴിയില്ല|സാധിക്കില്ല")
private val MOVED = Regex("""\b(?:re-?scheduled|postponed|preponed|shifted|moved|changed|revised|delayed)\b|\bnew (?:time|slot)\b|\bnow (?:at|on)\b|बदल|બદલ|ਬਦਲ|ಬದಲ|পরিবর্ত|மாற்ற|మార్చ|മാറ്റ""", RegexOption.IGNORE_CASE)

/** The facts of all [parts] together; they must be in [ORDER]. */
internal fun factsOf(parts: List<Part>, zone: ZoneId): Detail = parts.drop(1).fold(parts.first().detail) { all, part -> joined(part.detail, all, zone) }

/** "Bill" and "event" are what a message says that does not know it better. */
internal fun kindOf(parts: List<Part>): ReminderKind = parts.map { it.kind }.reduce { all, kind -> if (kind == ReminderKind.BILL || kind == ReminderKind.EVENT) all else kind }

/** "Waitlist 12" */
private val WAITS = Regex("""(?<=Waitlist )\d+""")

/** The places of the waiting list, oldest first. */
internal fun waitlistOf(parts: List<Part>): List<Int> =
    parts.mapNotNull { part -> (part.detail as? Detail.Trip)?.status?.let { WAITS.find(it) }?.value?.toIntOrNull() }.fold(emptyList()) { list, place -> if (list.lastOrNull() == place) list else list + place }

/** Some parts that belong together. [row] = the reminder that has them already, and that the user changed, closed or removed. */
internal class Group(val row: ReminderRow?, val parts: MutableList<Part>) {
    fun last(until: Long) = parts.lastOrNull { it.at <= until } ?: parts.first()
    /** The user ignored one of its messages. */
    fun isIn(ignored: Set<Long>) = ignored.isNotEmpty() && parts.any { it.by in ignored }
}

// ---- Visits

/**
 * The visits to one doctor on one day. Two times are two visits, for example of two people of a family, unless a message says
 * that the time has changed. A message that names only the day belongs to a visit that is there already, not to one that was called off. [off] = the cancellations.
 */
internal fun groupVisits(groups: List<Group>, free: List<Part>, off: List<Part>, zone: ZoneId): List<Group> {
    val all = groups.toMutableList()
    val rest = free.toMutableList()
    // The user changed a visit that was moved, and the messages before the move are read only now: they belong to it as if they had been read first.
    for (g in groups) {
        val first = g.parts.first()
        if (!first.moved && (first.detail as Detail.Event).run { movedFrom == null && !dayGuessed }) continue
        val before = groupVisits(emptyList(), (all.flatMap { it.parts } + rest).filter { it.at < first.at } + first, off, zone).first { first in it.parts }.parts.filter { it in rest }
        g.parts.addAll(0, before)
        rest -= before
    }
    for (part in rest.sortedWith(ORDER)) {
        val visit = part.detail as Detail.Event
        fun Group.facts() = factsOf(parts.filter { it.at <= part.at }.ifEmpty { parts.take(1) }, zone) as Detail.Event
        fun at(time: Long?) = all.firstOrNull { g -> g.facts().let { !it.dayOnly && it.at == time } }
        // A visit that was booked again after its cancellation is not off.
        fun Group.isOff() = facts().let { now -> off.any { it.at <= part.at && (parts.filter { p -> p.at <= part.at }.booked() ?: parts.first()).at <= it.at && !(it.detail as Detail.Event).dayOnly && isCalledOff(it.detail as Detail.Event, now, zone) { emptyList() } } }
        val home = if (visit.dayOnly) all.filter { it.parts.first().at <= part.at }.let { known -> known.lastOrNull { !it.isOff() } ?: known.lastOrNull() } ?: all.firstOrNull() else {
            at(visit.at) ?: all.firstOrNull { it.facts().dayOnly } ?: if (visit.movedFrom != null) at(visit.movedFrom) else if (!part.moved && !visit.dayGuessed) null else
                all.singleOrNull { !it.isOff() }
        }
        if (home == null) all += Group(null, mutableListOf(part)) else { home.parts += part; home.parts.sortWith(ORDER) }
    }
    return all
}

/** The visit that the reminder of [group] shows, without the other visits that an older version had put into it. Only what the messages say [now] tells it. */
internal fun unmixed(group: Group, off: List<Part>, now: Set<Long>, zone: ZoneId): Group {
    val visits = groupVisits(emptyList(), group.parts, off, zone)
    if (visits.size < 2) return group
    // The user can have given it the time of the other one.
    val own = listOf(group.row?.at, (factsOf(group.parts, zone) as Detail.Event).at).firstNotNullOfOrNull { shown -> visits.lastOrNull { (factsOf(it.parts, zone) as Detail.Event).at == shown } } ?: visits.last()
    return Group(group.row, group.parts.filterNotTo(ArrayList()) { part -> visits.any { it !== own && part in it.parts && it.parts.all { one -> one.by in now } } })
}

/** Without a number of the booking only the time tells one visit from another. */
internal val Detail.Event.isWithDoctor: Boolean get() = type == Detail.Event.Type.DOCTOR && reference == null && at != null

// ---- Parcels

private const val DAY = 86_400_000L

/**
 * Which messages of one sender are about the same parcel. "Delivered" often names neither the item nor the number: it
 * belongs to the one parcel that is on the way at that time. When that is not sure, it says nothing. [groups] = the
 * parcels that the user touched; their parts stay with them. [free] = all other messages. A later message without a name
 * goes to a parcel that the user [ignored] only when no other one is on the way, and one with a name never does by guess.
 */
internal fun groupParcels(groups: List<Group>, free: List<Part>, zone: ZoneId, ignored: Set<Long> = emptySet()): List<Group> {
    val all = groups.toMutableList()
    // A message with both numbers says which courier number is of which order, also for the messages before it.
    val numbers = (groups.flatMap { it.parts } + free).mapNotNullTo(HashSet()) { part -> (part.detail as? Detail.Parcel)?.let { pair(it.orderId, it.trackingId) } }
    fun Detail.Parcel.linked(other: Detail.Parcel) = trackingId == null && pair(orderId, other.trackingId) in numbers || other.trackingId == null && pair(other.orderId, trackingId) in numbers
    for (part in free.sortedWith(ORDER)) {
        val p = part.detail as Detail.Parcel
        fun Group.facts() = factsOf(parts.filter { it.at <= part.at }.ifEmpty { parts.take(1) }, zone) as Detail.Parcel
        fun near(days: Int) = all.filter { abs(part.at - it.last(part.at).at) <= days * DAY }
        fun Group.open() = parts.first().at <= part.at && !facts().stage.ended && row?.let { it.deleted && !isIn(ignored) || (it.doneByUser && it.done && (it.doneAt ?: 0) <= part.at) } != true
        val wrong = part.by in ignored
        val home = if (p.nameless) near(30).filter { it.open() }.let { fit -> fit.filter { it.isIn(ignored) == wrong }.ifEmpty { if (wrong) emptyList() else fit.filter { abs(part.at - it.last(part.at).at) <= 14 * DAY } } } else {
            val same = near(30).run { filter { p.names(it.facts()) }.ifEmpty { filter { p.linked(it.facts()) } } }
            // A message without a name came first. Its code must not go to another parcel, so then it must be of the same day.
            same.sortedBy { it.last(part.at).at }.takeLast(1).ifEmpty { near(14).filter { g -> g.open() && g.isIn(ignored) == wrong && g.facts().let { it.nameless && (it.deliveryCode == null || part.at - g.last(part.at).at <= DAY) } } }
        }
        when {
            home.size == 1 -> home.single().parts.run { add(part); sortWith(ORDER) }
            p.stage.ended -> Unit
            p.nameless && home.isNotEmpty() && p.deliveryCode == null -> Unit
            else -> all += Group(null, mutableListOf(part))
        }
    }
    return all
}

private fun pair(order: String?, tracking: String?) = if (order == null || tracking == null) null else order.uppercase() to tracking.uppercase()

// ---- Journeys

/**
 * Which messages of one booking are about the same journey ([sameJourney]). A message that fits several equally well is about the one
 * that was still to come. When that is not one either, a cancellation is for all of them, and anything else says nothing.
 * [groups] = the journeys that the user touched; their parts stay with them. [all] = every message, also theirs.
 * One from a backup whose messages are not here has no facts, only its day. When the user removed it, it takes nothing but what they [ignored].
 */
internal fun groupJourneys(groups: List<Group>, all: Collection<Part>, zone: ZoneId, ignored: Set<Long> = emptySet()): List<Group> {
    val journeys = groups.toMutableList()
    val kept = groups.flatMapTo(HashSet()) { g -> g.parts.map { it.by } }
    for (part in all.sortedWith(ORDER)) {
        fun Group.facts() = (if (parts.isEmpty()) detailOf(row?.detail) else factsOf(parts.filter { it.at <= part.at }.ifEmpty { parts }, zone)) as? Detail.Trip
        fun Group.mayBe(trip: Detail.Trip) = parts.isNotEmpty() || row?.detail != null || if (row?.deleted == true) part.by in ignored else
            row?.at == null || trip.departsAt == null || day(row.at, zone) == day(trip.departsAt!!, zone)
        val trip = part.detail as Detail.Trip
        val fits = journeys.map { Triple(it, it.facts(), if (it.mayBe(trip)) sameJourney(trip, it.facts(), zone) else 0) }
        val best = fits.maxOfOrNull { it.third } ?: 0
        val home = if (best == 0) emptyList() else fits.filter { it.third == best }
            .let { list -> list.filter { (_, facts) -> facts?.departsAt.let { it == null || day(it, zone) >= day(part.at, zone) } }.ifEmpty { list } }.map { it.first }
        val everywhere = home.size > 1 && part.detail.cancelled
        when {
            part.by in kept && !everywhere -> Unit
            home.isEmpty() -> journeys += Group(null, mutableListOf(part))
            home.size == 1 || everywhere -> for (g in home) {
                val index = g.parts.indexOfFirst { it.by == part.by }
                if (index < 0) g.parts.run { add(if (everywhere) part.shared() else part); sortWith(ORDER) }
                else if (everywhere) g.parts[index] = part.shared()
            }
        }
    }
    return journeys
}

// ---- Bills

private val Part.bill get() = detail as Detail.Bill
private fun Group.ending() = parts.firstNotNullOfOrNull { it.bill.accountEnding }
private fun Group.dated() = parts.lastOrNull { it.bill.dueAt != null }

/** The same company, and not another account of it; or the same account in the words of another sender. */
private fun Group.fits(part: Part): Boolean {
    val theirs = ending()
    val own = part.bill.accountEnding
    return if (parts.any { it.chat == part.chat }) own == null || theirs == null || own == theirs else own != null && own == theirs
}

/** An offer that was no bill, and the real bill of that shop for the same day: only the same number or sum makes them one. */
private fun Group.sameAs(part: Part, ignored: Set<Long>): Boolean {
    if ((row?.deleted == true || isIn(ignored)) == (part.by in ignored)) return true
    val sums = parts.mapNotNull { it.bill.amount }
    return part.bill.accountEnding != null && part.bill.accountEnding == ending() || part.bill.amount == null || sums.isEmpty() || part.bill.amount in sums
}

/**
 * Which messages are about the same bill: the same due day of one account. A message without a date belongs to the bill
 * with the same amount whose billing period it lies in. [paidBetween] = that sum was paid between two times: what was
 * asked before was then another bill. Two bills that fit equally well: the message says nothing new. What the user [ignored]
 * takes no other bill along, see [sameAs].
 */
internal suspend fun groupBills(groups: List<Group>, free: List<Part>, zone: ZoneId, ignored: Set<Long> = emptySet(), paidBetween: suspend (Part, Long, Long) -> Boolean): List<Group> {
    val all = groups.toMutableList()
    fun Group.put(part: Part) { parts.add(part); parts.sortWith(ORDER) }
    // First what names its account, so that the rest can find it.
    val order = compareBy<Part> { it.bill.accountEnding == null }.then(ORDER)
    val (dated, undated) = free.sortedWith(order).partition { it.bill.dueAt != null }
    val fresh = ArrayList<Group>()
    val byDay = HashMap<String, MutableList<Group>>()
    for (g in all) g.parts.mapNotNullTo(LinkedHashSet()) { p -> p.bill.dueAt?.let { day(it, zone) } }.forEach { byDay.getOrPut(it) { ArrayList(1) } += g }
    for (part in dated) {
        val sameDay = byDay.getOrPut(day(part.bill.dueAt!!, zone)) { ArrayList(1) }
        val home = sameDay.filter { g -> g.parts.any { it.chat == part.chat } && g.ending() == part.bill.accountEnding && g.sameAs(part, ignored) }
            .ifEmpty { sameDay.filter { g -> g.fits(part) && part.bill.amount != null && g.parts.any { it.bill.amount == part.bill.amount } } }
        when {
            home.size == 1 -> home.single().put(part)
            home.isEmpty() -> Group(null, mutableListOf(part)).let { fresh += it; sameDay += it }
        }
    }

    suspend fun same(part: Part, g: Group): Boolean {
        val with = g.dated() ?: return false
        val due = with.bill.dueAt!!
        val first = g.parts.first().at
        if (part.bill.amount == null || g.parts.none { it.bill.amount == part.bill.amount } || !g.fits(part) || part.at !in due - 31 * DAY..due + 7 * DAY) return false
        return if (part.at < first) !paidBetween(part, part.at, first) else part.at <= due || !paidBetween(part, first, part.at)
    }

    // The user already has this bill without its date: the date comes to it.
    for (g in groups) if (g.dated() == null) {
        val more = fresh.filter { f -> g.parts.any { same(it, f) } }.singleOrNull() ?: continue
        more.parts.forEach { g.put(it) }
        fresh -= more
    }
    all += fresh
    for (part in undated) {
        val fits = all.filter { same(part, it) }
        val one = if (fits.map { it.ending() }.distinct().size > 1) null
        else fits.sortedWith(compareBy({ it.parts.first().at > part.at }, { it.dated()!!.bill.dueAt!! < part.at }, { abs(it.dated()!!.bill.dueAt!! - part.at) })).firstOrNull()
        if (one != null) one.put(part)
        if (fits.isNotEmpty()) continue
        val month = all.firstOrNull { g -> g.dated() == null && g.sameAs(part, ignored) && g.parts.any { it.chat == part.chat && it.bill.accountEnding == part.bill.accountEnding && day(it.at, zone).take(7) == day(part.at, zone).take(7) } }
        if (month != null) month.put(part) else all += Group(null, mutableListOf(part))
    }
    return all
}
