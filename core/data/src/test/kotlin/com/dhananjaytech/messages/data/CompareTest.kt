package com.dhananjaytech.messages.data

import android.net.Uri
import androidx.work.WorkManager
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.provider.TelephonyStore
import com.dhananjaytech.messages.model.BlockKind
import com.dhananjaytech.messages.model.BlockRule
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.FailedMessage
import com.dhananjaytech.messages.model.MessageCheck
import com.dhananjaytech.messages.model.UndoKind
import com.dhananjaytech.messages.model.settings.LockScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** When everything is compared with Android's store (review 3, 10.4 and 10.11), what the comparison counts, and smaller requests. */
class CompareTest : DataTest() {
    @Test fun aDeferredOpeningSkipsWaitingPicturesButAnExplicitReadIncludesThem() = test {
        val sender = "+919000000001"
        phone.sms(sender, "newest", NOW)
        data.syncer.sync()
        val opening = data.conversations.conversation(inbox().single().id).first()!!
        indexer.wholeChats = { false }
        data.conversations.markRead(opening.id, opening)
        restart()
        val waiting = phone.mmsWaiting(sender, (NOW - MIN) / 1000)
        data.arrival(Ref(Source.MMS, waiting))
        data.arrival(Ref(Source.SMS, phone.sms(sender, "older", NOW - 2 * MIN)))
        data.conversations.finish()
        assertEquals(1, inbox().single().unreadCount)
        assertTrue(!data.messages.message(data.messageId(Ref(Source.MMS, waiting))).first()!!.read)
        indexer.wholeChats = { false }
        data.conversations.apply(setOf(opening.id), ConversationAction.MARK_READ)
        data.arrival(Ref(Source.MMS, phone.mmsWaiting(sender, (NOW - 3 * MIN) / 1000)))
        data.conversations.finish()
        assertEquals(0, inbox().single().unreadCount)
    }

    @Test fun openingSkipsWaitingPicturesButExplicitMarkReadStillWorks() = test {
        val sender = "+919000000001"
        phone.sms(sender, "hello", NOW - MIN, read = false)
        val first = phone.mmsWaiting(sender, NOW / 1000)
        phone.mmsWaiting(sender, NOW / 1000 + 1)
        data.syncer.sync()
        val opening = data.conversations.conversation(inbox().single().id).first()!!
        data.conversations.markRead(opening.id, opening)
        assertEquals(2, inbox().single().unreadCount)
        phone.mmsArrived(first, "group picture", phone.thread(sender, "+919000000002"))
        val group = data.arrival(Ref(Source.MMS, first))!!
        assertTrue(!group.message.read && group.conversation.id != opening.id)
        data.conversations.markRead(opening.id)
        assertEquals(0, data.conversations.conversation(opening.id).first()!!.unreadCount)
    }

    @Test fun openingAChatExcludesLaterArrivalsEvenWithTheSameOrAnOlderDate() = test {
        val sender = "+919000000001"
        repeat(120) { phone.sms(sender, "before $it", NOW - MIN, read = false) }
        data.syncer.sync()
        val id = inbox().single().id
        val opening = checkNotNull(data.conversations.conversation(id).first())
        phone.sms(sender, "later", NOW, read = false)
        phone.sms(sender, "same date", NOW - MIN, read = false)
        phone.sms(sender, "delayed", NOW - 2 * MIN, read = false)
        data.syncer.sync()
        data.conversations.markRead(id, opening)
        assertEquals(listOf("later", "same date", "delayed"), texts(opening).filterNot { it.read }.map { it.body })
        assertEquals(3, inbox().single().unreadCount)
        assertNull(data.undo.pending.value)
    }

