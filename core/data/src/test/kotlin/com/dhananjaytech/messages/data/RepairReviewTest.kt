package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.data.repo.RealSettings
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.HomeContent
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.OtpAutoDelete
import com.dhananjaytech.messages.model.settings.SettingsCodec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The findings of a code review of the repairs, by their numbers. */
class RepairReviewTest : DataTest() {
    private val friend = "+919876500001"
    private suspend fun undo() = data.undo.undo(assertNotNull(data.undo.pending.value).id)
    private fun shown() = rows("SELECT body FROM message WHERE binned = 0 ORDER BY body")
    private fun binned() = rows("SELECT body FROM message WHERE binned = 1 ORDER BY body")
    private fun pictures() = phone.db.rawQuery("SELECT COUNT(*) FROM mms", null).use { it.moveToFirst(); it.getInt(0) }
    private suspend fun until(what: String, test: suspend () -> Boolean) = try { withTimeout(8_000) { while (!test()) delay(20) } } catch (e: kotlinx.coroutines.TimeoutCancellationException) { throw AssertionError(what) }
    private suspend fun delete(words: String) = data.messages.apply(setOf(texts(chat(friend)).single { it.body == words }.id), MessageAction.DELETE)
    /** By the time and by the user. */
    private val ways = listOf<Pair<String, suspend () -> Unit>>("the bin time is over" to { data.cleanUp.purge() }, "delete for good" to { data.messages.emptyBin() })

    // ---- 1 and 5: only the message that was deleted is erased

    @Test fun s01_whatHasTheIdOfADeletedPictureNowIsNotErased() = test {
        val thread = phone.thread(friend)
        val others = listOf(
            "other bytes" to { id: Long -> phone.db.rawQuery("SELECT _id FROM part WHERE mid = $id AND ct LIKE 'image%'", null).use { it.moveToFirst(); phone.files[it.getLong(0)] = "another photo".encodeToByteArray() } },
            "another file more" to { id: Long -> phone.db.execSQL("INSERT INTO part(mid, ct, name) VALUES($id, 'image/jpeg', 'photo.jpg')") },
            "another SIM" to { id: Long -> phone.db.execSQL("UPDATE mms SET sub_id = 2 WHERE _id = $id") },
            "another sender" to { id: Long -> phone.db.execSQL("UPDATE addr SET address = '+919876500002' WHERE mid = $id") },
            "other words" to { id: Long -> phone.db.execSQL("UPDATE part SET text = 'other' WHERE mid = $id AND ct = 'text/plain'") },
        )
        for ((way, empty) in ways) for ((what, change) in others) {
            val at = clock.time / 1000
            phone.mms(friend, "stays", at + 1, thread)
            val id = phone.mms(friend, "look", at, thread)
            data.syncer.sync()
            delete("look")
            assertEquals(listOf("look"), binned())
            change(id)
            data.syncer.sync()
            later(40 * DAY)
            empty()
            assertEquals(2, pictures(), "$way, $what")
            assertEquals(emptyList(), binned(), "$way, $what")
            assertEquals(listOf(if (what == "other words") "other" else "look", "stays").sorted(), shown().sorted(), "$way, $what")
            for (table in listOf("mms", "part", "addr")) phone.db.execSQL("DELETE FROM $table")
            repeat(3) { data.syncer.sync(); clock.time += 6 * MIN }
            assertEquals(0, total())
        }
    }

    @Test fun s01_whatIsStillTheSameIsErased() = test {
        val thread = phone.thread(friend)
        for ((way, empty) in ways) {
            phone.mms(friend, "", clock.time / 1000, thread)
            phone.sms(friend, "text", clock.time + 1)
            data.syncer.sync()
            data.conversations.apply(setOf(chat(friend).id), ConversationAction.DELETE)
            later(40 * DAY)
            empty()
            assertEquals(0 to 0, pictures() to phone.count(), way)
            assertEquals(0, total(), way)
        }
    }

    /** The store was rebuilt: another id, and all that can be seen from outside is the same. */
    @Test fun s01_aDeletionGoesOnlyToAPictureWithTheSameBytes() = test {
        val thread = phone.thread(friend)
        for (words in listOf("look", "")) for (atOnce in listOf(true, false)) for (same in listOf(true, false)) {
            val case = "'$words', at once: $atOnce, same: $same"
            val at = clock.time / 1000
            val id = phone.mms(friend, words, at, thread)
            phone.mms(friend, "stays", at + 1, thread)
            data.syncer.sync()
            delete(words)
            phone.db.execSQL("DELETE FROM mms WHERE _id = $id"); phone.db.execSQL("DELETE FROM part WHERE mid = $id"); phone.db.execSQL("DELETE FROM addr WHERE mid = $id")
            if (!atOnce) { data.syncer.sync(); clock.time += 6 * MIN; data.syncer.sync(); assertEquals(1, total(), case) }
            // Something newer first, or the picture would get the old id again.
            phone.mms(friend, "newer", at + 2, thread)
            phone.mms(friend, words, at, thread, bytes = if (same) "a photo" else "another photo")
            data.syncer.sync()
            assertEquals(if (same) listOf(words) else emptyList(), binned(), case)
            for (table in listOf("mms", "part", "addr")) phone.db.execSQL("DELETE FROM $table")
            repeat(3) { data.syncer.sync(); clock.time += 6 * MIN }
            data.db.openHelper.writableDatabase.execSQL("DELETE FROM mark")
            clock.time += DAY
        }
    }

