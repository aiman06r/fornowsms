package com.dhananjaytech.messages.chat.fresh

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.Loaded
import com.dhananjaytech.messages.chat.common.PeopleFound
import com.dhananjaytech.messages.chat.common.addToDraft
import com.dhananjaytech.messages.chat.common.closed
import com.dhananjaytech.messages.chat.common.people
import com.dhananjaytech.messages.chat.common.quietly
import com.dhananjaytech.messages.chat.common.looksLikeNumber
import com.dhananjaytech.messages.chat.common.sameNumber
import com.dhananjaytech.messages.chat.common.typedNumber
import com.dhananjaytech.messages.chat.common.words
import com.dhananjaytech.messages.chat.talk.swapInDraft
import com.dhananjaytech.messages.chat.write.Choice
import com.dhananjaytech.messages.chat.write.Composer
import com.dhananjaytech.messages.chat.write.DraftChoices
import com.dhananjaytech.messages.design.phone.isPhoneFull
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.Participant
import com.dhananjaytech.messages.model.SendCost
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.settings.LockScope
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A message to people who are still being chosen. */
@OptIn(FlowPreview::class)
internal class NewMessageModel(
    private val graph: AppGraph, to: List<String>, body: String, attachments: List<Attachment>,
    /** Where the message is kept while it is written on this [page]. */
    private val store: Unfinished? = null, private val page: String = "", private val choices: DraftChoices? = null,
    under: Set<LockScope> = emptySet(),
    /** Android makes this page again. It had its first words and files already, so only what is stored counts. */
    again: Boolean = false,
) : ViewModel() {
    val query = TextFieldState()
    val chosen = mutableStateListOf<Participant>()
    val composer = Composer(body).apply { files += attachments.distinct() }
    var problem by mutableStateOf<Int?>(null)

    /** True while the message goes out, or the page is left with it: only one of them happens, once, and nothing changes meanwhile. */
    var busy by mutableStateOf(false)
        private set

    val found: StateFlow<PeopleFound?> = graph.people(snapshotFlow { query.text.toString() }).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val sim: StateFlow<Loaded<Sim?>?> = graph.sims.newMessageSim().map { Loaded(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The group that these people already have. It is only looked up: a new chat is made at "send". */
    private var group by mutableStateOf<ConversationId?>(null)

    /** Grows when the repository has learned how a group talks. It says nothing itself, so [cost] must ask again. */
    private var learned by mutableIntStateOf(0)

    init {
        to.forEach { add(Participant(it)) }
        viewModelScope.launch { snapshotFlow { numbers }.collectLatest(::findGroup) }
        // A link such as sms:+91… brings only the number; show the name when it is a contact.
        name(to)
    }

    /** Looks up who has these [numbers] now. A number stays as it was given: it gets the message. */
    private fun name(numbers: List<String>) {
        if (numbers.isNotEmpty()) viewModelScope.launch {
            numbers.forEach { number ->
                val person = runCatching { graph.contacts.named(number) }.getOrNull() ?: return@forEach
                val at = chosen.indexOfFirst { it.address == number }
                if (at >= 0) chosen[at] = person
            }
        }
    }

    /** The id of the message that is written here. It stays the same when another page goes on with it. */
    private var session = UUID.randomUUID().toString()

    /** The locks that the first words came from. Closed again, they hide the page. */
    var under by mutableStateOf(under)
        private set

    /** The words of an earlier page are here, so that this page may store its own. */
    private var ready = false
    /** Sent, left with Back or thrown away: nothing is kept any more. */
    private var done = false
    /** The page is gone. */
    private var gone = false

    /** True while the outbox cannot say whether the message of this page was sent. Nothing is shown and nothing changes until it can. */
    var waits by mutableStateOf(false)
        private set

    /** Files that the user picked and that are still being read, such as a picture in the cloud. */
    private var coming by mutableIntStateOf(0)
    /** Files that came before the message of this page was read. */
    private var early = emptyList<Attachment>()
    /** The chat that has this message now, or its words. Files that come late go there. */
    private var left: (suspend () -> ConversationId)? = null
    /** What the user chose for a message that went to its chat before anything was in it. It comes there with the first file: without it the file could go out at once, with another SIM. */
    private var behind: Pair<SimId?, Choice?>? = null
    private var work: Job? = null

    val hasContent: Boolean get() = composer.hasContent || coming > 0

    /** The words come from behind a lock that is on. The draft of a chat would show them to everybody. */
    val hidden: Boolean get() = under.any(graph.settings.settings.value.lock::locks)

    /** Files that another app shared and that are being copied: its right to read them ends with the page. */
    private val copies = HashMap<Attachment, Deferred<Attachment?>>()
    /** Files whose copy was not ready when the message went to its chat. The draft there has them with their old address, and gets the copy when it is ready. */
    private var following = emptyList<Attachment>()

    init {
        if (store != null) {
            val fresh = !again && to.isEmpty() && body.isBlank() && attachments.isEmpty()
            if (again || store.of(page) != null) show(null)
            busy = true
            viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
                goOn(store, fresh)
                if (gone) return@launch
                Unfinished.open[session] = this@NewMessageModel
                ready = true
                busy = false
                take(early)
                snapshotFlow { written() }.drop(1).debounce(400).collect { keep() }
            }
        }
        // What was stored has its copies already.
        val shared = if (again) emptyList() else attachments.filter { it in composer.files }
        shared.forEach(::copy)
    }

    /** Makes our copy of a file that another app shared. When that fails the user learns it, and can try again or remove the file. */
    fun copy(file: Attachment) {
        val shared = choices?.shared ?: return
        if (file in copies) return
        val making = shared.copy(file)
        copies[file] = making
        composer.uncopied -= file
        keep()
        run(R.string.chat_file_problem) {
            val copy = making.await()
            // Only then is it known where the message is.
            if (file in following) work?.join()
            val chat = left?.takeIf { file in following }
            copies -= file
            if (copy == null) {
                if (chat != null || file !in composer.files) return@run
                composer.uncopied += file
                problem = R.string.chat_file_problem
            } else {
                var taken = false
                try {
                    taken = if (chat != null) graph.swapInDraft(chat(), file, copy) else if (gone && !busy) store?.swap(session, file, copy) == true else !done && swap(file, copy)
                } finally {
                    if (!taken) shared.drop(listOf(copy))
                }
            }
        }
    }

    /** The user removed [file]. */
    fun stopCopy(file: Attachment) {
        copies.remove(file)?.cancel()
    }

    /** Shows what this page had before; a [fresh] page goes on with a message that lost its page. What the outbox already has never comes back. */
    private suspend fun goOn(store: Unfinished, fresh: Boolean) {
        while (true) {
            val old = store.of(page) ?: (if (fresh) store.loose(graph::closed) else null) ?: return
            val sent = try {
                graph.composer.wasSent(old.session)
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (_: Exception) {
                // Nobody knows, so it is not shown: it could go out twice. A message without a page stays for the next one.
                if (old.page != page) return
                if (!waits) problem = R.string.chat_did_not_work
                waits = true
                delay(1_000)
                continue
            }
            waits = false
            // A file can have come to it while the outbox was asked.
            if (!sent) return show(store.stored(old.session) ?: continue)
            store.drop(old.session)
        }
    }

    private fun show(old: Written?) {
        chosen.clear()
        composer.clear()
        if (old == null) return
        session = old.session
        under = old.under
        chosen += old.people.map { Participant(it) }
        name(old.people)
        query.setTextAndPlaceCursorAtEnd(old.query)
        composer.take(old.draft)
        composer.choice = old.choice
        old.draft.attachments.filter { it.uri in old.uncopied }.forEach(::copy)
    }

    private fun written() =
        Written(session, page, chosen.map { it.address }, query.text.toString(), Draft(composer.text, composer.files.toList(), composer.pickedSim), composer.choice, under, 0,
            composer.files.filter { it in composer.uncopied || it in copies }.mapTo(HashSet()) { it.uri })

    /** Stores what stands here now. Also called when the page leaves the screen. */
    fun keep() {
        if (store == null || !ready) return
        val now = written().copy(at = graph.clock.now())
        // Only a page that is still there has a use for people without words.
        if (!done && (hasContent || !gone && (now.people.isNotEmpty() || now.query.isNotBlank()))) store.keep(now) else store.drop(session)
    }

    private fun finished() {
        done = true
        (copies.keys - following.toSet()).forEach(::stopCopy)
        keep()
    }

    /** "Discard". */
    fun discard() {
        choices?.shared?.drop(composer.files.toList())
        finished()
    }

    /** Files were picked. [attach] follows, however long it takes to read them. */
    fun awaitFiles() {
        coming++
        keep()
    }

    /** Files that the user picked. They may come when the page is already gone. */
    fun attach(files: List<Attachment>) {
        val on = work
        // Not "active": the work of a closed page goes on to its end.
        if (on?.isCompleted == false) {
            // Only then is it known where the message is.
            run(R.string.chat_did_not_work) { on.join(); attach(files) }
            return
        }
        coming = (coming - 1).coerceAtLeast(0)
        place(files)
    }

    /** Files of this message, also from the picker of an earlier page. */
    fun place(files: List<Attachment>) {
        val on = work
        if (on?.isCompleted == false) {
            // On its way to the outbox: what comes now is no part of it, and would go with the box when that is emptied.
            run(R.string.chat_did_not_work) { on.join(); place(files) }
            return
        }
        val chat = left
        when {
            chat != null -> if (files.isNotEmpty()) run(R.string.chat_did_not_work) { bring(files, chat) }
            gone -> store?.run { late(of(page)?.session ?: session, files) }
            else -> take(files)
        }
    }

    private suspend fun bring(files: List<Attachment>, chat: suspend () -> ConversationId) {
        val id = chat()
        val with = behind
        graph.addToDraft(id, Draft("", files, with?.first)) { with?.second?.let { choices?.keep(id, it) } }
        behind = null
    }

    fun take(files: List<Attachment>) {
        if (store != null && !ready && !done) {
            early += files
            return
        }
        composer.files += files
        keep()
    }

    fun swap(file: Attachment, copy: Attachment): Boolean {
        if (!composer.swap(file, copy)) return false
        keep()
        return true
    }

    /** The page went away without the user's word: a notification, a link or the lock. */
    override fun onCleared() {
        gone = true
        if (!ready && !done && early.isNotEmpty()) store?.run { of(page)?.let { late(it.session, early) } }
        // A message on its way decides itself what stays.
        if (!busy) letGo()
    }

    private fun letGo() {
        keep()
        ready = false
        Unfinished.open.remove(session, this)
    }

    fun add(person: Participant) {
        if (!busy) put(person)
    }

    private fun put(person: Participant) {
        if (!isChosen(person.address)) chosen += person
        query.clearText()
    }

    fun isChosen(number: String): Boolean = chosen.any { graph.sameNumber(it.address, number) }

    fun remove(person: Participant) {
        if (!busy) chosen -= person
    }

    /** Enter in the "To" field: a full number is that number, never somebody whose number only contains it or ends the same. A contact lends it a name. Otherwise the only person that fits. */
    fun enter() {
        val text = query.text.toString()
        if (text.isBlank()) return
        val people = found.value?.takeIf { it.query == text }?.people.orEmpty()
        val number = typedNumber(text)
        val one = if (number != null) people.firstOrNull { graph.sameNumber(it.address, number) }?.copy(address = number) ?: Participant(number) else people.singleOrNull()?.takeUnless { looksLikeNumber(text) }
        if (one != null) add(one) else problem = R.string.chat_no_contact
    }

    /** Something in the "To" field that is nobody yet. Sending would leave that person out without a word. */
    private val unknown: Boolean get() = query.text.isNotBlank() && typedNumber(query.text.toString()) == null

    /** A number that is typed but not turned into a chip yet still counts. */
    private fun recipients(): List<String> {
        typedNumber(query.text.toString())?.let { put(Participant(it)) }
        return chosen.map { it.address }
    }

    val hasRecipient: Boolean get() = chosen.isNotEmpty() || typedNumber(query.text.toString()) != null

    /** Everybody who gets it, with a number that is only typed so far. */
    private val numbers: List<String> get() {
        val typed = typedNumber(query.text.toString())?.takeUnless(::isChosen)
        return chosen.map { it.address } + listOfNotNull(typed)
    }
    val people: Int get() = numbers.size

    private suspend fun findGroup(people: List<String>) {
        group = null
        if (people.size < 2) return
        quietly {
            val same = listOf(Folder.INBOX, Folder.ARCHIVE).firstNotNullOfOrNull { folder ->
                graph.conversations.top(ConversationFilter(folder), 500).first().firstOrNull { chat ->
                    chat.kind == ConversationKind.GROUP && chat.participants.size == people.size && people.all { number -> chat.participants.any { graph.sameNumber(it.address, number) } }
                }
            } ?: return@quietly
            // With its draft the repository learns how the group talks; [cost] needs that.
            graph.composer.draft(same.id).first()
            group = same.id
        }
    }

    /** Nothing is missing: it can be sent. */
    val complete: Boolean get() = hasRecipient && composer.hasContent

    fun swapGroupMms() = if (busy) Unit else composer.swapGroupMms()

    fun cost(text: String): SendCost {
        learned
        val to = people.coerceAtLeast(1)
        return composer.chosen(graph.composer.cost(text, composer.files.size, to, group), to)
    }

    fun send(with: Sim, open: (ConversationId) -> Unit) {
        if (!busy && unknown) {
            problem = R.string.chat_no_contact
            return
        }
        if (composer.timePassed(graph.clock.now())) {
            problem = R.string.chat_time_passed
            return
        }
        val people = recipients()
        if (busy || people.isEmpty() || !composer.hasContent) return
        // What stands there at the tap goes out, whatever happens while the chat is looked up.
        val text = composer.text.trimEnd()
        val files = composer.files.toList()
        val at = composer.sendAt
        val asGroup = if (people.size > 1 && files.isEmpty()) composer.saysMms ?: cost(text).asMms else null
        alone(R.string.chat_not_sent) {
            val id = graph.conversations.findOrCreate(people)
            if (asGroup == false) {
                // They have a group that talks by group MMS, and nobody knew it at the tap. Now the screen says so, and the user decides.
                graph.composer.draft(id).first()
                if (graph.composer.cost(text, files.size, people.size, id).fixedMms) {
                    group = id
                    learned++
                    return@alone
                }
            }
            graph.composer.send(SendRequest(id, text, with.id, files, at, fromDraft = false, asGroup = asGroup, to = people, session = session))
            left = { id }
            choices?.shared?.drop(files + composer.files)
            // The page is still there for a moment: a second tap must not send it again.
            composer.clear()
            finished()
            if (!gone) open(id)
        }
    }

    /** Opens a group that already exists and takes the text along. A text from behind a lock stays here and gets the people of the group. */
    fun openGroup(chat: Conversation, open: (ConversationId) -> Unit) {
        if (hidden && hasContent) chat.participants.forEach(::add)
        else alone(R.string.chat_did_not_work) {
            moveTo { chat.id }
            finished()
            if (!gone) open(chat.id)
        }
    }

    /** Leaving with people and text keeps the text as a draft in their chat. */
    fun leave(after: () -> Unit) = alone(R.string.chat_did_not_work) {
        if (hasContent && hasRecipient) {
            val people = recipients()
            moveTo { graph.conversations.findOrCreate(people) }
        }
        finished()
        if (!gone) after()
    }

    /** The time and the group choice go first: a chat that is open takes them with the words. */
    private suspend fun moveTo(chat: suspend () -> ConversationId) {
        // A copy is ready in a moment. One that is not must not hold the user here.
        withTimeoutOrNull(2_000) { copies.values.toList().joinAll() }
        following = composer.files.filter { it in copies }
        val draft = composer.draft()
        left = chat
        if (draft == null) {
            behind = composer.pickedSim to composer.choice
            return
        }
        try {
            val id = chat()
            graph.addToDraft(id, draft) { composer.choice?.let { choices?.keep(id, it) } }
        } catch (failed: Exception) {
            left = null
            following = emptyList()
            throw failed
        }
    }

    private fun alone(words: Int, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        work = run(words, { busy = false; if (gone) letGo() }, block)
    }

    private fun run(words: Int, after: () -> Unit = {}, block: suspend () -> Unit): Job =
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                try {
                    block()
                } catch (stopped: CancellationException) {
                    throw stopped
                } catch (failed: Exception) {
                    if (words == R.string.chat_not_sent && isPhoneFull(failed)) composer.didNotFit() else problem = failed.words(words)
                } finally {
                    after()
                }
            }
        }
}
