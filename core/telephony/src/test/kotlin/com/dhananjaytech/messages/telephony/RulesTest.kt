package com.dhananjaytech.messages.telephony

import android.app.Activity
import android.telephony.SmsManager
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.SendError
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimChoice
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SimLook
import com.dhananjaytech.messages.model.SimRule
import com.dhananjaytech.messages.model.SimSettings
import com.dhananjaytech.messages.model.argb
import com.dhananjaytech.messages.model.settings.AppLanguage
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LanguageSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.telephony.notify.Button
import com.dhananjaytech.messages.telephony.notify.ChannelKey
import com.dhananjaytech.messages.telephony.notify.Copy
import com.dhananjaytech.messages.telephony.notify.Face
import com.dhananjaytech.messages.telephony.notify.Plan
import com.dhananjaytech.messages.telephony.notify.Words
import com.dhananjaytech.messages.telephony.notify.speaking
import com.dhananjaytech.messages.telephony.send.Cost
import com.dhananjaytech.messages.telephony.send.ReportStatus
import com.dhananjaytech.messages.telephony.send.SendResult
import com.dhananjaytech.messages.telephony.sim.SimFacts
import com.dhananjaytech.messages.telephony.sim.Sims
import com.dhananjaytech.messages.telephony.sim.Sims.Companion.dressed
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The small rules, one by one. */
@RunWith(RobolectricTestRunner::class)
class RulesTest {
    private val airtel = Sim(SimId(1), 0, "Airtel", null, 0)
    private val jio = Sim(SimId(2), 1, "Jio", null, 0)
    private val both = listOf(airtel, jio)

    @Test fun `which SIM`() {
        assertEquals(jio, Sims.pick(both, SimChoice(SimRule.SAME_SIM), SimId(2)))
        assertNull(Sims.pick(both, SimChoice(SimRule.SAME_SIM), null), "unknown: ask")
        assertNull(Sims.pick(both, SimChoice(SimRule.SAME_SIM), SimId(9)), "that SIM is gone: ask")
        assertNull(Sims.pick(both, SimChoice(SimRule.FIXED, SimId(9)), SimId(1)), "the chosen SIM is gone: ask")
        assertNull(Sims.pick(both, SimChoice(SimRule.ASK), SimId(1)))
        assertEquals(airtel, Sims.pick(listOf(airtel), SimChoice(SimRule.FIXED, SimId(9)), null), "one SIM")
        assertNull(Sims.pick(emptyList(), SimChoice(SimRule.SAME_SIM), SimId(1)))
    }

    @Test fun `which SIM answers in a notification`() {
        val same = SimChoice(SimRule.SAME_SIM)
        fun fixed(sub: Int) = SimChoice(SimRule.FIXED, SimId(sub))
        assertEquals(SimId(2), Sims.answer(both, null, fixed(2), SimId(1)))
        assertNull(Sims.answer(both, null, fixed(9), SimId(1)), "the SIM of the rule is gone")
        assertNull(Sims.answer(both, SimId(9), same, SimId(1)), "the SIM of the chat is gone")
        assertNull(Sims.answer(listOf(airtel), SimId(9), same, SimId(1)), "also when only one is left")
        assertNull(Sims.answer(listOf(airtel), null, same, SimId(9)), "it came on a SIM that is gone")
        assertEquals(SimId(1), Sims.answer(listOf(airtel), null, fixed(9), SimId(1)), "with one SIM the settings do not show the rule")
        assertEquals(SimId(1), Sims.answer(listOf(airtel), null, same, null), "nobody names a SIM, and there is one")
        assertNull(Sims.answer(both, null, same, null))
        assertEquals(SimId(2), Sims.answer(emptyList(), null, fixed(2), SimId(1)), "Android does not say which SIMs there are")
    }

