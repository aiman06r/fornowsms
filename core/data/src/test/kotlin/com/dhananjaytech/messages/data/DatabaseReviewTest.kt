package com.dhananjaytech.messages.data

import android.Manifest
import android.app.Application
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.repo.Cover
import com.dhananjaytech.messages.data.repo.RealLock
import com.dhananjaytech.messages.data.repo.RealSettings
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryOrigin
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.HomeContent
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.settings.CleanUpRule
import com.dhananjaytech.messages.model.settings.LockScope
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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The findings of a code review, by their numbers. */
class DatabaseReviewTest : DataTest() {
    private val friend = "+919876500001"
    private val offers30 = CleanUpRule("c", CategoryId.OFFERS, 30)

    private suspend fun undo() = data.undo.undo(assertNotNull(data.undo.pending.value).id)
    private suspend fun binned() = data.db.messages().allBinned().map { data.db.messages().byRow(it.row)!!.body }
    private suspend fun until(what: String, test: suspend () -> Boolean) = try { withTimeout(8_000) { while (!test()) delay(20) } } catch (e: kotlinx.coroutines.TimeoutCancellationException) { throw AssertionError(what) }

    /** Another change of the index is going on: [first] begins and waits for it, then [then] happens in it. */
    private suspend fun whileBusy(first: List<suspend () -> Unit>, then: suspend () -> Unit) = coroutineScope {
        val busy = CompletableDeferred<Unit>()
        val change = launch(Dispatchers.IO) { indexer.change { busy.complete(Unit); delay(500); then() } }
        busy.await()
        val all = first.map { async(Dispatchers.IO) { it() } }
        change.join()
        all.forEach { it.await() }
    }

    // ---- 1: a deletion goes only with the same message

    @Test fun r01_anotherPictureOfTheSameSecondIsNotErased() = test {
        val thread = phone.thread(friend)
        val first = phone.mms(friend, "", NOW / 1000 - 60, thread)
        phone.mms(friend, "a later one", NOW / 1000, thread)
        data.syncer.sync()
        data.messages.apply(setOf(texts(chat(friend)).single { it.body.isEmpty() }.id), MessageAction.DELETE)
        assertEquals(listOf(""), binned())
        phone.db.execSQL("DELETE FROM mms WHERE _id = $first")
        phone.db.execSQL("DELETE FROM part WHERE mid = $first")
        val other = phone.mms(friend, "", NOW / 1000 - 60, thread, bytes = "another photo")
        assertTrue(other != first)
        data.syncer.sync()
        assertEquals(2, texts(chat(friend)).size, "the other picture is in the inbox")
        later(40 * DAY)
        data.cleanUp.purge()
        assertEquals(1, phone.db.rawQuery("SELECT COUNT(*) FROM mms WHERE _id = $other", null).use { it.moveToFirst(); it.getInt(0) })
    }

    @Test fun r01_theSameWordsOnAnotherSimAreNotDeleted() = test {
        for (atOnce in listOf(true, false)) {
            val at = clock.time - MIN
            val first = phone.sms(friend, "same words", at, sim = 1)
            phone.sms(friend, "later", at + 1)
            data.syncer.sync()
            data.messages.apply(setOf(texts(chat(friend)).single { it.body == "same words" }.id), MessageAction.DELETE)
            phone.remove(first)
            // First it is parked, then its marks are kept in a table.
            if (!atOnce) data.syncer.sync()
            phone.sms(friend, "same words", at, sim = 2)
            data.syncer.sync()
            assertEquals(listOf(2), texts(chat(friend)).filter { it.body == "same words" }.map { it.simId!!.value }, "at once: $atOnce")
            phone.db.execSQL("DELETE FROM sms")
            data.syncer.sync()
            clock.time += DAY
        }
    }

    /** A backup tool writes the messages back without their SIM. They are still the same ones. */
    @Test fun r01_theSameMessageWithoutItsSimStaysInTheBin() = test {
        for (atOnce in listOf(true, false)) {
            val at = clock.time - MIN
            val first = phone.sms(friend, "bye $atOnce", at, sim = 1)
            phone.sms(friend, "stays $atOnce", at + 1)
            data.syncer.sync()
            data.messages.apply(setOf(texts(chat(friend)).single { it.body == "bye $atOnce" }.id), MessageAction.DELETE)
            phone.remove(first)
            if (!atOnce) data.syncer.sync()
            phone.sms(friend, "bye $atOnce", at, sim = -1)
            data.syncer.sync()
            assertTrue("bye $atOnce" in binned())
            assertFalse("bye $atOnce" in bodies(chat(friend)))
        }
    }