    @Test fun theLockPickerKeepsArchivedChoicesFirstAndShowsEachNameOnce() = test {
        repeat(85) { phone.sms("+9190000" + it.toString().padStart(5, '0'), "sample $it", NOW - it * MIN) }
        data.syncer.sync()
        val before = inbox()
        val archived = before.last()
        data.conversations.apply(setOf(archived.id), ConversationAction.ARCHIVE)
        val names = data.conversations.lockChoices(linkedSetOf(archived.id, before[5].id)).all()
        assertEquals(listOf(before[5].id, archived.id), names.take(2).map { it.id })
        assertEquals(before.size, names.size)
        assertEquals(before.associate { it.id to it.title }, names.associate { it.id to it.title })
        assertEquals(before.dropLast(1).map { it.id }, data.conversations.lockChoices(emptySet()).all().map { it.id })
    }

    private fun signal(uri: Uri) = context.contentResolver.notifyChange(uri, null)
    private suspend fun until(what: String, done: suspend () -> Boolean) = withTimeout(10_000) { while (!done()) delay(20) }.also { println(what) }

    /** Android tells about one SMS three times, and only one of the three names it. */
    @Test fun oneSmsCausesNoComparisonAtOnce() = test {
        phone.sms("+919876500001", "old", NOW - MIN)
        data.start()
        until("first read") { total() == 1 && data.index.value.complete }
        delay(1_500)
        phone.lists = 0
        val id = phone.sms("+919876500001", "new", NOW)
        signal(Uri.withAppendedPath(TelephonyStore.SMS, id.toString()))
        until("the message is here") { total() == 2 }
        signal(TelephonyStore.SMS)
        delay(150)
        signal(TelephonyStore.MMS_SMS)
        delay(2_500)
        assertEquals(0, phone.lists)
        // Our own change comes back as a signal too.
        data.conversations.markRead(inbox().single().id)
        signal(TelephonyStore.SMS)
        delay(2_500)
        assertEquals(0, phone.lists)
        // Another app deletes a message and Android does not say which.
        phone.remove(id)
        signal(TelephonyStore.SMS)
        until("the loss is seen") { total() == 1 }
    }

    @Test fun equalNumbersEndTheComparison() = test {
        repeat(30) { phone.sms("+919876500001", "text $it", NOW - it * MIN, read = it > 3) }
        phone.broken += 7
        data.syncer.sync()
        phone.lists = 0
        assertTrue(data.syncer.sync(onlyIfChanged = true))
        assertEquals(0, phone.lists, "one message cannot be read, and that is known")
        // Read elsewhere: neither the number of messages nor the highest id tells it.
        phone.db.execSQL("UPDATE sms SET read = 1 WHERE _id = 1")
        data.syncer.sync(onlyIfChanged = true)
        assertEquals(2, phone.lists)
        assertEquals(3, inbox().single().unreadCount)
        phone.lists = 0
        clock.time += DAY
        data.syncer.sync(onlyIfChanged = true)
        assertEquals(0, phone.lists)
        data.syncer.sync()
        assertEquals(2, phone.lists)
    }

    /** A big loss is open, its time to look again has come, and Android does not answer. */
    private suspend fun lossWithoutAnAnswer(stop: () -> Unit) {
        repeat(100) { phone.sms("+919876500001", "text $it", NOW - it * MIN) }
        data.syncer.sync()
        phone.db.execSQL("DELETE FROM sms WHERE _id > 40")
        data.syncer.sync()
        assertEquals(100, total())
        clock.time += 31_000
        stop()
        data.start()
        delay(1_500)
        phone.lists = 0; access.asked = 0
        delay(2_000)
    }

    @Test fun aStoreThatDoesNotAnswerIsNotAskedWithoutAPause() = test {
        lossWithoutAnAnswer { phone.mmsBroken = true }
        assertEquals(0, phone.lists, "the next look is 30 seconds later")
        phone.mmsBroken = false
        data.onAccessChanged()
        until("a signal does not wait for that") { phone.lists == 2 }
    }

    @Test fun withoutTheRightToReadNothingIsTriedUntilItComesBack() = test {
        lossWithoutAnAnswer { access.default = false }
        assertEquals(0, access.asked)
        access.default = true
        clock.time += 300_000
        data.onAccessChanged()
        until("the look that was due") { phone.lists >= 2 }
        until("the loss is believed") { total() == 40 || run { clock.time += 300_000; data.syncer.sync(); false } }
    }

