package com.dhananjaytech.messages.backup.restore

import com.dhananjaytech.messages.backup.BackupException
import com.dhananjaytech.messages.backup.BackupProblem
import com.dhananjaytech.messages.backup.appdata.AppContent
import com.dhananjaytech.messages.backup.appdata.MessageMarks
import com.dhananjaytech.messages.backup.format.MessageFeed
import com.dhananjaytech.messages.backup.format.MessageVisitor
import com.dhananjaytech.messages.backup.store.KnownMessages
import com.dhananjaytech.messages.backup.store.MessageRef
import com.dhananjaytech.messages.backup.store.MessageStore
import com.dhananjaytech.messages.backup.store.MmsRecord
import com.dhananjaytech.messages.backup.store.PartSource
import com.dhananjaytech.messages.backup.store.SmsRecord
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** How far a restore is. Saved after every group, so it can go on after the app was closed. */
@Serializable
data class RestoreProgress(
    /** Messages of the file that are finished, counted from its start. */
    val position: Int = 0,
    val added: Int = 0,
    val alreadyThere: Int = 0,
    val failed: Int = 0,
    /** Messages that were there without a picture and got it. Also in [alreadyThere]. */
    val filled: Int = 0,
)

/** What a file would do, before anything is written. */
data class MessageCount(
    val messages: Int,
    val new: Int,
    val firstDate: Long?,
    val lastDate: Long?,
    /** Rows that cannot be restored, such as drafts. */
    val skipped: Int,
    /** Messages on the phone that lack a picture which the file has. */
    val fillable: Int,
    /** Of the pictures that would be written, not of all in the file. */
    val pictureBytes: Long,
    val hasMarks: Boolean,
)

/**
 * Adds the messages of a file that are not on the phone yet, and pictures that a message lacks. Never deletes or replaces.
 * Equal messages count: when the file has three and the phone one, two are written.
 */
