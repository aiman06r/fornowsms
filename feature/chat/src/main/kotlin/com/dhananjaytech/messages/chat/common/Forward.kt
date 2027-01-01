package com.dhananjaytech.messages.chat.common

import com.dhananjaytech.messages.chat.talk.ChatModel
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.unsigned
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal val Message.words: String get() = body.ifBlank { subject.orEmpty() }

/** The words and files of these messages, oldest first, as one draft. The user's own come without [signature]: the new message gets it again. */
internal fun List<Message>.forwarded(signature: String): Draft {
    val ordered = sortedBy { it.at }
    return Draft(
        ordered.map { if (it.outgoing) it.words.unsigned(signature) else it.words }.filter { it.isNotBlank() }.joinToString("\n"),
        ordered.flatMap { it.parts }.filter { !it.mime.startsWith("text/plain") && !it.mime.contains("smil") }.map { Attachment(it.uri, it.mime, it.name, it.sizeBytes) },
    )
}

/** The last draft that came to a chat from another page. Its own page may have written the same words before, and would take them for its own. Only for the main thread. */
internal val broughtDrafts = HashMap<ConversationId, Draft>()

/** Reading a stored draft and writing it back is one step: two pictures can be ready at the same time. */
internal val draftStep = Mutex()

/** Puts [added] under what is already written in a chat, once. The SIM of the draft there stays, unless [added] has one that the user chose. [first] runs directly before it: a page that still reads an empty draft would clear a time that is stored earlier. Nothing is sent. */
internal suspend fun AppGraph.addToDraft(chat: ConversationId, added: Draft, first: () -> Unit = {}) {
    // A text on its way to the outbox takes only its own draft along: with something new in it, all of it would stay and could go out twice.
    while (true) {
        ChatModel.settled(chat)
        // An open page has the newest words, and stores the files with them, also when it closes now.
        if (added.body.isBlank() && ChatModel.take(chat, added, first)) return
        draftStep.withLock { if (!ChatModel.isStoring(chat)) { first(); return add(chat, added) } }
    }
}

private suspend fun AppGraph.add(chat: ConversationId, added: Draft) {
    val old = composer.draft(chat).first()
    val isThere = old != null && (old.body == added.body || old.body.endsWith("\n" + added.body))
    val body = if (isThere) old.body else listOfNotNull(old?.body, added.body).filter { it.isNotBlank() }.joinToString("\n")
    val all = Draft(body, (old?.attachments.orEmpty() + added.attachments).distinct(), added.simId ?: old?.simId)
    if (all == old) return
    broughtDrafts[chat] = all
    composer.saveDraft(chat, all)
}
