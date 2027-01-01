package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.repo.CategoryStore
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryOrigin
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.RuleSource
import com.dhananjaytech.messages.model.SortRule
import kotlinx.coroutines.flow.first
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** How far a correction of the user reaches, and that a preview says what Save does. */
class CorrectionScopeTest : DataTest() {
    private val school = Category(CategoryId("school"), "School", CategoryOrigin.OWN, 0, "education")
    private suspend fun undo() { data.undo.undo(assertNotNull(data.undo.pending.value).id) }
    private suspend fun places() = (inbox() + inbox(CategoryId.SPAM)).associate { c -> texts(c).joinToString { it.body } to c.category }
    private suspend fun arrive(sender: String, body: String) = data.arrival(Ref(Source.SMS, phone.sms(sender, body, ++clock.time)))!!.conversation.category

    private suspend fun bank() {
        phone.sms("VM-HDFCBK-P", "sale on cards", NOW - 4 * MIN)
        phone.sms("VM-HDFCBK-S", "OTP 123456", NOW - 3 * MIN)
        phone.sms("VM-HDFCBK-S", "Rs.500 debited XX1234 to Ravi", NOW - 2 * MIN)
        phone.sms("VM-HDFCBK-S", "Your bill of Rs.900 is due on 2026-12-28", NOW - MIN)
        data.syncer.sync()
        data.categories.save(school)
    }

    @Test fun alwaysMeansThisKindOfMessageOfACompany() = test {
        bank()
        data.conversations.move(setOf(chat("HDFC Bank", CategoryId.OFFERS).id), school.id, always = true)
        assertEquals(school.id, places()["sale on cards"])
        assertEquals(listOf(school.id, CategoryId.OTP, CategoryId.MONEY, CategoryId.BILLS),
            listOf(arrive("AD-HDFCBK-P", "big sale"), arrive("AD-HDFCBK-S", "OTP 654321"), arrive("AD-HDFCBK-S", "Rs.7 debited XX1234 to Ravi"), arrive("AD-HDFCBK-S", "Your bill of Rs.9 is due on 2026-12-29")))
        val rule = data.categories.rules.first().single()
        assertEquals(RuleSource.CORRECTION, rule.source)
        assertEquals(listOf(RuleCondition.SenderIs("hdr:HDFCBK"), RuleCondition.InTab(CategoryId.OFFERS)), rule.conditions)
        assertEquals(0, data.categories.preview(rule).first().messageCount)
    }

    @Test fun aSecondCorrectionReplacesTheOneOfTheSameMessagesOnly() = test {
        bank()
        data.conversations.move(setOf(chat("HDFC Bank", CategoryId.OFFERS).id), school.id, always = true)
        data.conversations.move(setOf(chat("HDFC Bank", CategoryId.BILLS).id), CategoryId.MONEY, always = true)
        assertEquals(2, data.categories.rules.first().size)
        data.conversations.move(setOf(chat("HDFC Bank", school.id).id), CategoryId.SERVICES, always = true)
        assertEquals(setOf(CategoryId.SERVICES, CategoryId.MONEY), data.categories.rules.first().map { it.target }.toSet())
        assertEquals(CategoryId.SERVICES, arrive("VM-HDFCBK-P", "sale again"))
        assertEquals(CategoryId.MONEY, arrive("VM-HDFCBK-S", "Your bill of Rs.8 is due on 2026-12-30"))
        undo()
        assertEquals(school.id, places().entries.first { "sale on cards" in it.key }.value)
    }

