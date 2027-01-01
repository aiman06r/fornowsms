package com.dhananjaytech.messages.telephony.send

import android.database.SQLException
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import android.webkit.MimeTypeMap
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.SendError
import com.dhananjaytech.messages.telephony.Store
import com.dhananjaytech.messages.telephony.StoredRef
import com.dhananjaytech.messages.telephony.alarm.pauseAfter
import com.dhananjaytech.messages.telephony.mms.Charsets
import com.dhananjaytech.messages.telephony.mms.ImageFitter
import com.dhananjaytech.messages.telephony.mms.MmsFiles
import com.dhananjaytech.messages.telephony.mms.NoRoomException
import com.dhananjaytech.messages.telephony.mms.PduPart
import com.dhananjaytech.messages.telephony.mms.PduReader
import com.dhananjaytech.messages.telephony.mms.PduWriter
import com.dhananjaytech.messages.telephony.mms.SendConf
import com.dhananjaytech.messages.telephony.mms.SendReq
import com.dhananjaytech.messages.telephony.mms.TooLargeException
import com.dhananjaytech.messages.telephony.mms.smil
import com.dhananjaytech.messages.telephony.sameNumber
import com.dhananjaytech.messages.telephony.store.MmsStore
import com.dhananjaytech.messages.telephony.store.SmsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID

/** One alarm for the next message that is due. */
interface OutboxAlarm {
    /** [failures] as in [pauseAfter]. */
    fun set(at: Long, failures: Int = 0, scheduled: Boolean = true)
    fun cancel()
}

/** What the outbox asks about the phone. */
interface PhoneState {
    fun isDefaultApp(): Boolean
    fun isSimPresent(sub: Int): Boolean
    fun bootCount(): Int
    /** ISO code of the country that the SIM is from. Null = unknown. */
    fun country(sub: Int): String? = null
}

/**
 * Sends messages. The order for each recipient is: note it on disk, hand it to Android, note the result. A message
 * that was noted is never handed over again without the user, so no crash, restart or missing network can send it twice.
 */
