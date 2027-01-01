package com.dhananjaytech.messages.chat.fresh

import android.content.Context
import androidx.core.content.edit
import com.dhananjaytech.messages.chat.write.Choice
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.settings.LockScope
import org.json.JSONArray
import org.json.JSONObject

/**
 * Everything that stands on a "New message" page. [session] = the id of this message for its whole life, [page] = the page
 * that has or had it. [people] = their numbers: the names are looked up again. [query] = what is in the "To" field and is nobody yet. [under] = the locks that its first words came from.
 */
internal data class Written(
    val session: String, val page: String, val people: List<String>, val query: String, val draft: Draft, val choice: Choice?, val under: Set<LockScope>, val at: Long,
    /** The addresses of the files that another app shared and that have no copy yet. */
    val uncopied: Set<String> = emptySet(),
) {
    val hasContent: Boolean get() = draft.body.isNotBlank() || draft.attachments.isNotEmpty()
}

/**
 * What is being written on "New message", in a private file of the app: a notification, the lock or the end of the app must
 * not lose it. A page that Android makes again has the same id and finds its words with [of]. The words of a page that went
 * away unasked wait for the next empty "New message", see [loose]. They stay one message with its people, SIM, time and
 * files, and nobody moves them into a chat: only the user does, with Back.
 */
internal class Unfinished(context: Context) {
    private val file = context.applicationContext.getSharedPreferences("new-message", Context.MODE_PRIVATE)

    private fun all(): List<Written> = file.all.values.mapNotNull { text -> runCatching { read(text as String) }.getOrNull() }

    fun of(page: String): Written? = all().firstOrNull { it.page == page }

    fun keep(written: Written) = file.edit { putString(written.session, write(written)) }

    fun drop(session: String) = file.edit { remove(session) }

    /** The newest message that no page has. One from a locked place waits until [isClosed] says that its lock is open. */
    fun loose(isClosed: (LockScope) -> Boolean): Written? =
        all().filter { it.session !in open && it.hasContent && it.under.none(isClosed) }.maxByOrNull { it.at }

    fun stored(session: String): Written? = file.getString(session, null)?.let { runCatching { read(it) }.getOrNull() }

    /** Files that come when their page is gone. They join their message wherever it is now. A message that was sent or thrown away takes none. */
    fun late(session: String, files: List<Attachment>) {
        val page = open[session]
        if (page != null) return page.place(files)
        val old = stored(session) ?: return
        val new = old.copy(draft = old.draft.copy(attachments = old.draft.attachments + files))
        if (new.hasContent) keep(new) else drop(session)
    }

    /** Puts our copy of a shared file in the place of [file]. False: the message has it no more. */
    fun swap(session: String, file: Attachment, copy: Attachment): Boolean {
        val page = open[session]
        if (page != null) return page.swap(file, copy)
        val old = stored(session)?.takeIf { file in it.draft.attachments } ?: return false
        keep(old.copy(draft = old.draft.copy(attachments = old.draft.attachments.map { if (it == file) copy else it }), uncopied = old.uncopied - file.uri))
        return true
    }

    companion object {
        /** The messages that have a page now, by session. Only for the main thread. */
        val open = HashMap<String, NewMessageModel>()

        private fun write(it: Written): String = JSONObject()
            .put("session", it.session).put("page", it.page)
            .put("people", JSONArray(it.people))
            .put("query", it.query).put("body", it.draft.body).putOpt("sim", it.draft.simId?.value).putOpt("choice", it.choice?.write())
            .put("files", JSONArray(it.draft.attachments.map { one -> JSONObject().put("uri", one.uri).put("mime", one.mime).putOpt("name", one.name).putOpt("size", one.sizeBytes) }))
            .put("under", JSONArray(it.under.map { lock -> lock.name })).put("at", it.at)
            .put("uncopied", JSONArray(it.uncopied))
            .toString()

        private fun read(text: String): Written {
            val all = JSONObject(text)
            fun JSONObject.text(name: String) = if (has(name)) getString(name) else null
            fun list(name: String) = all.getJSONArray(name).let { list -> List(list.length(), list::getJSONObject) }
            return Written(
                all.getString("session"), all.getString("page"),
                all.getJSONArray("people").let { people -> List(people.length(), people::getString) },
                all.getString("query"),
                Draft(
                    all.getString("body"), list("files").map { Attachment(it.getString("uri"), it.getString("mime"), it.text("name"), if (it.has("size")) it.getLong("size") else null) },
                    if (all.has("sim")) SimId(all.getInt("sim")) else null,
                ),
                all.text("choice")?.let(Choice::read), all.getJSONArray("under").let { locks -> List(locks.length()) { LockScope.valueOf(locks.getString(it)) }.toSet() }, all.getLong("at"),
                all.optJSONArray("uncopied")?.let { files -> List(files.length(), files::getString) }.orEmpty().toSet(),
            )
        }
    }
}