    /** An app before this one sent everything of the sender to one tab. */
    @Test fun aWideCorrectionOfBeforeStaysForTheOtherMessages() = test {
        bank()
        data.categories.saveRule(SortRule("fix:hdr:HDFCBK", school.id, listOf(RuleCondition.SenderIs("hdr:HDFCBK")), source = RuleSource.CORRECTION))
        val code = texts(inbox(school.id).single()).first { "OTP" in it.body }
        data.conversations.moveMessage(code.id, CategoryId.OTP)
        assertEquals(CategoryId.OTP, places()["OTP 123456"])
        data.conversations.move(setOf(chat("HDFC Bank", CategoryId.OTP).id), CategoryId.PERSONAL, always = true)
        assertEquals(CategoryId.PERSONAL, arrive("VM-HDFCBK-S", "OTP 222222"))
        assertEquals(school.id, arrive("VM-HDFCBK-P", "sale again"))
        // The chat that the wide one filled goes on as a whole, and then nothing of the wide one is left.
        data.conversations.move(setOf(chat("HDFC Bank", school.id).id), CategoryId.SERVICES, always = true)
        assertEquals(emptyList(), inbox(school.id))
        assertEquals(CategoryId.TRAVEL, arrive("VM-HDFCBK-S", "PNR 1234567890 to Mumbai on 2026-12-30"))
    }

    @Test fun oneMessageOfACompanyMovesAlone() = test {
        phone.sms("VM-DLVRY-S", "parcel A1 is sent", NOW - 2 * MIN)
        phone.sms("VM-DLVRY-S", "parcel B2 is sent", NOW - MIN)
        data.syncer.sync()
        data.conversations.moveMessage(texts(inbox().single()).first { "A1" in it.body }.id, CategoryId.PERSONAL)
        assertEquals(mapOf("parcel A1 is sent" to CategoryId.PERSONAL, "parcel B2 is sent" to CategoryId.ORDERS), places())
        assertEquals(CategoryId.ORDERS, arrive("VM-DLVRY-S", "parcel C3 is sent"))
        assertTrue(data.categories.rules.first().isEmpty())
    }

    @Test fun aMessageOfAPersonTakesItsOneChatAlong() = test {
        phone.sms("+919000000001", "hello", NOW - 2 * MIN)
        phone.sms("+919000000001", "again", NOW - MIN)
        data.syncer.sync()
        data.conversations.move(setOf(inbox().single().id), CategoryId.OFFERS, always = true)
        data.conversations.moveMessage(texts(inbox().single()).last().id, CategoryId.SERVICES)
        assertEquals(CategoryId.SERVICES, inbox().single().category)
        assertEquals(2, texts(inbox().single()).size)
        assertTrue(data.categories.rules.first().isEmpty(), "the older correction of this chat is over")
    }

    // ---------- the preview ----------

    @Test fun thePreviewKnowsATabThatIsNotSavedYet() = test {
        phone.sms("VM-GVSCHL-S", "Fees notice", NOW)
        data.syncer.sync()
        val rule = SortRule("r", school.id, listOf(RuleCondition.BodyContains("fees")))
        assertEquals(1, data.categories.preview(rule).first().messageCount)
        data.categories.save(school); data.categories.saveRule(rule)
        assertEquals(1, inbox(school.id).size)
    }

    @Test fun thePreviewOfAnEditedRuleKeepsItsPlace() = test {
        phone.sms("VM-GVSCHL-S", "Fees notice", NOW)
        phone.sms("VM-GVSCHL-S", "Holiday tomorrow", NOW - MIN)
        data.syncer.sync()
        data.categories.save(school)
        data.categories.saveRule(SortRule("old", school.id, listOf(RuleCondition.BodyContains("holiday"))))
        data.categories.saveRule(SortRule("new", CategoryId.OFFERS, listOf(RuleCondition.BodyContains("fees"))))
        val edited = SortRule("old", school.id, listOf(RuleCondition.SenderContains("gvschl")))
        val said = data.categories.preview(edited).first().messageCount
        val before = inbox(school.id).sumOf { texts(it).size }
        data.categories.saveRule(edited)
        assertEquals(inbox(school.id).sumOf { texts(it).size } - before, said)
        assertEquals(CategoryId.OFFERS, places()["Fees notice"])
    }

