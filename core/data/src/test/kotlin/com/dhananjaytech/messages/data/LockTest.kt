package com.dhananjaytech.messages.data

import android.app.Activity
import android.content.Intent
import android.os.Looper
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.repo.RealLock
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.HomeContent
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.settings.HomeSection
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockScope.CHOSEN_CHATS
import com.dhananjaytech.messages.model.settings.LockScope.MONEY
import com.dhananjaytech.messages.model.settings.LockScope.WHOLE_APP
import com.dhananjaytech.messages.model.settings.LockSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LockTest : DataTest() {
    private val three = listOf(WHOLE_APP, MONEY, CHOSEN_CHATS)
    /** A payment to Zomato is in the Food tab. */
    private val food = CategoryId("spend-food")
    private val lock get() = data.lock
    private fun open(part: LockScope) = lock.unlocked(part).value

    /** Settings reach the locks through a Flow. */
    private suspend fun until(what: String, test: () -> Boolean) = withTimeout(5_000) { while (!test()) delay(5) }.also { assertTrue(test(), what) }

    private suspend fun turnOn(parts: Collection<LockScope>, seconds: Int = 0, chats: Set<ConversationId> = emptySet()) {
        // Before the first settings are here every lock is closed, which looks the same as switched on.
        data.settings.update { it.copy(lock = LockSettings()) }
        until("the locks have read the settings") { three.all(::open) }
        data.settings.update { s -> s.copy(lock = parts.fold(LockSettings(chats = chats, afterSeconds = seconds)) { lock, part -> lock.with(part, true) }) }
        // Closed again until the new settings are here: switching on the app's lock leaves the page open that the user is on.
        until("the locks know the settings") { lock.lockNow(); three.all { open(it) == (it !in parts) } }
    }

    // ---- Each lock alone and with the others

    @Test fun theFirstChatAlsoCoversAJoinedTicket() = test {
        val trip = Detail.Trip(Detail.Trip.Mode.TRAIN, "12124", null, "Pune", "Mumbai", NOW + 2 * DAY, null, listOf("C2 41"), "AB1234", "Waitlist 12", false)
        intel.facts = { MessageKind.TRAVEL to if (it == "ticket") trip else trip.copy(from = null, to = null, seats = emptyList(), status = "Confirmed") }
        val first = data.arrival(Ref(0, phone.sms("VM-IRCTCI-S", "ticket", NOW - MIN)))!!.message
        data.arrival(Ref(0, phone.sms("VM-TRAINS-S", "chart", NOW)))
        val ticket = data.reminders.reminders(ReminderFilter.ALL).first().single()
        assertEquals("Pune", (ticket.detail as Detail.Trip).from)
        turnOn(listOf(CHOSEN_CHATS), chats = setOf(first.conversationId))
        val covered = data.reminders.reminder(ticket.id).first()!!
        assertTrue(covered.covered, "the original ticket is locked")
        assertNull(covered.detail)
        assertTrue(covered.waitlist.isEmpty())
        assertTrue(data.reminders.forMessage(first.id).first()!!.covered)
        val due = data.reminders.alertsBetween(NOW, NOW + 3 * DAY)
        assertTrue(due.isNotEmpty() && due.all { it.reminder.covered })
    }

    @Test fun everyLockOpensAloneInEveryCombination() = test {
        data.settings.loaded()
        for (bits in 1..7) {
            val on = three.filterIndexed { i, _ -> bits and (1 shl i) != 0 }
            for (key in on) {
                turnOn(on)
                assertFalse(lock.unlocked.value, "$on are closed")
                lock.unlock(key)
                three.forEach { assertEquals(it == key || it !in on, open(it), "$on, opened $key, look at $it") }
                assertEquals(key == on.first(), lock.unlocked.value, "$on, opened $key: the strongest one")
                lock.lockNow()
                three.forEach { assertEquals(it !in on, open(it), "$on closed again, look at $it") }
            }
        }
    }

    @Test fun unlockWithoutANameOpensAllAndAnOffLockIsOpen() = test {
        turnOn(three)
        lock.unlock()
        assertTrue(lock.unlocked.value && three.all(::open))
        turnOn(emptyList())
        assertTrue(lock.unlocked.value && open(LockScope.OFF))
    }

    @Test fun closedUntilTheSettingsAreReadAndAfterARestart() = test {
        turnOn(three)
        lock.unlock()
        restart()
        three.forEach { assertFalse(open(it)) }
        data.settings.loaded()
        delay(100)
        three.forEach { assertFalse(open(it)) }
        assertFalse(lock.unlocked.value)
    }

    @Test fun switchingOnTheAppLockKeepsThePageButMoneyClosesAtOnce() = test {
        turnOn(emptyList())
        data.settings.update { s -> s.copy(lock = s.lock.with(WHOLE_APP, true)) }
        delay(100)
        assertTrue(open(WHOLE_APP))
        data.settings.update { s -> s.copy(lock = s.lock.with(MONEY, true).with(CHOSEN_CHATS, true)) }
        until("money and chats close") { !open(MONEY) && !open(CHOSEN_CHATS) }
        assertTrue(open(WHOLE_APP))
    }

    // ---- Time and screen

    @Test fun theChosenTimeClosesEveryLock() = test {
        var time = 1_000L
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        turnOn(three, seconds = 60)
        val own = RealLock(data.settings, scope) { time }
        fun state() = three.map { own.unlocked(it).value }
        own.unlock(MONEY)
        until("read") { state() == listOf(false, true, false) }
        own.left(); time += 59_000; own.back()
        assertEquals(listOf(false, true, false), state())
        // The time starts again with every leaving, and stands for each lock.
        own.unlock(CHOSEN_CHATS)
        own.left(); time += 59_000; own.back()
        assertEquals(listOf(false, true, true), state())
        own.left(); time += 60_000; own.back()
        assertEquals(listOf(false, false, false), state())
        scope.cancel()
    }

    @Test fun theTimeAlsoEndsWhileTheAppIsAway() = test {
        turnOn(three, seconds = 1)
        lock.unlock()
        val page = Robolectric.buildActivity(Activity::class.java).create().start()
        page.stop()
        assertTrue(open(MONEY))
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(1_000))
        until("closed without coming back") { three.none(::open) }
    }

    @Test fun leavingClosesAtOnceWithoutATimeButTurningThePhoneDoesNot() = test {
        turnOn(three)
        val page = Robolectric.buildActivity(Activity::class.java).create().start()
        lock.unlock()
        val second = Robolectric.buildActivity(Activity::class.java).create().start()
        page.stop()
        assertTrue(three.all(::open), "another page of the app is open")
        second.stop()
        assertTrue(three.none(::open))
        page.start()
        lock.unlock()
        page.configurationChange(android.content.res.Configuration(context.resources.configuration).apply { orientation = 3 - orientation })
        assertTrue(three.all(::open), "the phone was turned")
    }

    @Test fun theScreenGoingOffClosesEveryLockBeforeTheTimeIsOver() = test {
        for (part in three) {
            turnOn(three, seconds = 600)
            lock.unlock(part)
            assertTrue(open(part))
            context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(three.none(::open), "$part after the screen went off")
        }
    }

    // ---- What a closed lock covers

    private val friend = "+919876500001"
    private val secrets = listOf("Luigi", "secretdraft", "884422", "77700", "999900", "Zomato", "55500")

    private suspend fun fill(): List<Conversation> {
        val now = NOW
        phone.sms(friend, "dinner at Luigi", now - 5 * MIN)
        phone.sms("VM-HDFCBK-S", "OTP 884422 for login", now - MIN)
        phone.sms("VM-HDFCBK-S", "Rs.777.00 debited XX4821 to Zomato, balance Rs.9999.00", now - 2 * MIN)
        phone.sms("VM-HDFCBK-S", "something was debited at Luigi", now - 6 * MIN)
        phone.sms("VM-AIRTEL-S", "Your bill of Rs.555.00 on 2026-12-28 Luigi", now - 3 * MIN)
        phone.sms("VM-MYNTRA-P", "Big sale today", now - 4 * MIN)
        data.syncer.sync()
        data.settings.update { s -> s.copy(home = s.home.copy(sections = HomeSectionKind.entries.map { HomeSection(it) })) }
        val chats = inbox().filter { it.category != CategoryId.OFFERS }
        assertEquals(5, chats.size)
        data.drafts.save(chat(friend).id, Draft("secretdraft"))
        data.messages.apply(chats.map { it.last!!.id }.toSet(), MessageAction.STAR)
        data.money.correct(chat("HDFC Bank", food).let { c -> texts(c).first { "777" in it.body }.id }, Correction(spendCategory = "food"), remember = true)
        return inbox().filter { it.category != CategoryId.OFFERS }
    }

    /** Every answer a screen, a widget or a notification can ask for, as text. */
    private suspend fun answers(chats: List<ConversationId>, messages: List<MessageId>): Map<String, String> = buildMap {
        put("chats", data.conversations.top(ConversationFilter(), 50).first().toString())
        put("chats in pages", data.conversations.paged(ConversationFilter()).all().toString())
        put("one chat", chats.map { data.conversations.conversation(it).first() }.toString())
        put("other chats of the sender", chats.map { data.conversations.siblings(it).first() }.toString())
        put("known sender", data.known(friend).toString())
        put("messages of a chat", chats.map { data.messages.paged(it).all() }.toString())
        put("message", messages.map { data.messages.message(it).first() }.toString())
        put("starred", data.messages.starred().all().toString())
        put("home", data.home.content().first().toString())
        for (q in listOf(SearchQuery("Luigi"), SearchQuery("884422"), SearchQuery(friend), SearchQuery(minAmount = Money(1)), SearchQuery(hasCode = true), SearchQuery(starredOnly = true), SearchQuery("dinner", conversationId = chats.first()))) {
            put("search $q", data.search.search(q).all().toString())
            put("count $q", if (data.search.count(q).first() == 0) "" else secrets.toString())
        }
        put("accounts", data.money.accounts.first().toString())
        put("payments", data.money.entries().all().toString())
        put("new payments", data.money.recent(10).first().toString())
        put("sums", data.money.summary(0, Long.MAX_VALUE).first().toString())
        put("not recognised", data.money.notRecognised.first().toString())
        put("payment", messages.map { data.money.entry(it).first() }.toString())
        put("saved corrections", data.money.corrections.first().toString())
        put("reminders", data.reminders.reminders(ReminderFilter.ALL).first().toString())
        put("reminder of a message", messages.map { data.reminders.forMessage(it).first() }.toString())
        put("alerts", data.reminders.alertsBetween(NOW - DAY, NOW + 30 * DAY).toString())
        put("rule samples", data.categories.preview(SortRule("r", CategoryId.OFFERS, listOf(RuleCondition.BodyContains("i")))).first().samples.toString())
        put("blocked", data.spam.blockedSince(0).first().toString())
    }

    @Test fun aLockedChatTellsNothingAnywhere() = test {
        val chats = fill()
        val ids = chats.map { it.id }
        val messages = chats.flatMap { texts(it) }.map { it.id }
        val before = answers(ids, messages)
        secrets.forEach { word -> assertTrue(before.values.any { word in it }, "the test needs to see '$word' while it is open") }
        turnOn(three, chats = ids.toSet())
        lock.unlock(WHOLE_APP); lock.unlock(MONEY)
        val told = answers(ids, messages).flatMap { (name, text) -> secrets.filter { it in text }.map { "$name tells $it" } }
        assertEquals("", told.joinToString("\n"))
        assertEquals(emptyList(), data.messages.starred().all().filter { it.conversationId in ids }, "not even that there is a star")
        // The name and the time stay, so the chat can be found and opened.
        assertEquals(chats.map { Triple(it.id, it.title, it.last!!.at) }, inbox().filter { it.id in ids }.map { Triple(it.id, it.title, it.last!!.at) })
        lock.unlock(CHOSEN_CHATS)
        assertEquals(before, answers(ids, messages))
    }

    @Test fun theOpenPreviewOfARuleLeavesOutWhatIsLocked() = test {
        phone.sms(friend, "dinner at noon", NOW - 5 * MIN)
        phone.sms("VM-HDFCBK-S", "Rs.500 debited XX1234 to Ravi at noon", NOW - 4 * MIN)
        phone.sms("VM-DLVRY-S", "parcel A1 comes at noon", NOW - 3 * MIN)
        data.syncer.sync()
        val preview = data.categories.preview(SortRule("r", CategoryId.OFFERS, listOf(RuleCondition.BodyContains("noon"))))
        assertEquals(3, preview.first().messageCount)
        coroutineScope {
            val seen = async(Dispatchers.Default) { preview.first { it.messageCount == 1 } }
            delay(200)
            turnOn(listOf(MONEY, CHOSEN_CHATS), chats = setOf(chat(friend).id))
            assertEquals(listOf("parcel A1 comes at noon"), seen.await().samples.map { it.body })
        }
        assertEquals(1, preview.first().messageCount)
        lock.unlock(MONEY); lock.unlock(CHOSEN_CHATS)
        assertEquals(3, preview.first { it.messageCount > 1 }.messageCount)
    }

    @Test fun onlyTheChosenChatIsCovered() = test {
        fill()
        turnOn(listOf(CHOSEN_CHATS), chats = setOf(chat("HDFC Bank", food).id))
        assertEquals("", chat("HDFC Bank", food).last!!.body)
        assertEquals("OTP 884422 for login", chat("HDFC Bank", CategoryId.OTP).last!!.body)
        assertEquals("dinner at Luigi", chat(friend).last!!.body)
        assertTrue(data.home.content().first().any { it is HomeContent.Code })
        assertTrue(data.money.accounts.first().isEmpty(), "this account is known from the locked chat only")
        assertEquals(0, data.money.summary(0, Long.MAX_VALUE).first().entryCount)
    }

    @Test fun lockedMoneyHidesItsListsAndNotTheChats() = test {
        val chats = fill()
        val bank = chat("HDFC Bank", food)
        turnOn(three, chats = setOf(chat(friend).id))
        lock.unlock(WHOLE_APP); lock.unlock(CHOSEN_CHATS)
        assertTrue(data.money.accounts.first().isEmpty())
        assertTrue(data.money.recent(5).first().isEmpty())
        assertTrue(data.money.entries().all().isEmpty())
        assertEquals(0, data.money.summary(0, Long.MAX_VALUE).first().entryCount)
        assertTrue(data.money.notRecognised.first().isEmpty())
        assertTrue(data.money.corrections.first().isEmpty())
        val home = data.home.content().first()
        assertTrue(home.none { it is HomeContent.Balances })
        val bill = home.filterIsInstance<HomeContent.Bills>().single().items.single()
        assertNull(bill.amount)
        assertNull((bill.detail as Detail.Bill).amount)
        assertEquals("dinner at Luigi", chat(friend).last!!.body)
        val payment = texts(bank).first { "777" in it.body }.id
        assertNull(data.money.entry(payment).first())
        assertNull(data.money.correction(payment).first())
        assertNull(data.money.spendCategory(payment).first())
        assertEquals(1, data.userData.corrections().size, "a backup is complete")
        lock.unlock(MONEY)
        assertEquals(1, data.money.accounts.first().size)
        assertNotNull(data.money.entry(payment).first())
        assertEquals("food", data.money.spendCategory(payment).first())
        assertEquals(Money(55500), data.home.content().first().filterIsInstance<HomeContent.Bills>().single().items.single().amount)
        assertEquals(5, chats.size)
    }

    @Test fun anOpenListIsCoveredAndUncoveredWithoutAskingAgain() = test {
        fill()
        val id = chat(friend).id
        turnOn(listOf(CHOSEN_CHATS), chats = setOf(id))
        coroutineScope {
            var opened = false
            val seen = async(Dispatchers.Default) {
                data.conversations.conversation(id).first { c -> if (!opened) assertEquals("", c!!.last!!.body); c!!.last!!.body.isNotEmpty() }
            }
            delay(200)
            opened = true
            lock.unlock(CHOSEN_CHATS)
            assertEquals("dinner at Luigi", withTimeout(5_000) { seen.await() }!!.last!!.body)
            val hidden = async(Dispatchers.Default) { data.conversations.top(ConversationFilter(), 50).first { list -> list.first { it.id == id }.last!!.body.isEmpty() } }
            delay(100)
            lock.lockNow()
            withTimeout(5_000) { hidden.await() }
        }
    }

    @Test fun aReminderOfALockedChatStillRingsAndKeepsItsWords() = test {
        fill()
        val bill = data.reminders.reminders().first().single()
        val times = data.reminders.alertsBetween(NOW, NOW + 9 * DAY).map { it.at }
        turnOn(listOf(CHOSEN_CHATS), chats = setOf(chat("Airtel").id))
        val covered = data.reminders.reminder(bill.id).first()!!
        assertEquals(Triple("Airtel", null, null), Triple(covered.title, covered.amount, covered.detail))
        assertEquals(times, data.reminders.alertsBetween(NOW, NOW + 9 * DAY).map { it.at })
        // A form that was filled meanwhile changes the day and nothing else.
        data.reminders.save(covered.copy(at = bill.at!! + DAY))
        lock.unlock(CHOSEN_CHATS)
        val after = data.reminders.reminder(bill.id).first()!!
        assertEquals(bill.copy(at = bill.at!! + DAY, edited = true), after)
    }

    @Test fun aReminderIsCoveredAlsoWhenItsMessageIsGone() = test {
        fill()
        val bill = data.reminders.reminders().first().single()
        data.reminders.save(bill.copy(title = "Phone of the shop"))
        val airtel = chat("Airtel")
        turnOn(listOf(CHOSEN_CHATS), chats = setOf(airtel.id))
        lock.unlock(CHOSEN_CHATS)
        assertFalse(data.reminders.reminder(bill.id).first()!!.covered)
        data.messages.apply(setOf(airtel.last!!.id), MessageAction.DELETE)
        assertEquals(emptyList(), data.ignored.messages(bill.id).first())
        assertFalse(data.reminders.reminder(bill.id).first()!!.covered)
        lock.lockNow()
        val covered = data.reminders.reminder(bill.id).first()!!
        assertTrue(covered.covered)
        assertEquals(Triple("Airtel", null, null), Triple(covered.title, covered.amount, covered.detail))
    }

    @Test fun telephonyStillGetsTheWordsOfANewMessage() = test {
        fill()
        turnOn(listOf(CHOSEN_CHATS), chats = setOf(chat(friend).id))
        val id = phone.sms(friend, "are you there?", NOW)
        assertEquals("are you there?", data.arrival(Ref(Source.SMS, id))!!.message.body)
        assertEquals("", data.messages.message(data.messageId(Ref(Source.SMS, id))).first()!!.body)
    }

    @Test fun aKnownSenderIsFoundInTheIndexAlone() = test {
        phone.sms("VM-HDFCBK-S", "OTP 123456 for login", NOW - MIN)
        kotlin.test.assertFailsWith<IllegalStateException> { data.known(friend) }
        data.syncer.sync()
        assertNull(data.known(friend))
        phone.sms(friend, "hello", NOW)
        data.syncer.sync()
        val asked = phone.queries
        assertEquals(chat(friend).id, data.known("98765 00001")!!.id)
        assertEquals("HDFC Bank", data.known("AD-HDFCBK-T")!!.title)
        assertEquals(asked, phone.queries)
    }
}
