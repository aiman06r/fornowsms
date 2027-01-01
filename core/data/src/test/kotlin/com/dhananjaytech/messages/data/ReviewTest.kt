package com.dhananjaytech.messages.data

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.telephony.TelephonyManager
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.intel.RuleIntel
import com.dhananjaytech.messages.model.BlockKind
import com.dhananjaytech.messages.model.BlockRule
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryOrigin
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.HomeContent
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MmsWaiting
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.UndoKind
import com.dhananjaytech.messages.model.settings.CleanUpRule
import com.dhananjaytech.messages.model.settings.OtpAutoDelete
import com.dhananjaytech.messages.data.repo.UserData
import com.dhananjaytech.messages.data.work.CleanUpWorker
import androidx.work.testing.TestListenableWorkerBuilder
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One test for each defect of the review of 25 December. The number is the number in that review. */
@Config(sdk = [34], application = OwnerApp::class)
class ReviewTest : DataTest() {
    private val school = Category(CategoryId("school"), "School", CategoryOrigin.OWN, 0, "education")
    private val offers30 = CleanUpRule("c", CategoryId.OFFERS, 30)

    private suspend fun upcoming() = data.reminders.reminders(ReminderFilter.UPCOMING).first()
    private suspend fun undo() { data.undo.undo(assertNotNull(data.undo.pending.value).id) }
    private suspend fun arrive(sender: String, body: String, at: Long = clock.time): Message = data.arrival(Ref(0, phone.sms(sender, body, at)))!!.message
    private suspend fun found(text: String) = data.search.search(SearchQuery(text)).all().map { it.message.body }
    private suspend fun cleanUp(vararg rules: CleanUpRule, codes: OtpAutoDelete = OtpAutoDelete.NEVER) =
        data.settings.update { it.copy(cleanUp = it.cleanUp.copy(rules = rules.toList()), otp = it.otp.copy(autoDelete = codes)) }
    private suspend fun until(what: String, test: suspend () -> Boolean) {
        withTimeoutOrNull(15_000) { while (!test()) { shadowOf(android.os.Looper.getMainLooper()).idle(); delay(50) }; true } ?: error("never happened: $what")
    }

    @Test fun r01_onlyAPaymentToTheBillerPaysABill() = test {
        arrive("VM-HDFCBK-S", "Your card bill of Rs.5,001, minimum Rs.200, XX4444 is due on 2026-12-28", NOW - 3 * DAY)
        arrive("VM-HDFCBK-S", "Rs.5,001 debited XX1234 to Ravi", NOW - 2 * DAY)
        arrive("VM-HDFCBK-S", "Rs.300 debited XX1234 to Asha", NOW - 2 * DAY + MIN)
        assertEquals(1, upcoming().size, "the bank wrote both messages, but Ravi got the money")
        arrive("VM-HDFCBK-S", "Rs.5,001 received for your bill of card XX9999", NOW - DAY)
        assertEquals(1, upcoming().size, "another card")
        arrive("VM-HDFCBK-S", "Rs.5,001 received for your bill of card XX4444", NOW)
        assertEquals(0, upcoming().size)
    }