    @Test fun aWholeWordIsNotFoundInsideAnother() = test {
        phone.sms("VM-CITYGS-S", "Your gas is booked", NOW)
        phone.sms("VM-CITYGS-S", "Gasoline prices", NOW - MIN)
        phone.sms("VM-CITYGS-S", "गैसवाला आया", NOW - 2 * MIN)
        data.syncer.sync()
        data.categories.save(school)
        fun rule(text: String, whole: Boolean) = SortRule("r", school.id, listOf(RuleCondition.BodyContains(text, whole)))
        assertEquals(1, data.categories.preview(rule("gas", true)).first().messageCount)
        assertEquals(2, data.categories.preview(rule("gas", false)).first().messageCount)
        assertEquals(0, data.categories.preview(rule("गैस", true)).first().messageCount)
        assertEquals(1, data.categories.preview(rule("गैस", false)).first().messageCount)
        data.categories.saveRule(rule("gas", true))
        assertEquals(listOf("Your gas is booked"), texts(inbox(school.id).single()).map { it.body })
    }

    // ---------- what a message is about ----------

    @Test fun aCorrectedSpendingCategoryIsInEveryAnswer() = test {
        phone.sms("VM-HDFCBK-S", "Rs.250 debited XX1234 to Corner", NOW - 3 * MIN)
        phone.sms("VM-DLVRY-S", "parcel A1 is sent", NOW - 2 * MIN)
        phone.sms("VM-AIRTEL-S", "Your bill of Rs.900 is due on 2026-12-28", NOW - MIN)
        data.syncer.sync()
        suspend fun find(part: String) = inbox().first { part in it.last!!.body }.last!!
        data.money.correct(find("Corner").id, Correction(spendCategory = "health"), remember = false)
        data.money.setSpendCategory(find("A1").id, "health")
        data.money.setSpendCategory(find("bill").id, "health")
        suspend fun check() {
            assertEquals("health", (find("Corner").insight!!.detail as Detail.Transaction).spendCategory)
            assertEquals("health", find("A1").insight!!.topic)
            assertEquals("health", (find("bill").insight!!.detail as Detail.Bill).spendCategory)
            assertEquals("health", data.messages.message(find("A1").id).first()!!.insight!!.topic)
        }
        check()
        data.rebuildIndex()
        check()
        data.money.setSpendCategory(find("A1").id, null)
        assertEquals(null, find("A1").insight!!.topic)
    }

    @Test fun aHealthBillWithPremiumIsNotAnInsurance() = test {
        intel.facts = { b -> if ("premium" in b) MessageKind.BILL to Detail.Bill(null, null, null, NOW + 5 * DAY, null, if ("hospital" in b) "health" else "bills") else null }
        phone.sms("VM-CAREHS-S", "hospital: pay for the premium check-up", NOW - 3 * MIN)
        phone.sms("VM-SAFEHS-S", "hospital cover: premium of your policy", NOW - 2 * MIN)
        phone.sms("VM-SAFELF-S", "premium is due", NOW - MIN)
        data.syncer.sync()
        val kinds = data.reminders.reminders(ReminderFilter.ALL).first().associate { r -> data.messages.message(r.sourceMessageId!!).first()!!.body to r.kind }
        assertEquals(mapOf("hospital: pay for the premium check-up" to ReminderKind.BILL, "hospital cover: premium of your policy" to ReminderKind.INSURANCE, "premium is due" to ReminderKind.INSURANCE), kinds)
    }

    // ---------- tabs by topic ----------

    private suspend fun mutedMoney() {
        phone.sms("VM-HDFCBK-S", "Rs.500 debited XX1234 to Ravi", NOW - 9 * MIN)
        data.syncer.sync()
        data.conversations.apply(setOf(chat("HDFC Bank", CategoryId.MONEY).id), ConversationAction.MUTE)
    }