    @Test fun s05_aLaterTextOnTheOtherSimWithTheSameIdIsNotErased() = test {
        val id = phone.sms(friend, "OK", NOW - MIN, incoming = false, sim = 1)
        data.syncer.sync()
        delete("OK")
        phone.db.execSQL("UPDATE sms SET sub_id = 2, date = ${NOW + MIN}, date_sent = 0 WHERE _id = $id")
        data.syncer.sync()
        later(40 * DAY)
        data.cleanUp.purge()
        assertEquals(1, phone.count())
        assertEquals(listOf("OK"), shown())
        assertEquals(listOf("2"), rows("SELECT sim FROM message"))
    }

    @Test fun s01_aMessageThatCannotBeReadAgainLeavesTheBin() = test {
        val id = phone.sms(friend, "bye", NOW)
        data.syncer.sync()
        delete("bye")
        later(40 * DAY)
        phone.broken += id
        data.cleanUp.purge()
        phone.broken.clear()
        assertEquals(1, phone.count())
        assertEquals(listOf("bye"), shown())
        assertEquals(1, inbox().size)
    }

    // ---- 2: without a stored lock nothing moves out of a locked chat

    /** The store writes a new file beside the old one first. A folder with something in it stands in its way. */
    private fun full(on: Boolean) { File(settingsFile.path + ".tmp").let { if (on) File(it, "x").mkdirs() else it.deleteRecursively() } }
    private suspend fun locks() = data.settings.settings.value.lock.chats.map { it.value }.toSet()
    private suspend fun lockedBank() {
        phone.sms("VM-HDFCBK-S", "Rs.10 debited XX1234 to Ravi first", NOW)
        phone.sms("VM-HDFCBK-S", "Rs.10 debited XX1234 to Ravi second", NOW - MIN)
        data.syncer.sync()
        data.settings.update { it.copy(lock = it.lock.copy(chats = setOf(ConversationId("hdr:HDFCBK/money"))).with(LockScope.CHOSEN_CHATS, true)) }
        until("locked") { data.lock.isClosed(LockScope.CHOSEN_CHATS) }
    }
    private suspend fun told() = inbox().mapNotNull { it.last?.body }.filter { it.isNotEmpty() } + inbox().flatMap { bodies(it) }

    @Test fun s02_aMoveByTheUserWaitsForItsLock() = test {
        lockedBank()
        val rule = SortRule("r", CategoryId.OFFERS, listOf(RuleCondition.BodyContains("first")))
        full(true)
        runCatching { data.categories.saveRule(rule) }
        restart()
        data.settings.loaded()
        assertEquals(emptyList(), told(), "after the process ended")
        assertEquals(listOf("hdr:HDFCBK/money"), inbox().map { it.id.value })
        full(false)
        data.categories.saveRule(rule)
        assertEquals(setOf("hdr:HDFCBK/money", "hdr:HDFCBK/offers"), inbox().map { it.id.value }.toSet())
        assertEquals(setOf("hdr:HDFCBK/money", "hdr:HDFCBK/offers"), locks())
        assertEquals(emptyList(), told())
    }

    @Test fun s02_aNewEngineMovesNothingUntilTheLockIsStored() = test {
        lockedBank()
        intel.version++
        intel.facts = { b -> if ("first" in b) MessageKind.OTP to Detail.Otp("1234", null, null, null) else null }
        full(true)
        restart()
        data.syncer.sync()
        restart()
        data.settings.loaded()
        assertEquals(emptyList(), told(), "after the process ended")
        full(false)
        data.syncer.sync()
        assertEquals(setOf("hdr:HDFCBK/money", "hdr:HDFCBK/otp"), locks())
        assertEquals(setOf("hdr:HDFCBK/money", "hdr:HDFCBK/otp"), inbox().map { it.id.value }.toSet())
        assertEquals(emptyList(), told())
    }

    // ---- 3

    /**
     * The store tells its news late. What it tells must not put an older lock beside the newer settings. A pipe in the
     * place of the copy holds the late one exactly there: it waits until somebody writes into the pipe.
     */
    @Test fun s03_theCopyOfTheLocksIsNeverOlderThanTheSettings() = test {
        fun text(name: String) = SettingsCodec.encode(AppSettings(lock = LockSettings(chats = setOf(ConversationId(name)))))
        repeat(5) { round ->
            val own = File(context.filesDir, "own-${System.nanoTime()}.json")
            val copy = File(own.path + ".lock")
            val pipe = File(own.path + ".pipe")
            own.writeText(text("old"))
            assertEquals(0, ProcessBuilder("mkfifo", pipe.path).start().waitFor())
            assertEquals(0, ProcessBuilder("ln", pipe.path, copy.path).start().waitFor())
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val settings = RealSettings(own, scope)
            delay(300)
            val before = File(own.path + ".before").apply { writeText(text("old")) }
            assertTrue(before.renameTo(copy))
            val save = scope.async { settings.save { it.copy(lock = it.lock.copy(chats = setOf(ConversationId("new")))) } }
            withTimeoutOrNull(500) { save.join() }
            pipe.writeText("nothing")
            save.await()
            val end = System.nanoTime() + 300_000_000
            while (System.nanoTime() < end) assertEquals(setOf(ConversationId("new")), SettingsCodec.decode(copy.readText())!!.lock.chats, "round $round")
            scope.coroutineContext.job.cancelAndJoin()
        }
    }