    @Test fun r01_anUncommonAmountIsNotEnough() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 2 * DAY)
        arrive("VM-HDFCBK-S", "Rs.799 debited XX1234 to Ravi", NOW - DAY)
        arrive("VM-HDFCBK-S", "Rs.799 debited XX1234", NOW - DAY + MIN)
        assertEquals(1, upcoming().size)
        data.rebuildIndex()
        assertEquals(1, upcoming().size)
    }

    @Test fun r01_onePaymentPaysOneBill() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-20", NOW - 12 * DAY)
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 2 * DAY)
        val payment = arrive("VM-HDFCBK-S", "Rs.799 debited XX1234 to Airtel", NOW - DAY)
        // It fits both, so it closes neither: the page asks about the older one.
        suspend fun check() = assertEquals(listOf(payment.id, null), upcoming().map { it.maybePaidByMessageId })
        check()
        data.rebuildIndex()
        check()
        data.reminders.setDone(upcoming().first().id, true)
        assertEquals(1, upcoming().size)
        assertNull(upcoming().single().maybePaidByMessageId)
    }

    @Test fun r02_noPermissionDoesNotCrashAndTheRoleStartsTheReading() = test {
        close()
        var denied = false
        val app = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getContentResolver(): ContentResolver = if (denied) throw SecurityException("no READ_SMS") else super.getContentResolver()
        }
        start(app = app)
        denied = true; access.default = false
        data.start()
        phone.sms("+919876500001", "before the role", NOW - MIN)
        delay(500)
        denied = false; access.default = true
        data.onAccessChanged()
        until("reading after the role came") { total() == 1 }
        delay(1_500)
        val values = android.content.ContentValues().apply { put("address", "+919876500001"); put("body", "ping"); put("date", NOW); put("type", 1); put("thread_id", phone.thread("+919876500001")) }
        context.contentResolver.insert(android.net.Uri.parse("content://sms"), values)
        until("the observer is registered again") { total() == 2 }
    }

    @Test fun r03_whatAPersonRestoredIsNotDeletedAgain() = test {
        phone.sms("VM-SHOPPY-P", "old sale", NOW - 40 * DAY)
        phone.sms("VM-SHOPPY-P", "older sale", NOW - 41 * DAY)
        phone.sms("VM-HDFCBK-S", "OTP 123456", NOW - 2 * 60 * MIN)
        data.syncer.sync()
        cleanUp(offers30, codes = OtpAutoDelete.ONE_HOUR)
        assertEquals(2, data.cleanUp.runNow())
        undo()
        assertEquals(1, data.cleanUp.deleteOldCodes())
        val code = inbox(CategoryId.OTP, Folder.BIN).single()
        data.conversations.apply(setOf(code.id), ConversationAction.RESTORE)
        data.rebuildIndex()
        assertEquals(0, data.cleanUp.preview(offers30).first())
        assertEquals(0, data.cleanUp.runNow())
        assertEquals(0, data.cleanUp.deleteOldCodes())
        assertNull(data.cleanUp.nextCodeAt())
        assertEquals(2, inbox().size)
    }

    @Test fun r04_aCorrectionWithoutAPayeeFitsOnlyPaymentsWithoutAPayee() = test {
        val first = arrive("VM-HDFCBK-S", "Rs.100 debited XX1234", NOW - 3 * DAY)
        val other = arrive("VM-HDFCBK-S", "Rs.200 debited XX1234 to Ravi", NOW - 2 * DAY)
        data.money.correct(first.id, Correction(spendCategory = "rent"), remember = true)
        val later = arrive("VM-HDFCBK-S", "Rs.300 debited XX1234 to Asha", NOW - DAY)
        val same = arrive("VM-HDFCBK-S", "Rs.400 debited XX1234", NOW)
        suspend fun spend(m: Message) = data.money.entry(m.id).first()!!.spendCategory
        assertEquals(listOf("rent", "other", "other", "rent"), listOf(first, other, later, same).map { spend(it) })
        data.money.forget(data.money.corrections.first().single().id)
        assertEquals("other", spend(same))
    }

    @Test fun r05_deletingAGroupDeletesEveryCopy() = test {
        val group = phone.thread("+919876500001", "+919876500002")
        phone.sms("+919876500001", "party at 8", NOW, incoming = false, thread = group)
        phone.sms("+919876500002", "party at 8", NOW, incoming = false, thread = group)
        data.syncer.sync()
        val id = inbox().single().id
        data.conversations.apply(setOf(id), ConversationAction.DELETE)
        undo()
        assertEquals(1, texts(inbox().single()).size)
        data.conversations.apply(setOf(id), ConversationAction.DELETE)
        later(31 * DAY)
        data.cleanUp.purge()
        assertEquals(0, phone.count())
        assertEquals(0, total())
    }

    @Test fun r06_aStarredGroupTextIsShownOnce() = test {
        val group = phone.thread("+919876500001", "+919876500002")
        phone.sms("+919876500001", "party at 8", NOW, incoming = false, thread = group)
        phone.sms("+919876500002", "party at 8", NOW, incoming = false, thread = group)
        data.syncer.sync()
        data.messages.apply(texts(inbox().single()).map { it.id }.toSet(), MessageAction.STAR)
        assertEquals(1, data.messages.starred().all().size)
    }

    @Test fun r07_aCodeTheUserMovedStays() = test {
        phone.sms("VM-HDFCBK-S", "OTP 123456", NOW - 5 * 60 * MIN)
        phone.sms("+919876500001", "OTP 111111", NOW - 5 * 60 * MIN)
        phone.sms("+919876500001", "hello, that was my code", NOW - 4 * 60 * MIN)
        data.syncer.sync()
        data.categories.save(school)
        data.conversations.move(setOf(chat("HDFC Bank").id), school.id, always = false)
        cleanUp(codes = OtpAutoDelete.ONE_HOUR)
        assertEquals(0, data.cleanUp.deleteOldCodes())
        assertNull(data.cleanUp.nextCodeAt())
    }

    @Test fun r08_cleanUpNeverTakesAPersonalMessageOrAMovedChat() = test {
        phone.sms("+919876500001", "we meet at the station", NOW - 50 * DAY)
        phone.sms("+919876500001", "big sale", NOW - 40 * DAY)
        phone.sms("+919876500002", "call me", NOW - 40 * DAY)
        phone.sms("VM-HDFCBK-S", "Rs.500 debited XX1234 to Ravi", NOW - 40 * DAY)
        data.syncer.sync()
        assertEquals(CategoryId.OFFERS, chat("+919876500001").category)
        data.conversations.move(setOf(chat("+919876500002").id), CategoryId.OFFERS, always = false)
        data.conversations.move(setOf(chat("HDFC Bank").id), CategoryId.OFFERS, always = true)
        cleanUp(offers30, CleanUpRule("p", CategoryId.PERSONAL, 1))
        assertEquals(1, data.cleanUp.preview(offers30).first())
        assertEquals(1, data.cleanUp.runNow())
        assertEquals(listOf("we meet at the station"), bodies(chat("+919876500001")))
        assertEquals(listOf("call me"), bodies(chat("+919876500002")))
        assertEquals(1, bodies(chat("HDFC Bank")).size)
    }

    @Test fun r08_whatTheEngineWasNotSureAboutStays() = test {
        phone.sms("VM-SHOPPY-P", "maybe a sale", NOW - 40 * DAY)
        phone.sms("VM-SHOPPY-P", "big sale", NOW - 40 * DAY)
        phone.sms("VM-HDFCBK-S", "maybe OTP 123456", NOW - 5 * 60 * MIN)
        data.syncer.sync()
        cleanUp(offers30, codes = OtpAutoDelete.ONE_HOUR)
        assertEquals(1, data.cleanUp.runNow())
        assertEquals(0, data.cleanUp.deleteOldCodes())
        assertEquals(listOf("maybe a sale"), bodies(inbox(CategoryId.OFFERS).single()))
    }

    @Test fun r09_undoPressedInTimeWinsAgainstTheEmptyingOfTheBin() = test {
        for (empty in listOf<suspend () -> Unit>({ data.cleanUp.purge() }, { data.messages.emptyBin() })) {
            phone.sms("+919876500001", "one", clock.time)
            data.syncer.sync()
            data.settings.update { it.copy(bin = it.bin.copy(on = false)) }
            data.conversations.apply(setOf(inbox().single().id), ConversationAction.DELETE)
            clock.time += 11_000
            // The bin is emptied while the undo is on its way.
            phone.beforeUpdate = { phone.beforeUpdate = null; runBlocking { empty() } }
            undo()
            assertEquals(1, phone.count())
            assertEquals(1, inbox().size)
            data.conversations.apply(setOf(inbox().single().id), ConversationAction.DELETE)
            // Pending but not pressed yet: the timer of the bin must wait for it.
            clock.time += 11_000
            assertEquals(0, data.cleanUp.purge())
            data.undo.dismiss(data.undo.pending.value!!.id)
            assertEquals(1, data.cleanUp.purge())
            assertEquals(0, phone.count())
        }
    }

    @Test fun r10_aCleanUpInTheBackgroundLeavesTheUndoAlone() = test {
        (context as OwnerApp).data = data
        phone.sms("VM-SHOPPY-P", "old sale", NOW - 40 * DAY)
        phone.sms("+919876500001", "hello", NOW)
        data.syncer.sync()
        cleanUp(offers30)
        data.conversations.apply(setOf(chat("+919876500001").id), ConversationAction.ARCHIVE)
        val mine = data.undo.pending.value
        TestListenableWorkerBuilder<CleanUpWorker>(context).build().doWork()
        assertEquals(mine, data.undo.pending.value)
        assertEquals(1, inbox(folder = Folder.BIN).size)
        undo()
        assertEquals("hello", inbox().single().last!!.body)
        phone.sms("VM-SHOPPY-P", "another old sale", NOW - 40 * DAY)
        TestListenableWorkerBuilder<CleanUpWorker>(context).build().doWork()
        assertNull(data.undo.pending.value)
    }

    @Test fun r11_aBlockedSendersCodeIsNotOnHome() = test {
        phone.sms("VM-HDFCBK-S", "OTP 123456", NOW - MIN)
        data.syncer.sync()
        suspend fun ticket() = data.home.content(com.dhananjaytech.messages.model.SimFilter.All).first().filterIsInstance<HomeContent.Code>().singleOrNull()
        assertEquals("123456", ticket()?.otp?.code)
        data.conversations.apply(setOf(inbox().single().id), ConversationAction.BLOCK)
        assertNull(ticket())
    }

    @Test fun r11_aNumberIsFoundWithoutItsCountryCode() = test {
        phone.sms("+919876500002", "hello", NOW)
        phone.sms("+919000041005", "someone else", NOW)
        data.syncer.sync()
        for (typed in listOf("9876500002", "98765 00002", "098765-00002", "+91 98765 00002", "00002", "919876500002")) assertEquals(listOf("hello"), found(typed), typed)
        assertEquals(1, data.search.count(SearchQuery("9876500002")).first())
    }

    @Test fun r12_undoTakesBackOnlyItsOwnAction() = test {
        phone.sms("+919876500001", "keep me", NOW - MIN)
        phone.sms("VM-GVSCHL-S", "Fees notice", NOW)
        data.syncer.sync()
        data.conversations.apply(setOf(chat("+919876500001").id), ConversationAction.MARK_READ)
        data.messages.apply(texts(chat("+919876500001")).map { it.id }.toSet(), MessageAction.STAR)
        undo()
        assertEquals(1, data.messages.starred().all().size)
        assertEquals(1, chat("+919876500001").unreadCount)

        data.categories.save(school)
        data.conversations.apply(setOf(chat("+919876500001").id), ConversationAction.SPAM)
        data.categories.saveRule(SortRule("r1", school.id, listOf(RuleCondition.BodyContains("fees"))))
        data.spam.save(BlockRule("w", BlockKind.WORD, "casino"))
        undo()
        assertEquals("r1", data.categories.rules.first().single().id)
        assertEquals("w", data.spam.blockRules.first().single().id)
        assertEquals(CategoryId.PERSONAL, chat("+919876500001").category)
        assertEquals(1, inbox(school.id).size)

        val id = chat("+919876500001").id
        data.conversations.apply(setOf(id), ConversationAction.ARCHIVE)
        data.conversations.apply(setOf(id), ConversationAction.PIN)
        clock.time += MIN
        arrive("+919876500001", "back again")
        undo()
        assertEquals(Folder.INBOX, data.conversations.conversation(id).first()!!.folder)
        assertFalse(data.conversations.conversation(id).first()!!.pinned)
    }

    @Test fun r13_anotherBinTimeDoesNotEmptyARestoredBin() = test {
        val ref = Ref(Source.SMS, phone.sms("+919876500001", "old", NOW - 300 * DAY))
        data.syncer.sync()
        data.userData.keepMarks(mapOf(ref to UserData.Mark(binnedAt = NOW - 200 * DAY)))
        data.settings.update { it.copy(bin = it.bin.copy(keepDays = 60)) }
        data.cleanUp.keepFor(60)
        assertEquals(0, data.cleanUp.purge())
        clock.time += 59 * DAY
        assertEquals(0, data.cleanUp.purge())
        clock.time += 2 * DAY
        assertEquals(1, data.cleanUp.purge())
    }

    /** The bin shows the days that are left from [binnedAt], so it must begin again together with the end. */
    @Test fun theDaysOfARestoredBinBeginAgain() = test {
        val ref = Ref(Source.SMS, phone.sms("+919000000061", "old", NOW - 300 * DAY))
        data.syncer.sync()
        data.userData.keepMarks(mapOf(ref to UserData.Mark(binnedAt = NOW - 200 * DAY)))
        assertEquals(NOW, inbox(folder = Folder.BIN).single().binnedAt)
        assertEquals(listOf("${NOW + 30 * DAY}"), rows("SELECT purgeAt FROM message WHERE binned = 1"))
    }

    @Test fun r14_aMessageFoundAgainKeepsItsStarAfterTheNextComparison() = test {
        val old = phone.sms("+919876500001", "keep", NOW - DAY)
        phone.sms("+919876500001", "newer", NOW - MIN)
        data.syncer.sync()
        data.messages.apply(setOf(data.messageId(Ref(Source.SMS, old))), MessageAction.STAR)
        // Another app restores the store: new id, and the network time is lost.
        phone.remove(old)
        val new = phone.sms("+919876500001", "keep", NOW - DAY)
        phone.db.execSQL("UPDATE sms SET date_sent = 0 WHERE _id = $new")
        data.syncer.sync()
        assertEquals(1, data.messages.starred().all().size)
        data.arrival(Ref(Source.SMS, new))
        data.syncer.sync()
        assertEquals("keep", data.messages.starred().all().single().body)
        assertEquals(2, total())
    }

    @Test fun r15_aListThatEndsTooEarlyDeletesNothing() = test {
        repeat(10) { phone.sms("+919876500001", "text $it", NOW - it * MIN) }
        data.syncer.sync()
        phone.cutAfter = 3
        assertFalse(data.syncer.sync())
        assertEquals(10, total())
        phone.cutAfter = null
        assertTrue(data.syncer.sync())
        assertEquals(10, total())
    }

    @Test fun r16_aSentMessageIsShownOnceEvenWhenTelephonyStopsWaiting() = test {
        phone.sms("+919876500001", "hi", NOW - MIN)
        data.syncer.sync()
        outbox[7] = OutboxMessage(7, inbox().single().id, "+919876500001", "answer", NOW, null, DeliveryState.SENDING)
        data.changed(Ref(Source.OUTBOX, 7))
        val stored = phone.sms("+919876500001", "answer", NOW, incoming = false)
        phone.beforeRead = { phone.beforeRead = null; Thread.sleep(600) }
        withTimeoutOrNull(100) { data.changed(Ref(Source.SMS, stored), was = Ref(Source.OUTBOX, 7)) }
        data.changed(Ref(Source.SMS, stored))
        delay(1_000)
        assertEquals(listOf("answer", "hi"), bodies(inbox().single()))
        assertEquals(Ref(Source.SMS, stored), data.place(data.messageId(Ref(Source.OUTBOX, 7))))
    }

    @Test fun r17_theCountryComesFromThePhone() = test {
        val radio = shadowOf(context.getSystemService(TelephonyManager::class.java))
        suspend fun one(sim: String, network: String, national: String, full: String) {
            close(); context.deleteDatabase(dbName); phone.db.execSQL("DELETE FROM sms")
            radio.setSimCountryIso(sim); radio.setNetworkCountryIso(network)
            start(RuleIntel())
            phone.sms(national, "are you there", NOW - MIN)
            phone.sms(full, "hello", NOW)
            data.syncer.sync()
            assertEquals(full, inbox().single().title.filter { it.isDigit() || it == '+' }, "$sim/$network")
            assertEquals(2, texts(inbox().single()).size, "$sim/$network")
        }
        one("us", "in", "(212) 555-0123", "+12125550123")
        one("", "gb", "020 7946 0123", "+442079460123")
        // Without SIM and network the country that was last known counts: a chat must not split when the SIM is out.
        one("", "", "020 7946 0123", "+442079460123")
        one("in", "", "98765 00001", "+919876500001")
    }

    @Test fun r18_aJumpOfTheClockDeletesNothing() = test {
        phone.sms("+919876500001", "bye", NOW - DAY)
        phone.sms("VM-SHOPPY-P", "new sale", NOW - DAY)
        data.syncer.sync()
        data.cleanUp.purge()
        data.conversations.apply(setOf(chat("+919876500001").id), ConversationAction.DELETE)
        cleanUp(offers30)
        clock.jump(3_650 * DAY)
        assertEquals(0, data.cleanUp.purge())
        (context as OwnerApp).data = data
        TestListenableWorkerBuilder<CleanUpWorker>(context).build().doWork()
        assertEquals(1, inbox(CategoryId.OFFERS).size)
        assertEquals(2, phone.count())
        // The clock is right again, and the bin goes on as before.
        clock.jump(-3_650 * DAY)
        assertEquals(0, data.cleanUp.purge())
        later(29 * DAY)
        assertEquals(0, data.cleanUp.purge())
        later(2 * DAY)
        assertEquals(1, data.cleanUp.purge())
    }

    @Test fun r19_aDayStaysTheSameDayInAnotherTimeZone() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - DAY)
        val shown = upcoming().single().id
        for (zone in listOf("America/New_York", "Pacific/Auckland")) {
            clock.zone = zone
            val bill = upcoming().single()
            fun local(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.of(zone))
            assertEquals("2026-12-28", local(bill.at!!).toLocalDate().toString())
            assertEquals(listOf("2026-12-26T09:00", "2026-12-28T09:00"), data.reminders.alertsBetween(NOW - DAY, NOW + 9 * DAY).map { local(it.at).toLocalDateTime().toString() })
            data.reminders.save(bill)
            assertEquals("2026-12-28", local(data.reminders.reminder(shown).first()!!.at!!).toLocalDate().toString())
        }
    }

    @Test fun r20_aRuleFindsCapitalLettersOfEveryAlphabet() = test {
        phone.sms("VM-GVSCHL-S", "ПРИВЕТ, школа", NOW - MIN)
        phone.sms("VM-GVSCHL-S", "École fermée", NOW)
        data.syncer.sync()
        data.categories.save(school)
        assertEquals(1, data.categories.preview(SortRule("r", school.id, listOf(RuleCondition.BodyContains("привет")))).first().messageCount)
        data.categories.saveRule(SortRule("r1", school.id, listOf(RuleCondition.BodyContains("привет"))))
        data.categories.saveRule(SortRule("r2", school.id, listOf(RuleCondition.BodyContains("ÉCOLE"))))
        assertEquals(2, texts(inbox(school.id).single()).size)
    }

    @Test fun r21_searchKnowsTheNewTextOfAMessageThatWaits() = test {
        val chat = data.conversations.findOrCreate(listOf("+919876500001"))
        val message = OutboxMessage(1, chat, "+919876500001", "breakfast", NOW, NOW + DAY, DeliveryState.SCHEDULED)
        outbox[1] = message
        data.changed(Ref(Source.OUTBOX, 1))
        outbox[1] = message.copy(body = "supper")
        data.changed(Ref(Source.OUTBOX, 1))
        assertEquals(listOf("supper"), found("supper"))
        assertEquals(emptyList(), found("breakfast"))
        data.rebuildIndex()
        assertEquals(listOf("supper"), found("supper"))
    }

    @Test fun r22_alwaysToSpamKeepsCodesAndPayments() = test {
        for (sender in listOf("HDFCBK", "SHOPPY")) {
            phone.sms("VM-$sender-P", "Big sale of $sender", NOW - 3 * MIN)
            phone.sms("VM-$sender-S", "OTP 123456 of $sender", NOW - 2 * MIN)
            phone.sms("VM-$sender-S", "Rs.500 debited XX1234 at $sender", NOW - MIN)
        }
        data.syncer.sync()
        suspend fun places() = inbox().map { it.category }.sortedBy { it.value }
        data.conversations.move(inbox(CategoryId.OFFERS).map { it.id }.toSet(), CategoryId.SPAM, always = true)
        assertEquals(listOf(CategoryId.MONEY, CategoryId.MONEY, CategoryId.OTP, CategoryId.OTP), places())
        assertEquals(CategoryId.SPAM, data.arrival(Ref(Source.SMS, phone.sms("AD-SHOPPY-P", "sale again", NOW)))!!.conversation.category)
        assertEquals(CategoryId.OTP, data.arrival(Ref(Source.SMS, phone.sms("AD-SHOPPY-S", "OTP 999999", NOW)))!!.conversation.category)
        // The codes that are there now go when the user says so, but later ones are visible.
        val codes = data.conversations.siblings(inbox(CategoryId.MONEY).first().id).first().first { it.category == CategoryId.OTP }
        data.conversations.apply(setOf(codes.id), ConversationAction.SPAM)
        assertEquals(1, inbox(CategoryId.OTP).size)
        undo()
        assertEquals(2, inbox(CategoryId.OTP).size)
        data.conversations.apply(inbox().map { it.id }.toSet(), ConversationAction.BLOCK)
        assertEquals(0, inbox().size)
    }

    @Test fun theEnginesNamesOfSpendingAndCardsAreUnderstood() = test {
        data.categories.save(Category(CategoryId("food"), "Food", CategoryOrigin.SPENDING, 0, "food", spendCategory = "food"))
        intel.names = { it.copy(spendCategory = "Food", instrument = "Credit Card") }
        phone.sms("VM-HDFCBK-S", "Rs.250 debited XX1234 to Zomato", NOW)
        phone.sms("VM-AIRTEL-S", "Your premium bill of Rs.799 is due on 2026-12-28", NOW)
        data.syncer.sync()
        assertEquals("food", data.money.recent(1).first().single().spendCategory)
        assertEquals(1, inbox(CategoryId("food")).size)
        assertEquals(com.dhananjaytech.messages.model.AccountKind.CREDIT_CARD, data.money.accounts.first().single().kind)
        assertEquals(ReminderKind.INSURANCE, upcoming().single().kind)
    }

    /** `:core:backup` writes the row first and the text after it. */
    @Test fun anMmsThatIsStillBeingRestoredWaits() = test {
        val id = phone.mms("+919876500001", "whole", NOW / 1000, phone.thread("+919876500001"))
        phone.db.execSQL("UPDATE mms SET tr_id = 'restoring-not-finished'")
        data.syncer.sync()
        data.syncer.syncIds(Source.MMS, listOf(id))
        assertEquals(0, total())
        phone.db.execSQL("UPDATE mms SET tr_id = 'T1'")
        data.syncer.sync()
        assertEquals("whole", inbox().single().last!!.body)
    }

    @Test fun aDownloadedMmsFillsItsWaitingRowAndKeepsItsStar() = test {
        val id = phone.mmsWaiting("+919876500001", NOW / 1000)
        phone.sms("+919876500001", "before it", NOW - MIN)
        data.syncer.sync()
        val waiting = data.messageId(Ref(Source.MMS, id))
        assertEquals("", data.messages.message(waiting).first()!!.body)
        data.messages.apply(setOf(waiting), MessageAction.STAR)
        phone.mmsArrived(id, "our garden")
        assertEquals("our garden", data.arrival(Ref(Source.MMS, id))?.message?.body)
        val full = data.messages.starred().all().single()
        assertEquals(waiting, full.id)
        assertEquals("image/jpeg", full.parts.single().mime)
        assertEquals(listOf("our garden"), found("garden"))
        assertEquals(2, total())
        // The people in the message can turn a chat with one person into a group.
        val other = phone.mmsWaiting("+919876500001", NOW / 1000 + 5)
        data.syncer.sync()
        phone.mmsArrived(other, "all of us", phone.thread("+919876500001", "+919876500002"))
        data.syncer.sync()
        assertEquals(listOf("all of us"), bodies(inbox().single { it.kind == com.dhananjaytech.messages.model.ConversationKind.GROUP }))
        assertEquals(3, total())
    }

    @Test fun aPictureMessageTellsWhatItsDownloadDoes() = test {
        val id = phone.mmsWaiting("+919876500001", NOW / 1000 - 60, sizeBytes = 300_000, expires = NOW / 1000 + 600)
        data.start()
        until("read") { total() == 1 }
        val message = data.messageId(Ref(Source.MMS, id))
        suspend fun waiting() = data.messages.message(message).first()!!.waiting
        val own = MmsWaiting(300_000, NOW / 1000 * 1000 + 600_000)
        assertEquals(own, waiting())
        assertEquals(own, inbox().single().last!!.waiting)

        // Another app received it: telephony has nothing to fetch.
        downloads.canStart = false
        data.messages.download(message)
        assertEquals(own.copy(failed = true), waiting())

        // A screen that is open sees every step without being opened again.
        val seen = java.util.concurrent.CopyOnWriteArrayList<MmsWaiting?>()
        val screen = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch { data.messages.message(message).collect { seen += it?.waiting } }
        val list = java.util.concurrent.CopyOnWriteArrayList<MmsWaiting?>()
        val inbox = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch { data.conversations.top(com.dhananjaytech.messages.model.ConversationFilter(), 10).collect { list += it.firstOrNull()?.last?.waiting } }
        downloads.waiting.value = mapOf(id to MmsWaiting(downloading = true))
        until("downloading") { seen.lastOrNull() == own.copy(downloading = true) }
        data.messages.download(message)
        assertEquals(listOf(id), downloads.asked.toList(), "a second tap while it runs starts nothing")
        downloads.waiting.value = mapOf(id to MmsWaiting(failed = true))
        until("failed") { seen.last() == own.copy(failed = true) && list.lastOrNull() == own.copy(failed = true) }
        downloads.waiting.value = mapOf(id to MmsWaiting())
        until("waits for a tap") { seen.last() == own }

        phone.mmsArrived(id, "our garden")
        data.changed(Ref(Source.MMS, id))
        until("here") { seen.last() == null }
        screen.cancel(); inbox.cancel()
        assertEquals("our garden", data.messages.message(message).first()!!.body)
        data.messages.download(message)
        assertEquals(1, downloads.asked.size, "a complete message is not fetched again")
    }

    @Test fun onlyWhoKeepsMoneyGivesAnAccount() = test {
        val shop = arrive("VM-MYNTRA-S", "Rs.900 debited XX1234", NOW - MIN)
        arrive("VM-HDFCBK-S", "Rs.900 debited XX1234", NOW)
        assertEquals(listOf("HDFC Bank"), data.money.accounts.first().map { it.name })
        data.rebuildIndex()
        assertEquals(listOf("HDFC Bank"), data.money.accounts.first().map { it.name })
        assertNull(data.money.entry(shop.id).first()!!.accountId)
    }

    @Test fun servicesHaveTheirOwnTabAlsoAfterAnUpdate() = test {
        val order = listOf(CategoryId.ORDERS, CategoryId("spend-health"), CategoryId("spend-food"), CategoryId.SERVICES, CategoryId.OFFERS)
        suspend fun tabs() = data.categories.categories.first().map { it.id }
        assertEquals(order, tabs().let { it.subList(it.indexOf(CategoryId.ORDERS), it.indexOf(CategoryId.OFFERS) + 1) })
        // A phone with tabs from before: the user's own order, and no Services.
        data.categories.save(school)
        data.db.openHelper.writableDatabase.execSQL("DELETE FROM category WHERE id = 'services'")
        restart()
        assertEquals(order, tabs().let { it.subList(it.indexOf(CategoryId.ORDERS), it.indexOf(CategoryId.OFFERS) + 1) })
        assertEquals(CategoryId.SERVICES, arrive("VM-GVSCHL-S", "Water is off tomorrow, service notice", NOW).let { data.conversations.conversation(it.conversationId).first()!!.category })
    }

    @Test fun undoOfACorrectionKeepsWhatWasSetAfterIt() = test {
        val payment = arrive("VM-HDFCBK-S", "Rs.100 debited XX1234 to Ravi", NOW)
        data.money.correct(payment.id, Correction(counterparty = "Ravi Kumar"), remember = false)
        data.money.setSpendCategory(payment.id, "rent")
        undo()
        val entry = data.money.entry(payment.id).first()!!
        assertEquals("Ravi" to "rent", entry.counterparty to entry.spendCategory)
    }

    @Test fun forgetAndNotMoneyCanBeTakenBack() = test {
        val payment = arrive("VM-HDFCBK-S", "Rs.100 debited XX1234 to Ravi", NOW)
        data.money.correct(payment.id, Correction(notMoney = true), remember = false)
        assertNull(data.money.entry(payment.id).first())
        undo()
        assertNotNull(data.money.entry(payment.id).first())
        assertNull(data.money.correction(payment.id).first())
        data.money.correct(payment.id, Correction(spendCategory = "rent"), remember = true)
        data.money.setSpendCategory(payment.id, null)
        val later = arrive("VM-HDFCBK-S", "Rs.300 debited XX1234 to Ravi", NOW + MIN)
        suspend fun spend() = data.money.entry(later.id).first()!!.spendCategory
        assertEquals("rent", spend())
        data.money.forget(data.money.corrections.first().single().id)
        assertEquals("other", spend())
        undo()
        assertEquals("rent", spend())
        assertEquals(1, data.money.corrections.first().size)
    }

    @Test fun r01_aLikelyPaymentIsAQuestion() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 2 * DAY)
        val payment = arrive("VM-HDFCBK-S", "Rs.799 debited XX1234", NOW - DAY)
        val bill = upcoming().single()
        assertEquals(payment.id, bill.maybePaidByMessageId)
        data.reminders.setDone(bill.id, true)
        val paid = data.reminders.reminders(ReminderFilter.DONE).first().single()
        assertEquals(payment.id, paid.paidByMessageId)
        undo()
        data.reminders.setDone(bill.id, false)
        data.rebuildIndex()
        assertNull(upcoming().single().maybePaidByMessageId, "no is no")
    }

    @Test fun theOpenChatIsReadWithoutAnUndo() = test {
        phone.sms("+919876500001", "one", NOW)
        phone.sms("+919876500002", "two", NOW)
        data.syncer.sync()
        assertEquals(inbox().map { it.id }.toSet(), data.conversations.ids(com.dhananjaytech.messages.model.ConversationFilter()).first())
        data.conversations.markRead(chat("+919876500001").id)
        assertEquals(0, chat("+919876500001").unreadCount)
        assertNull(data.undo.pending.value)
        data.undo.showsItself(UndoKind.ARCHIVE, true)
        data.conversations.apply(setOf(chat("+919876500001").id), ConversationAction.ARCHIVE)
        assertTrue(data.undo.pending.value!!.shownByScreen)
    }

    @Test fun aParcelKeepsItsSpendingCategoryAndNotMoneyIsVisible() = test {
        val parcel = arrive("VM-DLVRY-S", "Your parcel A1234 comes on 2026-12-27", NOW - DAY)
        data.money.setSpendCategory(parcel.id, "shopping")
        data.rebuildIndex()
        assertEquals("shopping", data.money.spendCategory(parcel.id).first())
        data.money.setSpendCategory(parcel.id, null)
        assertNull(data.money.correction(parcel.id).first())
        val payment = arrive("VM-HDFCBK-S", "Rs.100 debited XX1234 to Ravi", NOW)
        data.money.correct(payment.id, Correction(notMoney = true), remember = false)
        assertTrue(data.money.correction(payment.id).first()!!.notMoney)
    }

    @Test fun theCodeTicketLeavesAfterTheTimeTheUserChose() = test {
        phone.sms("VM-HDFCBK-S", "OTP 123456", NOW - 12 * MIN)
        data.syncer.sync()
        suspend fun shown() = data.home.content(com.dhananjaytech.messages.model.SimFilter.All).first().any { it is HomeContent.Code }
        assertFalse(shown())
        data.settings.update { it.copy(otp = it.otp.copy(ticketMinutes = 15)) }
        assertTrue(shown())
        data.settings.update { it.copy(otp = it.otp.copy(ticketMinutes = 5)) }
        assertFalse(shown())
    }
}