    @Test fun theFirstReadGoesOnInTheBackgroundOnceTheRoleIsThere() = test {
        access.default = false
        suspend fun open() = WorkManager.getInstance(context).getWorkInfosForUniqueWork("import").get().size
        data.start()
        until("planned at the start") { open() == 1 }
        WorkManager.getInstance(context).cancelUniqueWork("import").result.get()
        WorkManager.getInstance(context).pruneWork().result.get()
        assertEquals(0, open())
        phone.answersNull = true
        access.default = true
        data.onAccessChanged()
        until("planned again") { open() == 1 }
        phone.answersNull = false
        data.syncer.sync()
        WorkManager.getInstance(context).cancelUniqueWork("import").result.get()
        WorkManager.getInstance(context).pruneWork().result.get()
        data.onAccessChanged()
        delay(500)
        assertEquals(0, open(), "all is read")
    }

    @Test fun theMessageCheckCountsBothSidesAndNamesWhatIsMissing() = test {
        repeat(5) { phone.sms("+919876500001", "text $it", NOW - it * MIN) }
        phone.broken += 2
        assertNull(data.messageCheck.first())
        data.syncer.sync()
        assertEquals(MessageCheck(5, 4, listOf(FailedMessage("sms:2", "+919876500001", NOW - MIN))), data.messageCheck.first())
        val chat = inbox().single().id
        data.settings.update { it.copy(lock = it.lock.copy(scope = LockScope.CHOSEN_CHATS, chats = setOf(chat))) }
        assertNull(data.messageCheck.first()!!.failed.single().sender, "a closed chat is not named")
        data.settings.update { it.copy(lock = it.lock.copy(scope = LockScope.OFF)) }
        phone.broken.clear()
        data.readFailedAgain()
        assertEquals(MessageCheck(5, 5), data.messageCheck.first())
    }

    @Test fun messagesPerTabAndPeopleOnly() = test {
        repeat(3) { phone.sms("+919876500001", "hello $it", NOW - it * MIN) }
        repeat(2) { phone.sms("VM-SHOPPY-P", "sale $it", NOW - it * MIN) }
        phone.sms("+919876500002", "lottery", NOW)
        phone.sms("+919876500003", "bye", NOW)
        phone.sms("+919876500004", "gone", NOW)
        data.syncer.sync()
        data.conversations.apply(setOf(chat("+919876500003").id), ConversationAction.ARCHIVE)
        data.conversations.apply(setOf(chat("+919876500004").id), ConversationAction.DELETE)
        assertEquals(mapOf(CategoryId.PERSONAL to 3, CategoryId.OFFERS to 2, CategoryId.ALL to 5), data.categories.messageCounts().first())
        assertEquals(listOf("+919876500001"), data.conversations.top(ConversationFilter(peopleOnly = true), 10).first().map { it.title }.filter { it != "+919876500002" })
    }

    @Test fun aPatternIsWrittenAsPeopleDialIt() = test {
        phone.sms("+911409876543", "call me", NOW - 2 * MIN)
        phone.sms("1409876543", "me too", NOW - MIN)
        phone.sms("+919000041002", "not me", NOW)
        phone.sms("+14085550123", "nor me", NOW - 3 * MIN)
        data.syncer.sync()
        data.spam.save(BlockRule("p", BlockKind.PATTERN, "140*"))
        assertEquals(listOf("not me", "nor me"), inbox().map { it.last!!.body })
        data.spam.delete("p")
        assertEquals(3, inbox().size)
        data.spam.save(BlockRule("q", BlockKind.PATTERN, "91140*"))
        assertEquals(listOf("not me", "nor me"), inbox().map { it.last!!.body })
    }

    @Test fun muteHasItsOwnUndo() = test {
        phone.sms("+919876500001", "text", NOW)
        data.syncer.sync()
        data.conversations.apply(setOf(inbox().single().id), ConversationAction.MUTE)
        assertEquals(UndoKind.MUTE, data.undo.pending.value!!.kind)
    }
}
