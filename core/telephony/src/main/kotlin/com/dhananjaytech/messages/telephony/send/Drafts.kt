package com.dhananjaytech.messages.telephony.send

import android.database.SQLException
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.telephony.TelephonyPorts
import com.dhananjaytech.messages.telephony.db.TelephonyDb
import com.dhananjaytech.messages.telephony.db.rows
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * The outbox and the drafts are two databases, so a kill can come between "the message is in the outbox" and "its draft is
 * gone". The outbox therefore notes in the same step what must happen to the draft, and [finish] does it: at once, and
 * after a kill at the next start or when the chat opens. Doing a note twice changes nothing.
 */
class Drafts(
    private val ports: TelephonyPorts,
    private val db: TelephonyDb,
    private val scope: CoroutineScope,
    /** What Android's store has as sent to this chat in the last day: for the time when our own database cannot be opened. */
    private val sentLately: suspend (ConversationId) -> List<String>,
) {
    private val lock = Mutex()

    /** Does what is still open. What cannot be written now stays for the next time. */
    suspend fun finish() = inOrder { settle() }

    /** A draft of the user. What belongs to an earlier message is done before it, so it never removes the new words. */
    suspend fun save(chat: ConversationId, draft: Draft?) = inOrder { settle(); ports.saveDraft(chat, draft) }

    /** The words of an old message that was not sent, for the user to send. What the user has typed stays. */
    suspend fun putBack(chat: ConversationId, draft: Draft) = inOrder { settle(); giveBack(chat, draft) }

    /**
     * True for the words of a message that was sent, while their draft cannot be removed: on a full disk that may take
     * long, and a second tap on "Send" would send them twice.
     */
    suspend fun isSent(chat: ConversationId, draft: Draft): Boolean = withContext(Dispatchers.IO) {
        val notes = try {
            db.readableDatabase.rows("SELECT name, value FROM note WHERE name LIKE 'draft-%' ORDER BY rowid DESC") { it.getString(0) to it.getString(1) }
        } catch (_: SQLException) {
            return@withContext draft.attachments.isEmpty() && runCatching { sentLately(chat) }.getOrDefault(emptyList()).any { same(Draft(it), draft) }
        }
        notes.mapNotNull { (name, value) -> runCatching { read(value) }.getOrNull()?.takeIf { it.first == chat }?.let { name to it.second } }
            // What came back later belongs to the user again.
            .takeWhile { (name, _) -> name.startsWith(SENT) }.any { (_, sent) -> same(sent, draft) }
    }

    /** The SIM does not count, and [sent] may carry a signature. */
    private fun same(sent: Draft, draft: Draft): Boolean {
        val words = draft.body.trimEnd()
        return (sent.body.trimEnd() == words || words.isNotEmpty() && sent.body.startsWith(words + "\n")) && sent.attachments.map { it.uri } == draft.attachments.map { it.uri }
    }

    /** In the order of the calls, off the main thread, and to the end when the page that asked closes. */
    private suspend fun inOrder(block: suspend () -> Unit) =
        scope.async(start = CoroutineStart.UNDISPATCHED) { lock.withLock { withContext(Dispatchers.IO) { block() } } }.await()

    private suspend fun settle() {
        try {
            for ((name, value) in db.readableDatabase.rows("SELECT name, value FROM note WHERE name LIKE 'draft-%' ORDER BY rowid") { it.getString(0) to it.getString(1) }) {
                runCatching { read(value) }.getOrNull()?.let { (chat, draft) -> if (name.startsWith(SENT)) remove(chat, draft) else giveBack(chat, draft) }
                db.dropNote(name)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The disk is full, for example. The message itself is safe, so nobody may hear that it was not sent.
        }
    }

    /** Only the draft that was there at "send"; the user may have begun a new one. */
    private suspend fun remove(chat: ConversationId, sent: Draft) {
        if (ports.draft(chat).first()?.let { same(sent, it) } == true) ports.saveDraft(chat, null)
    }

    /** The user may have begun another text in the meantime. Both stay. */
    private suspend fun giveBack(chat: ConversationId, back: Draft) {
        val newer = ports.draft(chat).first()
        val typed = newer?.body.orEmpty()
        val isThere = back.body.isNotBlank() && (typed == back.body || typed.startsWith(back.body + "\n"))
        val body = if (isThere) typed else listOf(back.body, typed).filter { it.isNotBlank() }.joinToString("\n")
        ports.saveDraft(chat, Draft(body, (back.attachments + newer?.attachments.orEmpty()).distinctBy { it.uri }, back.simId ?: newer?.simId))
    }

    companion object {
        /** Names of the notes, each with the id of the message. */
        const val SENT = "draft-sent:"
        const val BACK = "draft-back:"

        fun write(chat: ConversationId, draft: Draft): String = JSONObject()
            .put("chat", chat.value).put("body", draft.body).putOpt("sim", draft.simId?.value)
            .put("files", JSONArray(draft.attachments.map { JSONObject().put("uri", it.uri).put("mime", it.mime).putOpt("name", it.name).putOpt("size", it.sizeBytes) }))
            .toString()

        private fun read(value: String): Pair<ConversationId, Draft> {
            val note = JSONObject(value)
            val files = note.getJSONArray("files")
            val attachments = List(files.length()) { i ->
                files.getJSONObject(i).run { Attachment(getString("uri"), getString("mime"), if (has("name")) getString("name") else null, if (has("size")) getLong("size") else null) }
            }
            return ConversationId(note.getString("chat")) to Draft(note.getString("body"), attachments, if (note.has("sim")) SimId(note.getInt("sim")) else null)
        }
    }
}