class Outbox(
    private val table: OutboxTable,
    private val sms: SmsStore,
    private val mms: MmsStore,
    private val files: MmsFiles,
    private val fitter: ImageFitter,
    private val radio: Radio,
    private val phone: PhoneState,
    private val alarm: OutboxAlarm,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    /** The message changed; [was] = its place before it got a row in Android's store. Must not call the outbox and wait for it. */
    private val changed: suspend (ref: StoredRef, was: StoredRef?) -> Unit,
    /** A final result: sent, delivered or failed. */
    private val finished: suspend (OutboxItem) -> Unit,
    /** The user put this message of Android's store into the bin. */
    private val binned: suspend (StoredRef) -> Boolean? = { false },
    /** Addresses of the files in unsent texts. */
    private val draftFiles: suspend () -> Set<String> = { emptySet() },
) {
    private val lock = Mutex()
    // Keep dueAt unchanged so an unavailable store cannot extend the deadline forever.
    private val checkAgain = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    private var timer: Job? = null
    /** Jobs that are changing the outbox now; see [settle]. */
    private var busy = 0
    /** See [pauseAfter]. */
    private var failures = 0
    /** The final results that the user has seen, so that a result which cannot be stored is not told again and again. */
    private val told = HashMap<Long, DeliveryState>()
    private val unsentState = MutableStateFlow<List<OutboxItem>>(emptyList())

    /** Messages that are not in Android's store: held, scheduled, or refused before they could be stored. */
    val unsent: StateFlow<List<OutboxItem>> = unsentState.asStateFlow()

    /**
     * Returns when the message is safely on disk, and in Android's store if it is due now. An error = it is not on disk and
     * will not be sent, for example because a picture cannot be read; its draft stays. What fails after that is done again
     * by the alarm: an error would make the user send it twice.
     */
    suspend fun submit(message: Outgoing): OutboxItem {
        var kept: OutboxItem? = null
        return try { submit(message) { kept = it } } catch (e: SQLException) { kept ?: throw e }
    }

    private suspend fun submit(message: Outgoing, kept: (OutboxItem) -> Unit): OutboxItem = detached {
        require(message.recipients.isNotEmpty() && message.recipients.all { it.isNotBlank() }) { "no recipient" }
        require(message.body.isNotBlank() || message.attachments.isNotEmpty()) { "empty message" }
        val file = if (message.asMms) pack(message) else null
        // Asked only now: large pictures take their time, and the user gets the whole delay.
        val phase = when {
            message.sendAt != null && message.sendAt > now() -> Phase.SCHEDULED
            message.holdMs > 0 -> Phase.HELD
            else -> Phase.ACTIVE
        }
        val sendAt = if (phase == Phase.SCHEDULED) message.sendAt else if (phase == Phase.HELD) now() + message.holdMs else null
        val targets = if (message.asMms) listOf(message.recipients.joinToString(";")) else message.recipients
        val (item, isNew) = table.add(message, phase, sendAt, targets, file)
        kept(item)
        if (isNew) lock.withLock { advance(item.id) }
        settle()
        (table.item(item.id) ?: item).also { if (it.storeId == null) tell(it.ref, null) }
    }

    /** Stops a message that waits. Returns it, or null when it is too late. The pictures stay for the draft [back]; see [pictures] and [Drafts]. */
    suspend fun cancel(id: Long, back: String? = null): OutboxItem? = detached {
        val item = table.item(id)
        val stopped = table.cancel(id, back)
        // They may be old, and only the draft has them now.
        if (stopped) item?.file?.let { files.renew(it.removeSuffix(PDU), now()) }
        settle()
        if (stopped) tell(StoredRef(Store.OUTBOX, id), null)
        item?.takeIf { stopped }
    }

    suspend fun reschedule(id: Long, sendAt: Long): Boolean = detached {
        table.reschedule(id, sendAt).also { settle(); tell(StoredRef(Store.OUTBOX, id), null) }
    }

    /** Sends to the recipients that did not get it, on the same SIM. False = this message is not in the outbox. True also when nothing had to be done. */
    suspend fun retry(ref: StoredRef): Boolean = detached {
        lock.withLock {
            val item = table.item(ref) ?: return@detached false
            // A stale tap must never fall through to adoption of the new owner's text.
            if (item.storeId != null && !runCatching { isThere(item, item.storeId, allowSent = false) }.getOrDefault(false)) {
                tell(item.ref, null)
                return@detached true
            }
            if (item.kind == Store.MMS && item.file == null) return@detached true
            again(item.id)
        }
        true
    }

    private suspend fun again(id: Long) {
        if (!table.reopen(id)) return
        told.remove(id)
        advance(id)
    }

    /** A failed SMS that is not in our outbox: written by another app, or restored from a backup. It keeps its row. */
    suspend fun adopt(ref: StoredRef): Boolean = detached {
        val old = if (ref.store == Store.SMS) runCatching { sms.outgoing(ref.id)?.takeIf { it.type == Sms.MESSAGE_TYPE_FAILED } }.getOrNull() else null
        if (old == null || old.address.isBlank() || old.body.isBlank()) return@detached false
        // After a restore nobody knows the SIM any more. The user chooses one, see [Composer.retry].
        if (!phone.isSimPresent(old.sub)) return@detached false
        val address = old.address.split(';').filter(String::isNotBlank)
        // One text to several people, one by one, and nothing says who already got it.
        check(address.size == 1) { "nobody knows who missed it" }
        val message = Outgoing(address, old.body, old.sub, operation = "adopt:${ref.id}:${old.at}")
        lock.withLock {
            // It is ours: only [retry] may send it, and only to those who did not get it.
            if (table.item(ref) != null) return@detached false
            // Each step can be done again after a kill. The row comes last: with it the message is ours.
            val item = table.add(message, Phase.CLOSED, null, message.recipients, null).first
            table.failOpen(item.id, SendError.OTHER)
            table.setStored(item.id, ref.id, old.thread, old.at)
            again(item.id)
        }
        true
    }

    /** Android's store says so at this moment; the index may be behind. No answer = no. */
    fun isStillFailed(ref: StoredRef): Boolean = runCatching {
        if (ref.store == Store.SMS) sms.outgoing(ref.id)?.type == Sms.MESSAGE_TYPE_FAILED else mms.isFailed(ref.id)
    }.getOrDefault(false)

    fun item(ref: StoredRef): OutboxItem? = table.item(ref)

    fun item(id: Long): OutboxItem? = table.item(id)

    fun hadSession(session: String): Boolean = table.hadSession(session)

    /** Read from the disk, so it is right even before the first [tick]. */
    fun waitingOrRefused(): List<OutboxItem> = table.unsent()

    /** The pictures of a message that is not sent yet, for the chat and for the draft after [cancel]. */
    fun pictures(item: OutboxItem): List<Attachment> = item.file?.let { name ->
        files.pictures(name.removeSuffix(PDU)).map { Attachment(files.uri(it).toString(), mimeOf(it.name), it.name.substringAfter('-'), it.length()) }
    }.orEmpty()

    /** Sends what is due and closes what was left open by a crash. For the alarm, a start of the app and a restart of the phone. */
    suspend fun tick(failuresBefore: Int = 0) = detached(failuresBefore) {
        lock.withLock {
            table.endOldRetries()
            for (item in table.waiting()) if (isDue(item)) advance(item.id)
            for (item in table.active()) { giveUpLost(item); advance(item.id) }
            matchReports()
        }
        endAbandoned()
        val inUse = table.purge()
        // Nobody can say what the drafts show: then nothing goes.
        runCatching { withTimeout(TELL_TIME) { draftFiles() } }.onSuccess { files.clean(inUse, now(), it) }
    }

    /**
     * A row that says "sending" and is no message of ours: another app left it, or an earlier version after a kill. Android
     * answers within minutes, so after an hour nobody sends it any more, and the user decides.
     */
    private suspend fun endAbandoned() {
        if (!phone.isDefaultApp()) return
        val before = now() - ABANDONED
        val rows = runCatching { sms.stillSending(before) }.getOrDefault(emptyList()).map { StoredRef(Store.SMS, it) } +
            runCatching { mms.stillSending(before) }.getOrDefault(emptyList()).map { StoredRef(Store.MMS, it) }
        // Asked after the rows are read: a message is ours before "Try again" makes it "sending".
        for (row in rows) if (table.item(row) == null && runCatching { if (row.store == Store.SMS) sms.giveUp(row.id, phone::country, ::wentOut) else mms.giveUp(row.id) }.getOrDefault(false)) tell(row, null)
    }

    /** The row [row] of the time [at] is a message of ours, and not another one that got its number later. */
    private fun wentOut(row: Long, at: Long): Boolean = table.item(StoredRef(Store.SMS, row))?.createdAt == at

    suspend fun onSmsSent(id: Long, position: Int, part: Int, attempt: Int, code: Int) = detached {
        lock.withLock {
            table.partSent(id, position, part, attempt, SendResult.ofSms(code, radio.isAirplaneMode()))?.let { finish(id, it) }
        }
    }

    suspend fun onMmsSent(id: Long, attempt: Int, code: Int, answer: ByteArray?) = detached {
        lock.withLock {
            val conf = answer?.let(PduReader::read) as? SendConf
            var verdict = SendResult.ofMms(code, radio.isAirplaneMode())
            if (verdict.ok && conf != null && !conf.accepted) verdict = Verdict(SendError.OTHER)
            val target = table.partSent(id, 0, 0, attempt, verdict, conf) ?: return@withLock
            finish(id, target)
            matchReports()
        }
    }

    suspend fun onDelivered(id: Long, position: Int, part: Int, attempt: Int, status: ReportStatus) = detached {
        lock.withLock { if (table.partDelivered(id, position, part, attempt, status)) publish(id) }
    }

    /** The message centre says that a picture message was delivered to somebody, or not. */
    suspend fun onMmsDelivered(report: MmsReport) = detached {
        lock.withLock { if (!match(report)) table.keepReport(report) }
    }

    /** The report may come before the answer that names the message, or while Android's store cannot be asked. */
    private suspend fun matchReports() {
        for (report in table.reports()) if (match(report)) table.dropReport(report)
    }

    /**
     * False = nobody has this name yet, so the report waits. When it fits several messages, it is
     * thrown away: later, when only one of them is left, it would mark the wrong one. They stay "sent". When it fits none
     * with its name, it waits only for one that is on its way and has no name yet.
     */
    private suspend fun match(report: MmsReport): Boolean {
        // Version 0.3.1 wrote the name only into Android's store.
        val old = runCatching { mms.findSent(report.messageId) }.getOrDefault(emptyList()).mapNotNull { table.item(StoredRef(Store.MMS, it)) }.filter { it.messageId == null }
        val named = (table.named(report.messageId) + old).filter { it.state != DeliveryState.SENDING }.ifEmpty { return false }
        fun fits(item: OutboxItem) = (report.sub < 0 || item.sub == report.sub) && item.places(report.to).isNotEmpty()
        val fitting = named.filter(::fits)
        val mayStillFit = table.active().any { it.kind == Store.MMS && it.state == DeliveryState.SENDING && fits(it) }
        // Without a SIM the name alone does not say which one: the message on its way may get the same name.
        if (mayStillFit && (fitting.isEmpty() || report.sub < 0)) return false
        val item = fitting.singleOrNull() ?: return true
        val status = if (report.delivered) ReportStatus.DELIVERED else ReportStatus.FAILED
        val news = item.places(report.to).count { table.partDelivered(item.id, 0, it, item.targets.first().attempt, status, item.recipients.size) }
        if (news > 0) publish(item.id)
        return true
    }

    /** Where [person] stands among the recipients. A report that names nobody is clear only for a message to one person. */
    private fun OutboxItem.places(person: String): List<Int> {
        if (person.isBlank()) return recipients.indices.filter { recipients.size == 1 }
        if ('@' in person) return recipients.indices.filter { recipients[it].equals(person, ignoreCase = true) }
        val country = phone.country(sub)
        // Two that fit: nobody knows whose report it is, so nobody counts as reached.
        return recipients.indices.filter { recipients[it] == person }.ifEmpty { recipients.indices.filter { sameNumber(recipients[it], person, country) } }.takeIf { it.size == 1 }.orEmpty()
    }

    private suspend fun finish(id: Long, target: Target) {
        // Every part has its answer, and one of them is "no". Only the user may send it again.
        if (target.state == TargetState.SENDING) table.fail(id, target.position, target.error ?: SendError.OTHER)
        publish(id)
    }

    private fun isDue(item: OutboxItem): Boolean {
        val at = item.sendAt ?: return true
        // A short delay must not become a day because the clock was set back.
        return now() >= at || item.phase == Phase.HELD && now() < item.createdAt - CLOCK_JUMP
    }

    /** False = it has to wait. When it is further away than any pause, the clock was set back. */
    private fun isDue(item: OutboxItem, target: Target): Boolean =
        now() >= target.dueAt || target.dueAt - now() > (if (item.scheduled) 60 * MINUTE else MINUTE) + CLOCK_JUMP

    /** Does the next step for this message. Safe to call at any time and any number of times. */
    private suspend fun advance(id: Long) {
        var item = table.item(id) ?: return
        if (item.phase == Phase.CLOSED) return
        if (item.phase != Phase.ACTIVE) {
            // Only for the time that was read here: the user may choose another one in this moment.
            if (!isDue(item) || !table.activate(id, item.sendAt)) return
            item = table.item(id) ?: return
        }
        val waits = item.targets.any { it.state == TargetState.PENDING }
        // Asked at each step and not only at the first: the phone may be switched off for days between two of them.
        val late = item.targets.filter { it.state == TargetState.PENDING && now() - it.dueAt > if (item.scheduled) SCHEDULED_MAX_LATE else MAX_LATE }
        late.forEach { table.fail(id, it.position, SendError.OTHER) }
        if (late.isNotEmpty()) item = table.item(id) ?: return
        if (!phone.isDefaultApp()) { table.failOpen(id, SendError.NOT_DEFAULT_APP); return publish(id) }
        checkAgain.remove(id)
        var fresh = false
        if (item.storeId == null && waits) {
            if (!item.scheduled && !phone.isSimPresent(item.sub)) table.failOpen(id, SendError.NO_SIM)
            fresh = runCatching { save(item) }.getOrElse { table.failOpen(id, SendError.OTHER); false }
            item = table.item(id) ?: return
            if (item.storeId != null) tell(item.ref, StoredRef(Store.OUTBOX, id))
        }
        var askIndex = true
        for (target in item.targets) if (target.state == TargetState.PENDING && isDue(item, target)) {
            if (askIndex && item.storeId != null) when (binned(item.ref)) {
                true -> { table.failOpen(id, SendError.OTHER); break }
                null -> if (fresh) askIndex = false else { checkAgain[id] = now() + MINUTE; break }
                false -> Unit
            }
            handOver(item, target, fresh)
            if (checkAgain.containsKey(id)) break
        }
        publish(id)
    }

    private fun mayClaim(item: OutboxItem, target: Target, fresh: Boolean): Boolean {
        val row = item.storeId ?: return false
        val ours = runCatching {
            if (item.kind == Store.SMS) {
                val current = sms.outgoing(row)
                if (current?.type == Sms.MESSAGE_TYPE_SENT && current.matches(item, allowSent = true)) {
                    table.sentElsewhere(item.id)
                    return false
                }
                current != null && (fresh && current.type != Sms.MESSAGE_TYPE_SENT || current.matches(item, allowSent = false))
            } else isThere(item, row, allowSent = false)
        }.getOrNull()
        if (ours == null) checkAgain[item.id] = now() + MINUTE
        else if (!ours) table.fail(item.id, target.position, SendError.OTHER)
        return ours == true
    }

    private fun handOver(item: OutboxItem, target: Target, fresh: Boolean) {
        // Asked for each person: the role can go while a message to many is on its way.
        if (!phone.isDefaultApp()) { table.fail(item.id, target.position, SendError.NOT_DEFAULT_APP); return }
        // Android would leave the letters out and send to another number.
        if ((if (item.kind == Store.MMS) item.recipients else listOf(target.address)).any { '@' !in it && it.any(Char::isLetter) }) { table.fail(item.id, target.position, SendError.OTHER); return }
        if (!phone.isSimPresent(item.sub)) {
            // After a restart Android needs a moment to list the SIMs, and nobody watches a scheduled message.
            val pause = if (item.scheduled) SIM_PAUSES.getOrNull(target.retries) else null
            if (pause != null) table.postpone(item.id, target.position, now() + pause, countRetry = true) else table.fail(item.id, target.position, SendError.NO_SIM)
            return
        }
        try {
            if (item.kind == Store.MMS) {
                val file = files.file(item.file!!)
                if (!mayClaim(item, target, fresh)) return
                val attempt = table.claim(item.id, target.position, 1, reports = item.recipients.size) ?: return
                radio.sendMms(item.sub, files.uri(file), item.id, attempt)
            } else {
                val parts = radio.split(item.body, item.sub)
                val recent = table.partsSince(now() - MINUTE)
                if (recent > 0 && recent + parts.size > PARTS_PER_MINUTE) { table.postpone(item.id, target.position, now() + MINUTE, countRetry = false); return }
                if (!mayClaim(item, target, fresh)) return
                val attempt = table.claim(item.id, target.position, parts.size) ?: return
                radio.sendSms(item.sub, target.address, parts, item.id, target.position, attempt, item.report)
            }
        } catch (e: SQLException) {
            // Our disk failed, not Android. What stands on it says what comes next.
            throw e
        } catch (_: RuntimeException) {
            // Android refused the call itself (no permission, wrong number), so nothing was sent.
            table.fail(item.id, target.position, SendError.OTHER)
            return
        }
        // Android has it. An error from here on may not say "Not sent": the user would send it twice.
        table.handed(item.id, target.position)
    }

    /** Android answers within seconds. After a restart of the phone the answer never comes; after a crash it may not. */
    private suspend fun giveUpLost(item: OutboxItem) = item.targets.filter { it.state == TargetState.SENDING }.forEach { target ->
        // The last answer is on disk, and the app was killed before it could act on it.
        if ('.' !in target.sent) return@forEach finish(item.id, target)
        val patience = if (!target.handed) UNKNOWN_PATIENCE else if (item.kind == Store.MMS) MMS_PATIENCE else SMS_PATIENCE
        // The clock was set back: the waiting starts again, because nobody can say how long it was.
        if (now() < target.claimedAt - CLOCK_JUMP) table.restartWaiting(item.id, target.position)
        else if (target.boot != phone.bootCount() || now() - target.claimedAt > patience) table.fail(item.id, target.position, SendError.OTHER)
    }

    /** One row in Android's store for each message, also when it goes to several people one by one. */
    private fun save(item: OutboxItem): Boolean {
        var fresh = false
        val thread = item.thread ?: sms.threadId(item.recipients.toSet())
        val storeId = if (item.kind == Store.SMS) {
            val (row, inserted) = sms.saveOutgoing(item.recipients, item.body, item.createdAt, item.sub, thread, item.report, phone.country(item.sub)) { row ->
                // Not only the number: Android gives that of a deleted message to a new one.
                table.item(StoredRef(Store.SMS, row)).let { it != null && it.id != item.id && it.body == item.body && it.createdAt - item.createdAt in -SmsStore.ROUNDING..SmsStore.ROUNDING }
            }
            fresh = inserted
            row
        } else {
            val message = PduReader.read(files.file(item.file!!).readBytes()) as SendReq
            (mms.findOutgoing(message.transactionId) ?: mms.insertOutgoing(message, item.createdAt, item.sub, thread).also { fresh = true }).also { mms.fillOutgoing(it, message) }
        }
        val storedAt = if (item.kind == Store.SMS) runCatching { sms.outgoing(storeId)?.at }.getOrNull() else null
        table.setStored(item.id, storeId, thread, storedAt ?: item.createdAt)
        return fresh
    }

    /** Writes the present state to Android's store and tells the app. When the state is final, the item is closed. */
    private suspend fun publish(id: Long) {
        val item = table.item(id) ?: return
        var state = item.state
        val stored = item.storeId?.let { row -> runCatching {
            val sent = state == DeliveryState.SENT || state == DeliveryState.DELIVERED
            val current = if (item.kind == Store.SMS) sms.outgoing(row) else null
            when {
                item.kind != Store.SMS -> !isThere(item, row, allowSent = sent) || write(item, state, row)
                current == null -> true
                !current.matches(item, allowSent = true) -> {
                    // Leave a replacement row untouched. Keep our failed text available in the outbox.
                    if (state == DeliveryState.FAILED) {
                        table.unbind(id)
                        tell(StoredRef(Store.OUTBOX, id), null)
                    }
                    true
                }
                !sent && current.type == Sms.MESSAGE_TYPE_SENT -> {
                    table.sentElsewhere(id)
                    state = DeliveryState.SENT
                    true
                }
                else -> write(item, state, row)
            }
        }.getOrDefault(false) } ?: true
        val final = state == DeliveryState.SENT || state == DeliveryState.DELIVERED || state == DeliveryState.FAILED
        // Not stored: it stays open, and [settle] comes back to it.
        if (final && stored) {
            table.close(id)
            if (state != DeliveryState.FAILED) item.file?.let { files.deleteAll(it.removeSuffix(PDU)) }
        }
        // Nobody waits for the end of a message that they deleted.
        if (final && told.put(id, state) != state && !(state == DeliveryState.FAILED && isDeleted(item))) runCatching { finished(table.item(id) ?: item) }
        tell(item.ref, null)
    }

    /** False = Android did not take it: another app has the SMS role, or the row is gone. */
    private fun write(item: OutboxItem, state: DeliveryState, storeId: Long): Boolean {
        if (item.kind == Store.MMS) return mms.setOutgoing(storeId, item.file?.removeSuffix(PDU), when (state) { DeliveryState.FAILED -> Mms.MESSAGE_BOX_FAILED; DeliveryState.SENDING -> Mms.MESSAGE_BOX_OUTBOX; else -> Mms.MESSAGE_BOX_SENT }, item.messageId, item.response, state == DeliveryState.DELIVERED)
        val report = if (state == DeliveryState.DELIVERED) Sms.STATUS_COMPLETE else if (item.targets.any { 'F' in it.delivered }) Sms.STATUS_FAILED else null
        return sms.setOutgoing(storeId, item.body, when (state) { DeliveryState.FAILED -> Sms.MESSAGE_TYPE_FAILED; DeliveryState.SENDING -> Sms.MESSAGE_TYPE_OUTBOX; else -> Sms.MESSAGE_TYPE_SENT }, report)
    }

    private fun SmsStore.Outgoing.matches(item: OutboxItem, allowSent: Boolean) =
        matches(item.recipients, item.body, item.createdAt, item.sub, allowSent, phone.country(item.sub))

    /** False = the row is gone. Android gives its number to another message then, so the number alone says nothing. Throws when nobody can say. */
    private fun isThere(item: OutboxItem, storeId: Long, allowSent: Boolean): Boolean = when {
        item.kind == Store.SMS -> sms.outgoing(storeId)?.matches(item, allowSent) == true
        item.file == null -> mms.isRead(storeId) != null
        else -> mms.findOutgoing(item.file.removeSuffix(PDU), allowSent) == storeId
    }

    /** Suppress a failure only when the user actually removed the message. */
    suspend fun isDeleted(item: OutboxItem): Boolean {
        val row = item.storeId ?: return false
        return runCatching { if (item.kind == Store.SMS) sms.isRead(row) == null else mms.isRead(row) == null }.getOrDefault(false) ||
            binned(item.ref) == true
    }

    private suspend fun tell(ref: StoredRef, was: StoredRef?) {
        unsentState.value = table.unsent()
        runCatching { withTimeoutOrNull(TELL_TIME) { changed(ref, was) } }
    }

    /** Builds the whole picture message now: later we may no longer read the picked photo. */
    private suspend fun pack(message: Outgoing): String {
        val limits = radio.mmsLimits(message.sub)
        if (message.recipients.size > limits.maxRecipients) throw TooLargeException()
        val text = message.body.toByteArray(kotlin.text.Charsets.UTF_8)
        // Not an [IOException]: that says that the phone is full.
        val pictures = try { fitter.fitInTime(message.attachments, text.size, limits) } catch (e: IOException) { throw IllegalStateException("an attachment cannot be read", e) }
        val words = if (text.isEmpty()) emptyList() else listOf(PduPart("text/plain", text, Charsets.UTF8, contentId = "text", contentLocation = "text.txt"))
        val content = pictures + words
        val transaction = "M" + UUID.randomUUID().toString().replace("-", "")
        val bytes = PduWriter.write(SendReq(transaction, message.recipients, null, (message.sendAt ?: now()) / 1000, message.report, listOf(smil(content)) + content))
        try {
            pictures.forEach { files.write("$transaction-${it.contentLocation}", it.data) }
            return files.write(transaction + PDU, bytes).name
        } catch (e: NoRoomException) {
            files.deleteAll(transaction)
            throw e
        }
    }

    private fun mimeOf(name: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.')) ?: "application/octet-stream"

    /**
     * Sets the alarm for the next thing to do, and a short timer when it is only seconds away. One caller at a time:
     * else one that saw nothing to do could switch off the alarm that another one has just set.
     * [change] = one more or one less job is at work. While there is one, an alarm stands behind it in case of a kill.
     */
    @Synchronized
    private fun settle(change: Int = 0) {
        busy += change
        timer?.cancel()
        val (planned, scheduled) = try {
            unsentState.value = table.unsent()
            nextStep()
        } catch (_: SQLException) {
            now() to true // Our database cannot be read. Nobody knows what waits in it.
        }
        // After a failure not at once: on a full disk the same step would fail again and again.
        val next = planned?.coerceAtLeast(now() + if (failures == 0) 1 else pauseAfter(failures - 1))
        // Something is at work and plans again when it ends, so this one comes only when the app dies in it.
        if (busy > 0) return alarm.set(now() + pauseAfter(failures), failures + 1)
        alarm.set(next ?: return alarm.cancel(), failures, scheduled)
        // The last job plans what comes next. A timer before that would start one round after the other.
        val pause = next - now()
        if (pause <= MINUTE) timer = scope.launch { delay(pause); tick() }
    }

    /** The earliest wake-up, and whether any scheduled message still needs a fallback alarm. */
    private fun nextStep(): Pair<Long?, Boolean> {
        val waiting = table.waiting()
        val active = table.active()
        val open = active.flatMap { item ->
            val steps = item.targets.mapNotNull { target ->
                when (target.state) {
                    TargetState.PENDING -> checkAgain[item.id] ?: if (isDue(item, target)) now() else target.dueAt
                    TargetState.SENDING -> target.claimedAt + if (!target.handed) UNKNOWN_PATIENCE else if (item.kind == Store.MMS) MMS_PATIENCE else SMS_PATIENCE
                    else -> null
                }
            }
            // The result is final, but Android's store refused it. Without the SMS role it waits for [tick] when the role is back.
            if (steps.isNotEmpty() || !phone.isDefaultApp()) steps
            else listOf(now() + (now() - item.targets.maxOf { maxOf(it.claimedAt, item.createdAt) }).coerceIn(MINUTE, 60 * MINUTE))
        }
        return (waiting.mapNotNull { it.sendAt } + open).minOrNull() to (waiting.any { it.scheduled } || active.any { it.scheduled })
    }

    /** The work goes on when the screen that asked for it is closed. The next alarm is right afterwards, whatever happened. */
    private suspend fun <T> detached(failuresBefore: Int = 0, block: suspend () -> T): T = scope.async {
        try {
            synchronized(this@Outbox) { failures = maxOf(failures, failuresBefore) }
            settle(+1)
            block().also { synchronized(this@Outbox) { failures = 0 } }
        } catch (e: SQLException) {
            synchronized(this@Outbox) { failures++ }
            throw e
        } finally {
            settle(-1)
        }
    }.await()

    companion object {
        const val MINUTE = 60_000L
        /** Android asks the user after 30 in one minute. */
        const val PARTS_PER_MINUTE = 25
        const val SMS_PATIENCE = 10 * MINUTE
        const val MMS_PATIENCE = 20 * MINUTE
        const val UNKNOWN_PATIENCE = MINUTE
        const val CLOCK_JUMP = MINUTE
        /** Longer than any patience above. */
        const val ABANDONED = 60 * MINUTE
        /** "I am at the door" makes no sense hours later: after this the user decides. */
        const val MAX_LATE = 60 * MINUTE
        const val SCHEDULED_MAX_LATE = 24 * 60 * MINUTE
        /** How long a scheduled message waits for its SIM: about six hours. */
        private val SIM_PAUSES = listOf(1, 5, 15, 30, 60, 60, 60, 60, 60).map { it * MINUTE }
        private const val PDU = ".pdu"
        private const val TELL_TIME = 3_000L
    }
}