    @Test fun `names and colours of the user`() {
        val looks = SimSettings(looks = mapOf(1 to SimLook("Work", argb(0xFF112233), "WK"), 2 to SimLook(" ", null, " ")))
        val first = SimFacts(1, 0, "Airtel", null).dressed(looks)
        assertEquals("Work" to argb(0xFF112233), first.label to first.colour)
        val second = SimFacts(2, 1, "Jio", null).dressed(looks)
        assertNull(second.label)
        assertEquals("WK" to null, first.shortName to second.shortName)
        assertTrue(second.colour != first.colour)
    }

    @Test fun `what a result code means`() {
        assertTrue(SendResult.ofSms(Activity.RESULT_OK, false).ok)
        assertEquals(SendError.AIRPLANE_MODE, SendResult.ofSms(SmsManager.RESULT_ERROR_RADIO_OFF, true).error)
        assertEquals(SendError.NO_SERVICE, SendResult.ofSms(SmsManager.RESULT_ERROR_NO_SERVICE, false).error)
        assertEquals(SendError.TOO_MANY, SendResult.ofSms(SmsManager.RESULT_ERROR_LIMIT_EXCEEDED, false).error)
        assertEquals(SendError.OTHER, SendResult.ofSms(SmsManager.RESULT_ERROR_GENERIC_FAILURE, false).error)
        assertEquals(SendError.NO_SERVICE, SendResult.ofSms(SmsManager.RESULT_RIL_RADIO_NOT_AVAILABLE, false).error)
        assertEquals(SendError.OTHER, SendResult.ofMms(SmsManager.MMS_ERROR_HTTP_FAILURE, false).error)
        assertEquals(SendError.NO_SERVICE, SendResult.ofMms(SmsManager.MMS_ERROR_NO_DATA_NETWORK, false).error)
        assertEquals(listOf(ReportStatus.DELIVERED, ReportStatus.WAITING, ReportStatus.WAITING, ReportStatus.WAITING, ReportStatus.FAILED, ReportStatus.FAILED), listOf(0, 1, 2, 0x20, 0x40, 0x60).map(ReportStatus::of))
    }

    @Test fun `cost of a message`() {
        assertEquals(1 to 155, Cost.of("Hello", 0, 1, true).run { smsParts to charsLeftInPart })
        assertEquals(1 to 64, Cost.of("नमस्ते", 0, 1, true).run { smsParts to charsLeftInPart })
        assertEquals(2, Cost.of("x".repeat(161), 0, 1, true).smsParts)
        assertTrue(Cost.of("Hi", 0, 3, groupAsMms = true).asMms)
        assertFalse(Cost.of("Hi", 0, 3, groupAsMms = false).asMms)
        assertTrue(Cost.of("Hi", 1, 1, groupAsMms = false).asMms)
    }

    @Test fun `words of a notification`() {
        val words = Words(RuntimeEnvironment.getApplication(), FakeData.NOW, ZoneId.of(FakeData.ZONE))
        assertEquals("482 916", words.spaced("482916"))
        assertEquals("4821", words.spaced("4821"))
        assertEquals("AB12CD", words.spaced("AB12CD"))
        assertEquals("₹12,345", words.money(Money(1_234_500)))
        assertEquals("₹699.50", words.money(Money(69_950)))
        assertEquals(listOf("Due today", "Due tomorrow", "Due 28 Dec", "Was due 20 Dec"), listOf(25, 26, 28, 20).map { words.due(FakeData.dec(it, 23)) })
        assertEquals("Pay at [link] now", words.withoutLinks("Pay at http://a.example/x now"))
        assertEquals("[link]", words.withoutLinks("sbi-kyc.example.com/pay"))
        assertEquals("Unknown sender", words.sender(""))
        assertEquals(listOf("Asks for a secret. No network", "No network", "No network", ""), listOf(words.sentences("Asks for a secret", "No network"), words.sentences(null, "No network"), words.sentences("No network", " "), words.sentences(null, null)))
    }