    // ---- 4

    @Test fun s04_aLongerBinTimeCountsAsSoonAsItIsSaved() = test {
        phone.sms(friend, "bye", NOW - MIN)
        data.syncer.sync()
        data.cleanUp.keepFor(30)
        data.conversations.apply(setOf(chat(friend).id), ConversationAction.DELETE)
        later(31 * DAY)
        // Nobody has brought the ends in the bin in line yet.
        data.settings.update { it.copy(bin = it.bin.copy(keepDays = 60)) }
        assertEquals(0, data.cleanUp.purge())
        assertEquals(1, phone.count())
        assertEquals(listOf("bye"), binned())
        later(30 * DAY)
        assertEquals(1, data.cleanUp.purge())
    }

    @Test fun s04_codesStayWhenTheirDeletingIsSwitchedOffMeanwhile() = test {
        phone.sms("VM-HDFCBK-S", "OTP 445566", NOW - 40 * DAY)
        data.syncer.sync()
        data.settings.update { it.copy(otp = it.otp.copy(autoDelete = OtpAutoDelete.entries.first { c -> c.hours != null })) }
        coroutineScope {
            val busy = CompletableDeferred<Unit>()
            val asks = CompletableDeferred<Unit>()
            // The look at the clock takes long enough for another change to wait before the one that deletes.
            statements = object : AbstractMutableCollection<String>() {
                override val size = 0
                override fun iterator() = mutableListOf<String>().iterator()
                override fun add(element: String): Boolean { if ("INTO `meta`" in element && asks.complete(Unit)) Thread.sleep(300); return true }
            }
            val other = launch(Dispatchers.IO) { asks.await(); indexer.change { busy.complete(Unit); delay(500); data.settings.update { it.copy(otp = it.otp.copy(autoDelete = OtpAutoDelete.entries.first { c -> c.hours == null })) } } }
            val deleted = async(Dispatchers.IO) { data.cleanUp.deleteOldCodes() }
            other.join()
            statements = null
            assertTrue(busy.isCompleted)
            assertEquals(0, deleted.await())
        }
        assertEquals(listOf("OTP 445566"), shown())
    }

    // ---- 12

    @Test fun s12_onlyWhatAndroidReallyChangedIsUnreadAgain() = test {
        for ((only, unread) in listOf("0" to 0, "body = 'one'" to 1, null to 2)) {
            phone.sms(friend, "one", clock.time)
            phone.sms(friend, "two", clock.time + 1)
            data.syncer.sync()
            data.conversations.apply(setOf(chat(friend).id), ConversationAction.MARK_READ)
            assertEquals(0, chat(friend).unreadCount)
            phone.updatesOnly = only
            undo()
            phone.updatesOnly = null
            assertEquals(unread, phone.count("read = 0"), "$only")
            assertEquals(unread, chat(friend).unreadCount, "$only")
            phone.db.execSQL("DELETE FROM sms")
            repeat(3) { data.syncer.sync(); clock.time += 6 * MIN }
        }
        phone.sms(friend, "three", clock.time)
        data.syncer.sync()
        phone.updatesOnly = "0"
        data.conversations.apply(setOf(chat(friend).id), ConversationAction.MARK_READ)
        assertEquals(1, chat(friend).unreadCount, "marking as read too")
    }

    // ---- 14

    @Test fun s14_anOldCodeIsShownWhenAPageOfNewerOnesHasEnded() = test {
        intel.facts = { b -> Regex("""OTP (\d+) for (\d+)""").find(b)?.let { MessageKind.OTP to Detail.Otp(it.groupValues[1], null, null, NOW + it.groupValues[2].toLong()) } }
        phone.sms("VM-HDFCBK-S", "OTP 111111 for ${60 * MIN}", NOW - MIN)
        repeat(50) { phone.sms("VM-HDFCBK-S", "OTP ${222200 + it} for 700", NOW - 1_000 + it) }
        data.syncer.sync()
        coroutineScope {
            val shown = java.util.concurrent.CopyOnWriteArrayList<String?>()
            val job = launch(Dispatchers.Default) { data.home.content(SimFilter.All).collect { list -> shown += list.filterIsInstance<HomeContent.Code>().singleOrNull()?.otp?.code } }
            until("the newest one: $shown") { shown.lastOrNull() == "222249" }
            clock.time += 800
            until("the old one: $shown") { shown.last() == "111111" }
            job.cancelAndJoin()
        }
    }
}