    // ---- 2: automatic deleting looks again before it takes something

    private suspend fun oldSales(vararg words: String) {
        words.forEachIndexed { i, word -> phone.sms("VM-SHOP${'A' + i}-P", "old sale $word", NOW - 40 * DAY) }
        phone.sms("+919876500002", "old sale from a person", NOW - 40 * DAY)
        data.syncer.sync()
        data.settings.update { it.copy(cleanUp = it.cleanUp.copy(rules = listOf(offers30))) }
    }

    @Test fun r02_whatTheUserKeepsWhileTheCleanUpBeginsStays() = test {
        oldSales("star", "kept", "gone")
        fun row(word: String) = rows("SELECT `row` FROM message WHERE body LIKE '%$word'").single().toLong()
        whileBusy(listOf({ data.cleanUp.runNow() })) {
            data.db.messages().setStarred(listOf(row("star")), true)
            data.db.messages().unbin(listOf(row("kept")))
            data.db.user().put(com.dhananjaytech.messages.data.db.ChatState("tel:+919876500002", "tel:+919876500002", movedTo = "personal"))
        }
        assertEquals(listOf("old sale gone"), binned())
        assertEquals(listOf("old sale from a person", "old sale kept", "old sale star"), rows("SELECT body FROM message WHERE read = 0 ORDER BY body"), "still unread")
        assertEquals(3, phone.count("read = 0"))
    }

    @Test fun r02_aRuleThatWasSwitchedOffTakesNothing() = test {
        oldSales("one")
        whileBusy(listOf({ data.cleanUp.runNow() })) { data.settings.update { it.copy(cleanUp = it.cleanUp.copy(rules = listOf(offers30.copy(on = false)))) } }
        assertEquals(emptyList(), binned())
    }

    @Test fun r02_whatTheUserRestoresWhileTheCleanUpRunsStaysOutOfTheBin() = test {
        oldSales("kept")
        phone.beforeUpdate = {
            phone.beforeUpdate = null
            runBlocking { indexer.change { val row = data.db.messages().byProvider(Source.SMS, 1)!!.row; data.db.messages().unbin(listOf(row)); indexer.summarise(listOf("hdr:SHOPA/offers")) } }
        }
        data.cleanUp.runInBackground()
        assertFalse("old sale kept" in binned())
    }

    @Test fun r02_aLongerBinTimeCountsForAnEmptyingThatHasBegun() = test {
        phone.sms(friend, "bye", NOW - MIN)
        data.syncer.sync()
        data.cleanUp.keepFor(30)
        data.conversations.apply(setOf(chat(friend).id), ConversationAction.DELETE)
        later(31 * DAY)
        // The list of what must go is asked for while another change is going on, and that change is "keep for 60 days".
        val busy = CompletableDeferred<Unit>()
        val open = CompletableDeferred<Unit>()
        val longer = CoroutineScope(Dispatchers.IO).launch { open.await(); indexer.change { busy.complete(Unit); delay(500); data.db.messages().shiftPurge(30 * DAY, 0) } }
        statements = object : AbstractMutableCollection<String>() {
            override val size = 0
            override fun iterator() = mutableListOf<String>().iterator()
            override fun add(element: String): Boolean { if ("purgeAt <= ?" in element && !open.isCompleted) runBlocking { open.complete(Unit); busy.await() }; return true }
        }
        data.cleanUp.purge()
        longer.join()
        statements = null
        assertTrue(open.isCompleted)
        assertEquals(1, phone.count())
        assertEquals(listOf("bye"), binned())
        later(30 * DAY)
        assertEquals(1, data.cleanUp.purge())
    }

    // ---- 3: settings that cannot be read open no lock