    private fun words(language: AppLanguage?, use24Hour: Boolean? = null) =
        LanguageSettings(language, use24Hour).let { Words(RuntimeEnvironment.getApplication().speaking(it), FakeData.NOW, ZoneId.of(FakeData.ZONE), it.use24Hour) }

    @Test fun `every language keeps the digits 0 to 9`() {
        for (language in AppLanguage.entries) words(language).run {
            val all = listOf(day(FakeData.dec(28)), dayTime(FakeData.dec(28, 18)), hour(9), money(Money(1_234_500)), money(Money(1_250, "USD")))
            assertTrue(all.all { text -> text.any { it in '0'..'9' } && text.none { it.isDigit() && it !in '0'..'9' } }, "$language $all")
        }
    }

    @Test fun `the phone's own language keeps the digits 0 to 9 too`() {
        RuntimeEnvironment.setQualifiers("mr-rIN")
        val day = words(null).day(FakeData.dec(28))
        assertTrue("28" in day && "Dec" !in day, day)
    }

    @Test fun `the user's clock, not the one of the phone`() {
        fun String.plain() = replace('\u202F', ' ').lowercase()
        assertEquals(listOf("28 dec, 6:00 pm", "9 am"), words(AppLanguage.ENGLISH, false).run { listOf(dayTime(FakeData.dec(28, 18)).plain(), hour(9).plain()) })
        assertEquals(listOf("28 dec, 18:00", "09:00"), words(AppLanguage.ENGLISH, true).run { listOf(dayTime(FakeData.dec(28, 18)).plain(), hour(9).plain()) })
    }

    @Test fun `phones where a copy needs a window`() {
        assertTrue(Copy.needsWindow("Xiaomi", "Redmi"))
        assertTrue(Copy.needsWindow("vivo", "vivo"))
        assertFalse(Copy.needsWindow("OnePlus", "OnePlus"))
        assertFalse(Copy.needsWindow("Google", "google"))
    }

    private fun plan(body: String, from: String = Phone.ASHA, all: AppSettings = AppSettings(), flash: Boolean = false, change: (com.dhananjaytech.messages.model.Conversation) -> com.dhananjaytech.messages.model.Conversation = { it }): Plan? {
        val arrival = FakePorts(FakeStore.install()).sort(MessageId("x"), from, body, FakeData.NOW, 1)
        return Plan.of(arrival.copy(conversation = change(arrival.conversation)), all, flash)
    }

    @Test fun `what each message becomes`() {
        assertEquals(Face.CHAT, plan("Hello")!!.face)
        assertEquals(Face.CODE, plan("Your code is 482916", "JD-SWIGGY-T")!!.face)
        assertNull(plan("Hello") { it.copy(blocked = true) }, "blocked people make no sound and no notification")
        assertTrue(plan("Hello") { it.copy(muted = true) }!!.silent)
        val scam = plan("scam")!!
        assertEquals(ChannelKey.Scam to null, scam.channel to scam.code)
        val quiet = AppSettings().let { it.copy(spam = it.spam.copy(scamWarnings = false)) }
        assertNull(plan("scam", all = quiet), "warnings are off, and Spam is off")
    }

    @Test fun `a locked chat hides its text`() {
        val all = AppSettings().let { it.copy(lock = LockSettings(LockScope.CHOSEN_CHATS, setOf(com.dhananjaytech.messages.model.ConversationId("chat:${Phone.ASHA}")))) }
        assertTrue(plan("Hello", all = all)!!.hideText)
        assertFalse(plan("Hello", Phone.RAVI, all)!!.hideText)
    }

    @Test fun `class 0 rings even in a silent category`() {
        val all = AppSettings().let { it.copy(notifications = it.notifications.copy(categories = mapOf(CategoryId.PERSONAL to NotifyMode.NONE))) }
        assertNull(plan("Hello", all = all))
        assertEquals(ChannelKey.New, plan("Hello", all = all, flash = true)!!.channel)
    }