    @Test fun aNewChatInATopicTabIsAsQuietAsTheOneItComesFrom() = test {
        mutedMoney()
        val sent = clock.time + MIN
        assertTrue(assertNotNull(data.preview("VM-HDFCBK-S", "Rs.250 debited XX1234 to Zomato", null, sent, sent, null)).conversation.muted)
        assertEquals(CategoryId.FOOD, arrive("VM-HDFCBK-S", "Rs.250 debited XX1234 to Zomato"))
        val meal = chat("HDFC Bank", CategoryId.FOOD)
        assertTrue(meal.muted)
        data.conversations.apply(setOf(meal.id), ConversationAction.UNMUTE)
        arrive("VM-HDFCBK-S", "Rs.350 debited XX1234 to Zomato")
        assertFalse(chat("HDFC Bank", CategoryId.FOOD).muted, "the user's own choice stays")
        // Codes are another chat, and nobody muted it.
        arrive("VM-HDFCBK-S", "OTP 123456")
        assertFalse(chat("HDFC Bank", CategoryId.OTP).muted)
    }

    @Test fun aChatThatIsHeardStaysSoWhenTheIndexIsMadeAgain() = test {
        phone.sms("VM-HDFCBK-S", "Rs.250 debited XX1234 to Zomato", NOW - 10 * MIN)
        mutedMoney()
        assertFalse(chat("HDFC Bank", CategoryId.FOOD).muted)
        data.rebuildIndex()
        assertFalse(chat("HDFC Bank", CategoryId.FOOD).muted)
        assertTrue(chat("HDFC Bank", CategoryId.MONEY).muted)
    }

    private val loan = Category(CategoryId("spend-emi/loan"), origin = CategoryOrigin.SPENDING, colour = 0, iconKey = "emi/loan", spendCategory = "emi/loan")

    @Test fun aTabWithASlashInItsNameHoldsItsChats() = test {
        intel.names = { if (it.counterparty == "Lender") it.copy(spendCategory = "EMI/Loan") else it }
        phone.sms("VM-HDFCBK-S", "Rs.250 debited XX1234 to Lender", NOW - MIN)
        data.syncer.sync()
        data.categories.save(loan)
        val chat = inbox(loan.id).single()
        assertEquals(loan.id, chat.category)
        data.conversations.apply(setOf(chat.id), ConversationAction.PIN)
        phone.sms("VM-HDFCBK-S", "Rs.350 debited XX1234 to Lender", NOW)
        data.syncer.sync()
        assertTrue(inbox(loan.id).single().pinned)
        assertEquals(2, data.categories.unreadCounts().first()[loan.id])
        data.conversations.move(setOf(chat.id), CategoryId.BILLS, always = true)
        assertEquals(CategoryId.BILLS, inbox().single().category)
        assertEquals(listOf(RuleCondition.SenderIs("hdr:HDFCBK"), RuleCondition.InTab(loan.id)), data.categories.rules.first().single().conditions)
    }

    /** What the app before this one had stored for such a tab. */
    @Test fun anUpdateFindsTheChatsOfATabWithASlash() = test {
        intel.names = { it.copy(spendCategory = "EMI/Loan") }
        phone.sms("VM-HDFCBK-S", "Rs.250 debited XX1234 to Lender", NOW - MIN)
        CategoryStore(data.db.user()).store(CategoryStore.BUILT_IN + loan); restart()
        data.syncer.sync()
        data.conversations.apply(setOf(inbox().single().id), ConversationAction.PIN)
        data.db.openHelper.writableDatabase.execSQL("UPDATE conversation SET category = 'loan'")
        data.db.openHelper.writableDatabase.execSQL("UPDATE chat_state SET chat = 'hdr:HDFCBK/spend-emi'")
        close(); intel.version = 2; start()
        data.syncer.sync()
        assertEquals(loan.id, inbox().single().category)
        assertTrue(inbox().single().pinned)
        assertEquals(listOf("hdr:HDFCBK"), rows("SELECT chat FROM chat_state"))
    }
}
