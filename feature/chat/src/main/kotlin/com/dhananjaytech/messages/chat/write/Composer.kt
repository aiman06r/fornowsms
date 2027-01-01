package com.dhananjaytech.messages.chat.write

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.SendCost
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimId

/** The message that is being written: text, files, SIM and a chosen time. */
@Stable
internal class Composer(text: String = "") {
    val box = TextFieldState(text)
    val files = mutableStateListOf<Attachment>()

    /** The SIM the user tapped. Null = the SIM of the user's rules. */
    var pickedSim by mutableStateOf<SimId?>(null)

    /** Null = send now. */
    var sendAt by mutableStateOf<Long?>(null)

    /** The chosen time went by while the user was writing. The message was meant for later, so it needs a new time and does not go out. */
    fun timePassed(now: Long): Boolean = sendAt.let { it != null && it <= now }

    /** Grows with each send, for the arrow that flies off. */
    var sends by mutableIntStateOf(0)

    /** The files that another app shared, by our copy that took their place. For the user it is the same file. */
    private val originals = HashMap<Attachment, Attachment>()
    private fun chosenFiles(): List<Attachment> = files.map { originals[it] ?: it }

    /** Files that another app shared and that could not be copied: that app may take them back at any time. */
    val uncopied = mutableStateListOf<Attachment>()

    /** Puts our [copy] in the place of [file]. False: the message has it no more. */
    fun swap(file: Attachment, copy: Attachment): Boolean {
        val at = files.indexOf(file)
        if (at < 0) return false
        originals[copy] = file
        if (copy in files) files.removeAt(at) else files[at] = copy
        return true
    }

    /** What did not fit on the phone at "send". */
    private var unsent by mutableStateOf<Pair<String, List<Attachment>>?>(null)

    /** True from a send that failed because the phone is full until the user changes the message or sends it. */
    val phoneFull: Boolean get() = unsent.let { it != null && box.text.contentEquals(it.first) && chosenFiles() == it.second }

    fun didNotFit() {
        unsent = text to chosenFiles()
    }

    val text: String get() = box.text.toString()
    val hasContent: Boolean get() = box.text.isNotBlank() || files.isNotEmpty()

    /** What the screen says now about a message to several people: true = one group MMS, false = one SMS to each, null = nothing. */
    var saysMms: Boolean? = null

    /** The user's choice for several people on this page. Null = as the setting says; the setting itself stays as it is. */
    private var asGroup by mutableStateOf<Boolean?>(null)

    /** The time and the way to several people, as far as the user chose them. */
    var choice: Choice?
        get() = Choice(sendAt, asGroup).takeIf { it.sendAt != null || it.asGroup != null }
        set(value) {
            sendAt = value?.sendAt
            asGroup = value?.asGroup
        }

    fun swapGroupMms() {
        asGroup = saysMms != true
    }

    /** Grows when a draft comes in by itself and changes the text or the files. */
    private var came = 0

    /** What the page shows before a sheet covers it. [sim] is null while the user has to choose one. */
    fun seen(sim: Sim?): Seen = Seen(saysMms, came, chosenFiles(), sim?.id)

    /** False when something else would go out than the page showed [before] a sheet came over it: another way or SIM, a draft that came in since, or other files. */
    fun stillAs(before: Seen, with: Sim): Boolean =
        came == before.came && chosenFiles() == before.files && (before.saysMms == null || saysMms == null || saysMms == before.saysMms) && (before.sim == null || before.sim == with.id)

    class Seen(val saysMms: Boolean?, val came: Int, val files: List<Attachment>, val sim: SimId?)

    /** [cost] with the user's choice, where there is one to make. */
    fun chosen(cost: SendCost, people: Int): SendCost = if (people < 2 || cost.fixedMms) cost else cost.copy(asMms = asGroup ?: cost.asMms)

    fun set(text: String) = box.setTextAndPlaceCursorAtEnd(text)

    /** Adds a ready reply or a returned message without losing what is already written. */
    fun put(added: String) = set(if (box.text.isBlank()) added else text.trimEnd() + " " + added)

    fun draft(): Draft? = if (!hasContent) null else Draft(text, files.toList(), pickedSim)

    /** Puts a draft that came from outside (Undo, Cancel) before anything typed since. */
    fun take(draft: Draft) {
        val typed = text
        val had = text to files.toList()
        if (draft.body.isNotBlank()) set(if (typed.isBlank() || typed == draft.body) draft.body else draft.body + "\n" + typed)
        draft.attachments.forEach { if (it !in files) files += it }
        if (pickedSim == null) pickedSim = draft.simId
        if (text to files.toList() != had) came++
    }

    fun clear() {
        unsent = null
        set("")
        files.clear()
        uncopied.clear()
        sendAt = null
    }

    /**
     * The SIM that Send will use, or null when the user must choose. A SIM that the user picked, for this message or as the
     * [own] one of the chat, and that is gone, is never replaced by another one: not even by the only one.
     */
    fun sim(rule: Sim?, sims: List<Sim>, own: SimId? = null): Sim? {
        val picked = pickedSim ?: own
        return if (picked != null) sims.firstOrNull { it.id == picked } else rule?.let { r -> sims.firstOrNull { it.id == r.id } } ?: sims.singleOrNull()
    }
}