    @Test fun `never more than three buttons`() {
        for (body in listOf("Hello", "Your code is 482916", "bill of 1", "delivery", "scam")) assertTrue(plan(body)!!.buttons.size <= 3)
        assertEquals(listOf(Button.PAID, Button.REMIND, Button.READ), plan("bill of 1", "JD-AIRTEL-T")!!.buttons)
    }

    @Test fun `the same number in two ways`() {
        assertTrue(sameNumber("+91 90000 00001", "090000-00001", "in"))
        assertTrue(sameNumber("+91 90000 00001", "919000000001", "in"), "without the plus")
        assertTrue(sameNumber("+971 50 123 4567", "971501234567", "in"), "without the plus, from another country")
        assertFalse(sameNumber("+919000000001", "+919000000002", "in"))
        assertFalse(sameNumber("+91 90000 00001", "+98 90000 00001", "in"), "another country")
        assertFalse(sameNumber("90000 00001", "+98 90000 00001", "in"), "another country, and one side does not say its own")
        assertFalse(sameNumber("90000 00001", "+91 90000 00001", "us"), "for this SIM it is no Indian number")
        assertTrue(sameNumber("90000 00001", "+91 90000 00001", null), "nobody knows the SIM")
        assertFalse(sameNumber("+91 90000 00001", "+98 90000 00001", null))
        assertFalse(sameNumber("", "", "in"))
        assertTrue(sameNumber("121", "121", "in"))
    }

    @Test fun `every amount is covered while Money is locked, and nothing else`() {
        val words = words(AppLanguage.ENGLISH)
        for ((text, quiet) in listOf(
            "Send ₹500 now" to "Send # now", "Rs. 1,499.00 only" to "# only", "INR 5 lakh" to "#", "500 rupees back" to "# back", "pay 500/- today" to "pay # today",
            "Room 12 Rs 500" to "Room #", "५०० रुपये" to "#", "रु 500 दो" to "# दो", "₹12,34,567.89 due" to "# due", "Code 482916, Rs 459" to "Code 482916, #",
            "24 hours 5 left" to "24 hours 5 left", "Dinner at 8?" to "Dinner at 8?", "Call +919000000001" to "Call +919000000001",
        )) assertEquals(quiet.replace("#", "₹ ••••"), words.quiet(text))
    }

    @Test fun `a payment says what it is and with whom, never how much`() {
        val ports = FakePorts(FakeStore.install())
        fun said(change: (Detail.Transaction) -> Detail) = ports.sort(MessageId("x"), "JD-HDFCBK-T", "Rs 459 debited", FakeData.NOW, 1).message.insight!!.let { words(AppLanguage.ENGLISH).payment(it.copy(detail = change(it.detail as Detail.Transaction))) }
        assertEquals("Payment · Zepto", said { it })
        assertEquals("Payment", said { it.copy(counterparty = null) })
        assertEquals(listOf("Payment failed · Zepto", "Payment pending · Zepto", "Upcoming payment · Zepto"), listOf(Detail.Transaction.Status.FAILED, Detail.Transaction.Status.PENDING, Detail.Transaction.Status.UPCOMING).map { status -> said { it.copy(status = status) } })
        assertEquals("Bill", said { Detail.Bill("Airtel", null, null, null, null, "Phone") })
    }

    @Test fun `behind a lock a message has no code and no button that tells what it is`() {
        for (part in listOf(LockScope.WHOLE_APP, LockScope.CHOSEN_CHATS)) for (body in listOf("Your code is 482916", "bill of 699", "delivery")) {
            val plan = plan(body, "JD-SWIGGY-T", AppSettings().let { it.copy(lock = LockSettings(part, setOf(com.dhananjaytech.messages.model.ConversationId("chat:JD-SWIGGY-T")))) })!!
            assertEquals(listOf(true, Face.CHAT, null, emptyList<Button>()), listOf(plan.hideText, plan.face, plan.code, plan.buttons), "$part $body")
        }
    }
}
