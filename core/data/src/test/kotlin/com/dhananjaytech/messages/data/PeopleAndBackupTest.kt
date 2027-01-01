package com.dhananjaytech.messages.data

import android.Manifest
import android.app.Application
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.index.Senders
import com.dhananjaytech.messages.data.repo.UserData
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.intel.RuleIntel
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryOrigin
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.Repeat
import com.dhananjaytech.messages.model.SearchQuery
import kotlinx.coroutines.flow.first
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PeopleAndBackupTest : DataTest() {
    private val school = Category(CategoryId("school"), "School", CategoryOrigin.OWN, 0, "education")

    @Test fun namesComeAndGoWithTheContactsPermission() = test {
        val contacts = FakeContacts.install()
        contacts.people["098765 00001"] = "Asha Verma"
        phone.sms("+919876500001", "hello", NOW)
        data.syncer.sync()
        data.syncer.refreshContacts()
        assertEquals("+919876500001", inbox().single().title)
        val app = shadowOf(context as Application)
        app.grantPermissions(Manifest.permission.READ_CONTACTS)
        data.syncer.refreshContacts()
        val person = inbox().single().participants.single()
        assertEquals("Asha Verma", inbox().single().title)
        assertTrue(person.isSavedContact)
        assertEquals("content://photo/Asha Verma", person.photoUri)
        assertEquals("+919876500001", person.address, "the reply goes to the number of the message")
        assertEquals(1, data.search.search(SearchQuery("verma")).all().size)
        assertEquals("Asha Verma", data.contacts.search("ver", 5).single().name)
        assertEquals("Asha Verma", data.contacts.search("98765", 5).single().name)
        contacts.people["098765 00001"] = "Asha Rao"
        data.syncer.refreshContacts()
        assertEquals("Asha Rao", inbox().single().title)
        app.denyPermissions(Manifest.permission.READ_CONTACTS)
        data.syncer.refreshContacts()
        assertEquals("+919876500001", inbox().single().title)
    }

    /** Telephony asks this when the SIM of a message is from another country. */
    @Test fun aChatKnowsTheCountryOfItsNumber() = test {
        suspend fun filed(vararg people: String) = Senders.filedAs(data.conversations.findOrCreate(people.toList()).value).toSet()
        assertEquals(setOf("+919000000091"), filed("090000 00091"))
        assertEquals(setOf("+919000000091"), filed("+91 90000 00091"))
        assertEquals(setOf("+919000000091", "+12025550199"), filed("90000 00091", "+1 202 555 0199"))
        assertEquals(setOf("+919000000091", "+989000000091"), filed("90000 00091", "+989000000091"), "two of the group end alike")
        assertEquals(setOf("57575"), filed("57575"))
        assertEquals(setOf("9000091", "+919000000091"), filed("900 0091", "+91 90000 00091"), "a short number is nobody else")
        assertEquals(emptySet(), filed("asha@example.com"))
        assertEquals(emptyList(), Senders.filedAs("hdr:HDFCBK/money"))
    }

    /** Who gets a message is decided with this: the last ten digits are not enough. */
    @Test fun aNumberOfAnotherCountryIsAnotherPerson() = test {
        shadowOf(context as Application).grantPermissions(Manifest.permission.READ_CONTACTS)
        FakeContacts.install().people += mapOf("+98 90000 00091" to "Aarav", "+91 90000 00092" to "Bina")
        data.syncer.refreshContacts()
        val contacts = data.contacts
        assertEquals("90000 00091", contacts.named("90000 00091").run { name ?: address })
        assertEquals("Aarav", contacts.named("+989000000091").name)
        for (written in listOf("90000 00092", "090000 00092", "+919000000092", "0091 90000 00092")) {
            assertEquals("Bina", contacts.named(written).name)
            assertEquals(written, contacts.named(written).address)
            assertEquals(contacts.numberKey("+91 90000 00092"), contacts.numberKey(written))
        }
    }

    @Test fun aSavedPersonStaysInPersonal() = test {
        shadowOf(context as Application).grantPermissions(Manifest.permission.READ_CONTACTS)
        FakeContacts.install().people["+919876500001"] = "Asha"
        data.syncer.refreshContacts()
        phone.sms("+919876500001", "there is a sale at the mall", NOW)
        phone.sms("+919876500002", "there is a sale at the mall", NOW)
        data.syncer.sync()
        assertEquals(CategoryId.PERSONAL, chat("Asha").category)
        assertEquals(CategoryId.OFFERS, chat("+919876500002").category)
    }

    @Test fun aBackupCarriesWhatTheUserDidToAnotherPhone() = test {
        fun fill() = listOf(
            phone.sms("+919876500001", "keep", NOW - 9 * MIN), phone.sms("+919876500002", "old chat", NOW - 8 * MIN), phone.sms("VM-GVSCHL-S", "holiday", NOW - 7 * MIN),
            phone.sms("VM-HDFCBK-S", "Rs.100 debited XX1234 to Ravi", NOW - 6 * MIN), phone.sms("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 5 * MIN), phone.sms("+919876500003", "in the bin", NOW - 4 * MIN),
        ).map { Ref(Source.SMS, it) }
        val old = fill()
        data.syncer.sync()
        data.categories.save(school)
        data.messages.apply(setOf(data.messageId(old[0])), MessageAction.STAR)
        data.conversations.apply(setOf(chat("+919876500001").id), ConversationAction.PIN)
        data.conversations.apply(setOf(chat("+919876500002").id), ConversationAction.ARCHIVE)
        data.conversations.move(setOf(data.messages.message(data.messageId(old[2])).first()!!.conversationId), school.id, always = false)
        data.money.correct(data.messageId(old[3]), Correction(amount = Money(120_00)), remember = false)
        data.money.rename(data.money.accounts.first().single().id, "Main")
        data.conversations.apply(setOf(chat("+919876500003").id), ConversationAction.DELETE)
        val bill = data.reminders.reminders().first().single()
        data.reminders.save(bill.copy(title = "Phone"))
        val from = data.userData
        val saved = listOf(from.marks(old), from.chats(emptySet()), from.reminders(), from.accounts())
        assertEquals(old[4], from.reminders().single().source)

        // Another phone: other ids, an empty index.
        val place = old.zip(run { phone.db.execSQL("DELETE FROM sms"); phone.sms("+919876500009", "first", NOW - DAY); fill() }).toMap()
        close(); context.deleteDatabase(dbName); start()
        val to = data.userData
        repeat(2) {
            @Suppress("UNCHECKED_CAST")
            to.keepMarks((saved[0] as Map<Ref, UserData.Mark>).mapKeys { place.getValue(it.key) })
            data.syncer.sync()
            @Suppress("UNCHECKED_CAST") to.keepChats(saved[1] as List<UserData.Chat>)
            @Suppress("UNCHECKED_CAST") to.keepAccounts(saved[3] as List<UserData.Account>)
            @Suppress("UNCHECKED_CAST") to.keepReminders((saved[2] as List<UserData.LinkedReminder>).map { r -> r.copy(source = r.source?.let(place::getValue)) })
            data.categories.save(school)
        }
        assertEquals(listOf("keep"), data.messages.starred().all().map { it.body })
        assertTrue(chat("+919876500001").pinned)
        assertEquals("old chat", inbox(folder = Folder.ARCHIVE).single().last!!.body)
        assertEquals("holiday", inbox(school.id).single().last!!.body)
        assertEquals(Money(120_00), data.money.entry(data.messageId(place.getValue(old[3]))).first()!!.amount)
        assertEquals("Main", data.money.accounts.first().single().name)
        assertEquals("in the bin", inbox(folder = Folder.BIN).single().last!!.body)
        val phoneBill = data.reminders.reminders(ReminderFilter.ALL).first().single()
        assertEquals("Phone", phoneBill.title)
        assertEquals(data.messageId(place.getValue(old[4])), phoneBill.sourceMessageId)
        // What was changed here is not overwritten.
        data.conversations.apply(setOf(chat("+919876500001").id), ConversationAction.MUTE)
        @Suppress("UNCHECKED_CAST") to.keepChats(saved[1] as List<UserData.Chat>)
        assertTrue(chat("+919876500001").let { it.pinned && it.muted })
    }

    /** The backup puts the messages into Android's store and gives the reminders at once, before the index has read anything. */
    @Test fun aRestoredReminderKeepsItsMessages() = test {
        fun fill() = listOf(phone.sms("VM-AIRTEL-S", "Your bill of Rs.100 on 2026-12-28", NOW - 5 * MIN), phone.sms("VM-HDFCBK-S", "Rs.100 debited XX1234 to Ravi", NOW - 4 * MIN)).map { Ref(Source.SMS, it) }
        val old = fill()
        data.syncer.sync()
        val asked = data.reminders.reminders().first().single()
        assertEquals(data.messageId(old[1]), asked.maybePaidByMessageId)
        data.reminders.setDone(asked.id, true)
        val saved = data.userData.reminders()
        assertEquals(old, saved.single().let { listOf(it.source, it.paidBy) })

        phone.db.execSQL("DELETE FROM sms"); phone.sms("+919876500009", "first", NOW - DAY)
        val new = fill()
        close(); context.deleteDatabase(dbName); start()
        data.userData.keepReminders(saved.map { it.copy(source = new[0], paidBy = new[1]) })
        suspend fun check() {
            val bill = data.reminders.reminders(ReminderFilter.ALL).first().single()
            assertTrue(bill.done)
            assertEquals(data.messageId(new[0]), bill.sourceMessageId)
            assertEquals(new, data.userData.reminders().single().let { listOf(it.source, it.paidBy) })
        }
        check()
        data.syncer.sync()
        check()
        // The payment is used: it must not answer the next bill of the same sum.
        phone.sms("VM-MYNTRA-S", "Your bill of Rs.100 on 2026-12-29", NOW - 4 * MIN - 1)
        data.syncer.sync()
        assertNull(data.reminders.reminders().first().single().maybePaidByMessageId)
    }

    /** The user said that this payment was not for the bill. The same payment, read again on another phone, must not close it. */
    @Test fun notPaidByHandStaysAfterARestore() = test {
        fun fill() = listOf(phone.sms("VM-AIRTEL-S", "Your bill of Rs.100 on 2026-12-28", NOW - 5 * MIN), phone.sms("VM-HDFCBK-S", "Rs.100 debited XX1234 to Airtel", NOW - 4 * MIN)).map { Ref(Source.SMS, it) }
        fill()
        data.syncer.sync()
        val bill = data.reminders.reminders(ReminderFilter.ALL).first().single()
        assertTrue(bill.done && !bill.doneByHand)
        data.reminders.setDone(bill.id, false)
        val saved = data.userData.reminders()
        assertTrue(saved.single().reminder.doneByHand)

        phone.db.execSQL("DELETE FROM sms"); phone.sms("+919876500009", "first", NOW - DAY)
        val new = fill()
        close(); context.deleteDatabase(dbName); start()
        data.userData.keepReminders(saved.map { it.copy(source = new[0]) })
        data.syncer.sync()
        data.rebuildIndex()
        phone.sms("VM-AIRTEL-S", "Rs.100 received for your bill", NOW)
        data.syncer.sync()
        assertFalse(data.reminders.reminders(ReminderFilter.ALL).first().single().done)
    }

    /** The other phone has read both messages before the backup gives the reminder. */
    @Test fun notPaidByHandTakesTheLinkAwayToo() = test {
        fun fill() = listOf(phone.sms("VM-AIRTEL-S", "Your bill of Rs.100 on 2026-12-28", NOW - 5 * MIN), phone.sms("VM-HDFCBK-S", "Rs.100 debited XX1234 to Airtel", NOW - 4 * MIN)).map { Ref(Source.SMS, it) }
        fill()
        data.syncer.sync()
        data.reminders.setDone(data.reminders.reminders(ReminderFilter.ALL).first().single().id, false)
        val saved = data.userData.reminders().single()

        phone.db.execSQL("DELETE FROM sms"); phone.sms("+919876500009", "first", NOW - DAY)
        val new = fill()
        close(); context.deleteDatabase(dbName); start()
        data.syncer.sync()
        data.userData.keepReminders(listOf(saved.copy(source = new[0])))
        val bill = data.reminders.reminders(ReminderFilter.ALL).first().single()
        assertEquals(listOf(false, true, null, null), listOf(bill.done, bill.doneByHand, bill.paidByMessageId, bill.maybePaidByMessageId))
        // The payment is free for the bill that it was for.
        phone.sms("AD-AIRTEL-S", "Your bill of Rs.100 on 2026-12-30", NOW - 5 * MIN)
        data.syncer.sync()
        assertEquals(data.messageId(new[1]), data.reminders.reminders(ReminderFilter.DONE).first().single().paidByMessageId)
    }

    /** Changed, but not answered: a payment that this phone found still counts. */
    @Test fun aChangedBillFromABackupKeepsItsPayment() = test {
        val id = phone.sms("VM-AIRTEL-S", "Your bill of Rs.100 on 2026-12-28", NOW - 5 * MIN)
        data.syncer.sync()
        val bill = data.reminders.reminders().first().single()
        val payment = phone.sms("VM-HDFCBK-S", "Rs.100 debited XX1234 to Airtel", NOW - 4 * MIN)
        data.syncer.sync()
        data.userData.keepReminders(listOf(UserData.LinkedReminder(bill.copy(title = "Phone", edited = true), Ref(Source.SMS, id), null)))
        val now = data.reminders.reminders(ReminderFilter.ALL).first().single()
        assertEquals(listOf<Any?>("Phone", true, data.messageId(Ref(Source.SMS, payment))), listOf(now.title, now.done, now.paidByMessageId))
    }

    /** The next round has no message yet. The backup must still know whose bill it will be. */
    @Test fun theNextRoundOfARepeatingBillMeetsItsBillAfterARestore() = test {
        suspend fun all() = data.reminders.reminders(ReminderFilter.ALL).first()
        phone.sms("VM-AIRTEL-S", "Your bill of Rs.100 XX1234 on 2026-12-28", NOW - 5 * MIN)
        data.syncer.sync()
        data.reminders.save(all().single().copy(title = "Phone", repeat = Repeat.MONTHLY))
        data.reminders.setDone(all().single().id, true)
        data.reminders.snooze(all().single { !it.done }.id, NOW + 26 * DAY)
        val saved = data.userData.reminders()
        assertEquals(2, saved.size)

        suspend fun otherPhone() { phone.db.execSQL("DELETE FROM sms"); close(); context.deleteDatabase(dbName); start() }
        suspend fun check() {
            data.syncer.sync()
            val next = all().single { !it.done }
            assertEquals(listOf<Any?>(Money(120_00), Repeat.MONTHLY, NOW + 26 * DAY), listOf(next.amount, next.repeat, next.snoozedUntil))
        }
        otherPhone()
        data.userData.keepReminders(saved.map { it.copy(source = null) })
        phone.sms("VM-AIRTEL-S", "Your bill of Rs.120 XX1234 on 2027-01-27", NOW)
        check()
        // The bill can also be there first.
        otherPhone()
        phone.sms("VM-AIRTEL-S", "Your bill of Rs.120 XX1234 on 2027-01-27", NOW)
        data.syncer.sync()
        repeat(2) { data.userData.keepReminders(saved.map { it.copy(source = null) }) }
        check()
    }

    /** The form was open on the empty round when its bill came: that bill is found, also when it is paid already. */
    @Test fun theBillOfARoundIsFound() = test {
        suspend fun all() = data.reminders.reminders(ReminderFilter.ALL).first()
        phone.sms("VM-AIRTEL-S", "Your bill of Rs.100 XX1234 on 2026-12-28", NOW - 5 * MIN)
        data.syncer.sync()
        data.reminders.save(all().single().copy(repeat = Repeat.MONTHLY))
        data.reminders.setDone(all().single().id, true)
        val round = all().single { !it.done }
        assertEquals(null, data.reminders.billOf(round))
        phone.sms("VM-AIRTEL-S", "Your bill of Rs.120 XX1234 on 2027-01-27", NOW)
        data.syncer.sync()
        assertEquals(null, data.reminders.reminder(round.id).first())
        assertEquals(Money(120_00), data.reminders.billOf(round)!!.amount)
        data.reminders.setDone(all().single { !it.done }.id, true)
        assertEquals(Money(120_00), data.reminders.billOf(round)!!.amount)
    }

    /** The message is deleted, and the reminder still belongs to a locked chat. Its title is the user's own. */
    @Test fun aRestoredReminderOfALockedChatStaysCovered() = test {
        val sms = data.arrival(Ref(0, phone.sms("VM-AIRTEL-S", "Your bill of Rs.100 on 2026-12-28", NOW - 5 * MIN)))!!.message
        data.arrival(Ref(0, phone.sms("VM-AIRTEL-S", "Welcome", NOW - 4 * MIN)))
        data.reminders.save(data.reminders.reminders().first().single().copy(title = "Private"))
        val saved = data.userData.reminders().map { it.copy(source = null) }
        phone.db.execSQL("DELETE FROM sms"); close(); context.deleteDatabase(dbName); start()
        data.arrival(Ref(0, phone.sms("VM-AIRTEL-S", "Welcome", NOW - 4 * MIN)))
        data.userData.keepReminders(saved)
        assertEquals("Private", data.reminders.reminders().first().single().title)
        data.settings.update { it.copy(lock = LockSettings(chats = setOf(sms.conversationId)).with(LockScope.CHOSEN_CHATS, true)) }
        val covered = data.reminders.reminders().first { list -> list.all { it.covered } }.single()
        assertFalse("Private" in covered.title)
    }

    /** The backup knows the bill by its month, this phone by its day. */
    @Test fun aRestoredReminderWithAnotherIdIsNotASecondOne() = test {
        val id = phone.sms("VM-AIRTEL-S", "Your bill of Rs.100 on 2026-12-28", NOW - 5 * MIN)
        data.syncer.sync()
        val bill = data.reminders.reminders().first().single()
        data.userData.keepReminders(listOf(UserData.LinkedReminder(bill.copy(id = com.dhananjaytech.messages.model.ReminderId("bill:hdr:AIRTEL::m2026-12"), title = "Phone", edited = true), Ref(Source.SMS, id), null)))
        assertEquals("Phone", data.reminders.reminders().first().single().title)
    }

    /** The real reading engine behind the same data layer, with invented messages in the usual shapes. */
    @Test fun theRealEngineSortsAnInbox() = test {
        close(); start(RuleIntel())
        phone.sms("VM-HDFCBK-T", "482913 is your OTP for login. Valid for 10 minutes. Do not share it with anyone. -HDFC Bank", NOW - 1 * MIN)
        phone.sms("AD-HDFCBK-S", "Rs.1,250.00 debited from A/c XX4321 on 25-12-26 to VPA example1@upi. Avl bal Rs.10,500.00 -HDFC Bank", NOW - 2 * MIN)
        phone.sms("+919876500001", "Are you coming for dinner tonight?", NOW - 3 * MIN)
        data.syncer.sync()
        assertEquals("482913", (chat("HDFC Bank", CategoryId.OTP).last!!.insight!!.detail as com.dhananjaytech.messages.intel.Detail.Otp).code)
        val payment = data.money.recent(5).first().single()
        assertEquals(Money(1_250_00), payment.amount)
        assertFalse(payment.incoming)
        assertEquals(Money(10_500_00), data.money.accounts.first().single().balance)
        assertEquals(CategoryId.PERSONAL, chat("+919876500001").category)
        assertNotNull(data.search.search(SearchQuery("1250")).all().singleOrNull())
    }
}