internal class Restorer(
    private val store: MessageStore,
    private val mergeMarks: suspend (Map<MessageRef, MessageMarks>) -> Unit,
) {
    suspend fun preview(feed: MessageFeed): MessageCount {
        val known = KnownMessages.of(store)
        var messages = 0
        var new = 0
        var skipped = 0
        var fillable = 0
        var pictureBytes = 0L
        var hasMarks = false
        var first: Long? = null
        var last: Long? = null
        fun see(isNew: Boolean, date: Long, marks: MessageMarks) {
            messages++
            if (marks.starred || marks.category != null || marks.correction != null) hasMarks = true
            if (isNew) new++
            first = minOf(first ?: date, date)
            last = maxOf(last ?: date, date)
        }
        feed.read(object : MessageVisitor {
            override suspend fun onSms(sms: SmsRecord) = see(known.take(sms) == null, sms.date, sms.marks)
            override suspend fun onMms(mms: MmsRecord, parts: PartSource) {
                val existing = known.take(mms)
                val fills = existing.lacksPicturesOf(mms)
                if (fills) fillable++
                if (fills || existing == null) pictureBytes += parts.size()
                see(existing == null, mms.date, mms.marks)
            }
            override suspend fun onSkipped() { skipped++ }
        })
        return MessageCount(messages, new, first, last, skipped, fillable, pictureBytes, hasMarks)
    }

    private suspend fun PartSource.size(): Long {
        val buffer = ByteArray(32 * 1024)
        var size = 0L
        while (true) {
            val (_, bytes) = next() ?: return size
            while (bytes != null) { val read = bytes.read(buffer); if (read < 0) break; size += read }
        }
    }

    private fun MessageRef?.lacksPicturesOf(mms: MmsRecord) =
        this?.kind == MessageRef.Kind.MMS && mms.parts.any { it.file != null && !it.cut && it.isFile } && store.lacksPictures(id)

    /** Returns the messages of the phone, new ones included, so that reminders can find theirs. */
    suspend fun restore(
        feed: MessageFeed,
        from: RestoreProgress = RestoreProgress(),
        save: suspend (RestoreProgress) -> Unit,
    ): Pair<RestoreProgress, KnownMessages> {
        mustBeDefaultApp()
        store.removeHalfWrittenMms()
        val run = Run(KnownMessages.of(store), from, save)
        feed.read(run)
        run.flush()
        return run.progress to run.known
    }

    private fun mustBeDefaultApp() {
        // Android ignores what another app writes, without an error. So ask before every group.
        if (!store.canWrite()) throw BackupException(BackupProblem.NOT_DEFAULT_APP)
    }

    private inner class Run(val known: KnownMessages, start: RestoreProgress, private val save: suspend (RestoreProgress) -> Unit) : MessageVisitor {
        var progress = start
            private set
        private val resumeAt = start.position
        private var position = 0
        private var alreadyThere = 0
        private var filled = 0
        private val waiting = mutableListOf<SmsRecord>()
        private val waitingLinks = mutableMapOf<Int, KnownMessages.SmsCopy>()
        private var waitingChars = 0
        private val marks = HashMap<MessageRef, MessageMarks>()

        override suspend fun onApp(name: String, json: String) {
            if (name == AppContent.REMINDERS) AppContent.reminders(json).forEach {
                it.source?.let(known::track)
                it.paidBy?.let(known::track)
            }
        }

        override suspend fun onSms(sms: SmsRecord) {
            // Also for a message before the place of the stop: an equal one after it must not take the same copy.
            val existing = known.take(sms) { if (position >= resumeAt) waitingLinks[waiting.size] = it }
            if (position++ < resumeAt) return
            if (existing != null) { alreadyThere++; mark(existing, sms.marks, isNew = false) }
            else { waiting += sms; waitingChars += sms.body.length }
            // Android passes at most 1 MB between two apps at once.
            if (waiting.size >= GROUP || waitingChars >= GROUP_CHARS || position - progress.position >= SAVE_EVERY) flush()
        }

        override suspend fun onMms(mms: MmsRecord, parts: PartSource) {
            val existing = known.take(mms)
            if (existing != null || position < resumeAt) known.note(mms, existing)
            if (position++ < resumeAt) return
            if (existing != null) {
                if (existing.lacksPicturesOf(mms)) {
                    mustBeDefaultApp()
                    if (store.addPictures(existing.id, parts)) filled++
                }
                alreadyThere++
                mark(existing, mms.marks, isNew = false)
                if (position - progress.position >= SAVE_EVERY) flush()
                return
            }
            position-- // this one is not finished yet
            flush()
            mustBeDefaultApp()
            val id = store.insertMms(mms, parts)
            position++
            val ref = id?.let { MessageRef(MessageRef.Kind.MMS, it) }
            known.note(mms, ref)
            if (ref != null) { known.add(mms, ref, taken = true); mark(ref, mms.marks, isNew = true) }
            flush(added = if (id != null) 1 else 0, failed = if (id == null) 1 else 0)
        }

        override suspend fun onSkipped() = Unit

        /** Not stopped half-way, so that the saved numbers are exact when the user presses stop. */
        suspend fun flush(added: Int = 0, failed: Int = 0) = withContext(NonCancellable) { write(added, failed) }

        private suspend fun write(added: Int, failed: Int) {
            var saved = 0
            if (waiting.isNotEmpty()) {
                mustBeDefaultApp()
                store.insertSms(waiting).forEachIndexed { index, id ->
                    if (id == null) return@forEachIndexed
                    saved++
                    val ref = MessageRef(MessageRef.Kind.SMS, id)
                    waitingLinks[index]?.ref = ref
                    known.add(waiting[index], ref, taken = true)
                    mark(ref, waiting[index].marks, isNew = true)
                }
            }
            val lost = waiting.size - saved
            if (marks.isNotEmpty()) mergeMarks(marks.toMap())
            if (position == progress.position) return
            progress = progress.copy(
                position = position,
                added = progress.added + saved + added,
                alreadyThere = progress.alreadyThere + alreadyThere,
                failed = progress.failed + lost + failed,
                filled = progress.filled + filled,
            )
            waiting.clear(); waitingLinks.clear(); waitingChars = 0; marks.clear(); alreadyThere = 0; filled = 0
            save(progress)
        }

        private fun mark(ref: MessageRef, found: MessageMarks, isNew: Boolean) {
            // A message that the user still has must not disappear into the bin.
            val use = if (isNew) found else found.copy(binnedAt = null)
            if (!use.isEmpty) marks[ref] = use
        }
    }

    private companion object {
        const val GROUP = 200
        const val GROUP_CHARS = 100_000
        const val SAVE_EVERY = 2_000
    }
}