    private inner class Run(file: File, vararg pauses: Long) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val settings = RealSettings(file, scope, pauses)
        val lock = RealLock(settings, scope)
        val cover = Cover(settings, lock)
        suspend fun end() = scope.coroutineContext.job.cancelAndJoin()
    }

    private val own by lazy { File(context.filesDir, "own-${System.nanoTime()}.json") }
    private val secret = ConversationId("tel:$friend")
    private suspend fun run(vararg pauses: Long = longArrayOf(60_000), block: suspend Run.() -> Unit) = Run(own, *pauses).let { try { it.settings.loaded(); it.block() } finally { it.end() } }
    private suspend fun locked() = run { settings.save { it.copy(startDone = true, lock = it.lock.copy(chats = setOf(secret)).with(LockScope.CHOSEN_CHATS, true).with(LockScope.MONEY, true)) }; delay(300) }

    private suspend fun Run.closed(when_: String) {
        assertEquals(setOf(secret.value), withTimeout(3_000) { cover.chats.first() }, when_)
        assertTrue(cover.hides(secret.value), when_)
        assertTrue(withTimeout(3_000) { cover.money.first() }, when_)
        assertFalse(lock.unlocked(LockScope.MONEY).value, when_)
    }

    @Test fun r03_theLocksHoldWhenTheSettingsStayUnreadable() = test {
        locked()
        own.setReadable(false)
        assumeTrue("root reads everything", runCatching { own.readText() }.isFailure)
        run(1, 1) { delay(500); closed("after all tries"); assertFalse(settings.read()); lock.unlock(LockScope.CHOSEN_CHATS); assertEquals(emptySet(), cover.chats.first(), "the user can still open it") }
        // A change that waits puts the damaged file aside and begins a new one.
        run(50, 50) { settings.update { it.copy(startDone = true) }; until("moved aside") { File(own.path + ".bad").exists() && settings.known }; closed("with a new file") }
        run { closed("at the next start") }
    }

    @Test fun r03_theLocksHoldWhenTheSettingsAreDamaged() = test {
        locked()
        own.writeText("no settings")
        run { closed("the file is damaged") }
        run { closed("at the next start"); settings.reset(); until("off") { cover.chats.first().isEmpty() }; delay(300) }
        own.writeText("no settings")
        run { assertEquals(emptySet(), cover.chats.first(), "switched off stays off"); assertFalse(cover.money.first()) }
    }

    @Test fun r03_whoHasNoLockSeesTheMessagesAtOnceWithoutSettings() = test {
        run { settings.update { it.copy(startDone = true) }; delay(300) }
        own.setReadable(false)
        assumeTrue("root reads everything", runCatching { own.readText() }.isFailure)
        run(60_000) { assertEquals(emptySet(), withTimeout(3_000) { cover.chats.first() }); assertFalse(cover.hides(secret.value)) }
    }

    // ---- 4: a locked chat stays locked when it splits

    private suspend fun lock(vararg chats: String) {
        data.settings.update { it.copy(lock = it.lock.copy(chats = chats.mapTo(HashSet(), ::ConversationId)).with(LockScope.CHOSEN_CHATS, true)) }
        data.lock.lockNow()
        until("the lock knows it") { data.lock.isClosed(LockScope.CHOSEN_CHATS) }
    }

    private suspend fun bank(vararg words: String) { words.forEachIndexed { i, word -> phone.sms("VM-HDFCBK-S", "Rs.10 debited XX1234 to Ravi $word", NOW - i * MIN) }; data.syncer.sync() }
    private suspend fun told() = inbox().mapNotNull { it.last?.body }.filter { it.isNotEmpty() } + inbox().flatMap { bodies(it) }

    /** One change that sends the messages of one chat to two others. */
    private fun split() {
        intel.version++
        intel.facts = { b -> when { "first" in b -> MessageKind.OTP to Detail.Otp("1234", null, null, null); "second" in b -> MessageKind.ORDER to Detail.Parcel(null, null, null, Detail.Parcel.Stage.SHIPPED, null, null); else -> null } }
    }

    @Test fun r04_everyPartOfALockedChatIsLocked() = test {
        for (rest in listOf(true, false)) {
            bank(*listOfNotNull("first", "second", if (rest) "third" else null).toTypedArray())
            lock("hdr:HDFCBK/money")
            assertEquals(emptyList(), told())
            split()
            restart()
            data.syncer.sync()
            val chats = inbox().map { it.id.value }.sorted()
            assertEquals(listOfNotNull(if (rest) "hdr:HDFCBK/money" else null, "hdr:HDFCBK/orders", "hdr:HDFCBK/otp"), chats)
            assertEquals(emptyList(), told(), "something stays in the old chat: $rest")
            assertEquals(chats.toSet(), data.settings.settings.value.lock.chats.map { it.value }.toSet())
            intel.facts = { null }
            phone.db.execSQL("DELETE FROM sms")
            data.syncer.sync()
        }
    }

    /** Before the change is on the disk: neither a reader nor a stopped process may meet the new chat without its lock. */
    @Test fun r04_theLockIsThereBeforeTheMessagesMove() = test {
        bank("first", "third")
        lock("hdr:HDFCBK/money")
        val before = ConcurrentHashMap.newKeySet<Boolean>()
        statements = object : AbstractMutableCollection<String>() {
            override val size = 0
            override fun iterator() = mutableListOf<String>().iterator()
            var moved = false
            // A transaction can stand in another one; only the end of the outer one writes.
            var depth = 0
            override fun add(element: String): Boolean {
                if (element.startsWith("UPDATE message SET category = ?, conversation")) moved = true
                if (element.startsWith("BEGIN")) depth++
                if (element.startsWith("END TRANSACTION")) depth--
                if (moved && depth == 1 && element.startsWith("TRANSACTION SUCCESSFUL")) before += ConversationId("hdr:HDFCBK/offers") in data.settings.settings.value.lock.chats && "hdr:HDFCBK/offers" in settingsFile.readText()
                return true
            }
        }
        data.categories.saveRule(SortRule("r", CategoryId.OFFERS, listOf(RuleCondition.BodyContains("first"))))
        statements = null
        assertEquals(setOf(true), before.toSet())
        assertEquals(2, inbox().size)
        assertEquals(emptyList(), told())
    }

    // ---- 13: two corrections at the same time

    private suspend fun payment(body: String = "Rs.100 debited XX1234 to Ravi"): MessageId { val id = phone.sms("VM-HDFCBK-S", body, NOW); data.syncer.sync(); return data.messageId(Ref(Source.SMS, id)) }

    @Test fun r13_onePaymentStandsInOneChatAfterTwoCorrections() = test {
        val id = payment()
        for (name in listOf("food", "rent")) data.categories.save(Category(CategoryId(name), name, CategoryOrigin.SPENDING, 0, name, spendCategory = name))
        whileBusy(listOf({ data.money.setSpendCategory(id, "food") }, { delay(100); data.money.setSpendCategory(id, "rent") })) {}
        assertEquals(1, inbox().size, inbox().toString())
        assertEquals(1, inbox().sumOf { it.unreadCount })
        assertEquals("rent", data.money.spendCategory(id).first())
    }

    @Test fun r13_twoCorrectionsAtOnceBothCount() = test {
        val id = payment()
        whileBusy(listOf({ data.money.correct(id, Correction(amount = Money(7_700)), remember = false) }, { data.money.correct(id, Correction(counterparty = "Asha"), remember = false) })) {}
        assertEquals(Money(7_700) to "Asha", data.money.entry(id).first()!!.let { it.amount to it.counterparty })
    }

    @Test fun r13_undoTakesBackOnlyWhatItsCorrectionWrote() = test {
        val id = payment()
        data.money.correct(id, Correction(amount = Money(7_700), counterparty = "Asha"), remember = false)
        // For example a backup, or another page: something newer than the correction.
        indexer.change { data.db.money().put(com.dhananjaytech.messages.data.db.CorrectionRow(data.db.messages().byProvider(Source.SMS, 1)!!.fingerprint, correctionText(Correction(amount = Money(8_800), counterparty = "Asha", incoming = true)), clock.now())) }
        undo()
        assertEquals(Correction(amount = Money(8_800), incoming = true), data.money.correction(id).first())
    }

    // ---- 14: an open page hears that a payment moved into a locked chat

    @Test fun r14_openMoneyPagesHideWhatMovesIntoALockedChat() = test {
        val id = payment()
        data.money.correct(id, Correction(counterparty = "Asha"), remember = false)
        lock("hdr:HDFCBK/offers")
        coroutineScope {
            val seen = ConcurrentHashMap<String, String>()
            val jobs = mapOf(
                "facts" to data.money.forMessages(setOf(id)), "entry" to data.money.entry(id), "correction" to data.money.correction(id), "accounts" to data.money.accounts, "recent" to data.money.recent(5),
            ).map { (name, flow) -> launch(Dispatchers.Default) { flow.collect { seen[name] = it.toString() } } }
            until("everything is shown: $seen") { seen.size == 5 && seen.values.none { it == "null" || it == "[]" || it == "{}" } }
            data.categories.saveRule(SortRule("r", CategoryId.OFFERS, listOf(RuleCondition.BodyContains("Ravi"))))
            try { until("hidden") { seen.values.all { it == "null" || it == "[]" || it == "{}" } } } catch (e: AssertionError) { throw AssertionError("still shown: ${seen.filterValues { it != "null" && it != "[]" && it != "{}" }.keys}") }
            jobs.forEach { it.cancelAndJoin() }
        }
    }

    @Test fun r14_theOtherMessageAboutAPaymentCountsWhenTheFirstIsDeleted() = test {
        phone.sms("VM-HDFCBK-S", "Rs.100 debited XX1234 to Ravi", NOW - MIN)
        phone.sms("VM-PAYTMB-S", "Rs.100 debited to Ravi", NOW)
        data.syncer.sync()
        val ids = (1L..2L).map { data.messageId(Ref(Source.SMS, it)) }
        val copy = assertNotNull(ids.firstOrNull { data.money.entry(it).first()?.sameAs != null }, "the two are one payment")
        val head = ids.single { it != copy }
        coroutineScope {
            var last: Any? = null
            val job = launch(Dispatchers.Default) { data.money.forMessages(setOf(copy)).collect { last = it[copy]?.entry?.sameAs } }
            until("it belongs to the other one") { last == head }
            data.messages.apply(setOf(head), MessageAction.DELETE)
            until("it counts itself now") { last == null }
            job.cancelAndJoin()
        }
    }

    // ---- 15

    @Test fun r15_undoOfReadCountsOnlyWhenAndroidTookIt() = test {
        phone.sms(friend, "hello", NOW)
        data.syncer.sync()
        data.conversations.apply(setOf(chat(friend).id), ConversationAction.MARK_READ)
        assertEquals(0, chat(friend).unreadCount)
        access.default = false
        undo()
        assertEquals(1, phone.count("read = 1"))
        assertEquals(0, chat(friend).unreadCount)
        access.default = true
        data.conversations.apply(setOf(chat(friend).id), ConversationAction.DELETE)
        access.default = false
        undo()
        assertEquals(1, inbox().size, "out of the bin in any case")
    }

    // ---- 19 and 20: names

    private lateinit var contacts: FakeContacts
    private suspend fun people(vararg people: Pair<String, String>) {
        if (!::contacts.isInitialized) { shadowOf(context as Application).grantPermissions(Manifest.permission.READ_CONTACTS); contacts = FakeContacts.install() }
        contacts.people.clear(); contacts.people.putAll(people)
        data.syncer.refreshContacts()
    }

    private suspend fun find(q: SearchQuery) = data.search.search(q).all().map { it.message.body }.sorted()

    @Test fun r19_aChatThatGoesToTheArchiveLeavesTheOpenSearch() = test {
        phone.sms(friend, "hello one", NOW - MIN)
        phone.sms("+919876500002", "hello two", NOW)
        data.syncer.sync()
        val q = SearchQuery("hello", includeArchive = false)
        coroutineScope {
            var count = -1
            val job = launch(Dispatchers.Default) { data.search.count(q).collect { count = it } }
            until("two") { count == 2 }
            data.conversations.apply(setOf(chat(friend).id), ConversationAction.ARCHIVE)
            until("one hit is left, not $count") { count == 1 }
            job.cancelAndJoin()
        }
        assertEquals(listOf("hello two"), find(q))
    }

    @Test fun r19_theOpenSearchFollowsANewName() = test {
        people(friend to "Asha", "+919876500002" to "Ravi")
        phone.sms(friend, "one", NOW - MIN)
        phone.sms("+919876500002", "two", NOW)
        data.syncer.sync()
        coroutineScope {
            var count = -1
            val job = launch(Dispatchers.Default) { data.search.count(SearchQuery("ash")).collect { count = it } }
            until("one") { count == 1 }
            people(friend to "Asha", "+919876500002" to "Ashwin")
            until("two, not $count") { count == 2 }
            job.cancelAndJoin()
        }
    }

    @Test fun r19_oneLetterAndManyNames() = test {
        people(friend to "कमला", "+919876500002" to "Ravi")
        phone.sms(friend, "one", NOW - MIN)
        data.syncer.sync()
        assertEquals(listOf("one"), find(SearchQuery("क")))
        val many = (0..250).map { "+9198760${10_000 + it}" to "Anu ${1000 + it}" }
        people(*many.toTypedArray())
        many.forEachIndexed { i, (number, _) -> phone.sms(number, "text $i", NOW - i * MIN) }
        data.syncer.sync()
        assertEquals(251, data.search.count(SearchQuery("anu")).first())
        assertEquals(251, find(SearchQuery("anu")).size)
        assertEquals("text 250", data.search.hit(SearchQuery("anu"), 250)!!.message.body)
    }

    @Test fun r20_thePickerFindsTheNameAndTheNumberInEveryScript() = test {
        people(*((0..30).map { "+9198760${10_000 + it}" to "Aaa $it" } + (friend to "Zoya")).toTypedArray())
        assertEquals(listOf("Zoya"), data.contacts.search("zoy", 5).map { it.name })
        for (typed in listOf("9876500001", "98765 00001", "९८७६५००००१", "৯৮৭৬৫০০০০১", "９８７６５００００１")) assertEquals(listOf("Zoya"), data.contacts.search(typed, 5).map { it.name }, typed)
        assertEquals(emptyList(), data.contacts.search("nobody 1", 5).map { it.name }, "a number beside a name is part of the name")
    }

    // ---- 21, 22

    @Test fun r21_aChatWithOnlyADraftIsThereAfterARebuild() = test {
        phone.sms(friend, "hello", NOW)
        data.syncer.sync()
        val words = data.conversations.findOrCreate(listOf("+919876500005"))
        val picture = data.conversations.findOrCreate(listOf("+919876500006"))
        data.drafts.save(words, Draft("not sent yet"))
        data.drafts.save(picture, Draft("", listOf(com.dhananjaytech.messages.model.Attachment("content://picture", "image/jpeg"))))
        assertEquals(setOf("content://picture"), data.drafts.files())
        val before = inbox().map { it.id }.toSet()
        assertEquals(3, before.size)
        data.rebuildIndex()
        assertEquals(before, inbox().map { it.id }.toSet())
    }

    @Test fun r22_theBinOfOneSimSaysWhenItsOwnMessageWasDeleted() = test {
        phone.sms(friend, "new on one", NOW - MIN, sim = 1)
        phone.sms(friend, "old on two", NOW - 5 * MIN, sim = 2)
        data.syncer.sync()
        val all = texts(chat(friend))
        data.messages.apply(setOf(all.single { it.body == "new on one" }.id), MessageAction.DELETE)
        later(DAY)
        data.messages.apply(setOf(all.single { it.body == "old on two" }.id), MessageAction.DELETE)
        suspend fun bin(sim: SimFilter) = data.conversations.top(ConversationFilter(Folder.BIN, sim = sim), 5).first().single()
        assertEquals(NOW + DAY, bin(SimFilter.One(SimId(2))).binnedAt)
        assertEquals(NOW, bin(SimFilter.One(SimId(1))).binnedAt)
        assertEquals(NOW, bin(SimFilter.All).binnedAt)
    }

    // ---- 23

    private suspend fun code() = data.home.content(SimFilter.All).first().filterIsInstance<HomeContent.Code>().singleOrNull()?.otp?.code

    @Test fun r23_theOneCodeThatIsStillGoodIsShown() = test {
        intel.facts = { b -> if ("long" in b) MessageKind.OTP to Detail.Otp("111111", null, null, NOW + 60 * MIN) else null }
        phone.sms("VM-HDFCBK-S", "long OTP 111111", NOW - 30 * MIN)
        repeat(6) { phone.sms("VM-HDFCBK-S", "OTP 22222$it", NOW - 20 * MIN + it) }
        data.syncer.sync()
        assertEquals("111111", code())
    }

    @Test fun r23_theNextGoodCodeFollowsTheOneThatEnds() = test {
        intel.facts = { b -> Regex("""OTP (\d+) for (\d+)""").find(b)?.let { MessageKind.OTP to Detail.Otp(it.groupValues[1], null, null, NOW + it.groupValues[2].toLong()) } }
        phone.sms("VM-HDFCBK-S", "OTP 111111 for ${60 * MIN}", NOW - MIN)
        phone.sms("VM-HDFCBK-S", "OTP 222222 for 700", NOW)
        data.syncer.sync()
        coroutineScope {
            val shown = java.util.concurrent.CopyOnWriteArrayList<String?>()
            val job = launch(Dispatchers.Default) { data.home.content(SimFilter.All).collect { list -> shown += list.filterIsInstance<HomeContent.Code>().singleOrNull()?.otp?.code } }
            until("the new one") { shown.lastOrNull() == "222222" }
            clock.time += 800
            until("the old one: $shown") { shown.last() == "111111" }
            job.cancelAndJoin()
        }
    }
}
