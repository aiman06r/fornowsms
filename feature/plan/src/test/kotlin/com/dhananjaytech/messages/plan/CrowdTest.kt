package com.dhananjaytech.messages.plan

import android.content.Context
import android.content.res.Configuration
import android.telephony.TelephonyManager
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.design.component.OrdersColor
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.text.Times
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AccountKind
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.MoneyRepository
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.plan.common.Load
import com.dhananjaytech.messages.plan.common.icon
import com.dhananjaytech.messages.plan.common.kindColours
import com.dhananjaytech.messages.plan.edit.draftFrom
import com.dhananjaytech.messages.plan.reminders.RemindersModel
import com.dhananjaytech.messages.plan.reminders.cleanSender
import com.dhananjaytech.messages.plan.reminders.dayOnly
import com.dhananjaytech.messages.plan.reminders.firstWords
import com.dhananjaytech.messages.plan.reminders.toSend
import com.dhananjaytech.messages.plan.text.Dates
import com.dhananjaytech.messages.plan.text.homeCurrency
import com.dhananjaytech.messages.plan.text.main
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private const val TALL = "en-rIN-w390dp-h2200dp-xhdpi"

/** Both pages with as much and as unclear data as the emulator run of 25 Dec: docs/build/emulator-run. */
@Config(qualifiers = TALL)
class CrowdTest : Stage() {
    private fun dec(day: Int, hour: Int = 0, minute: Int = 0) = FakeData.dec(day, hour, minute)
    private val senders = listOf("AK-PORTAL", "AD-MYAPPS", "AK-SCHOOL-S", "VM-CLINIC-S", "AX-FLYNOW", "JD-POWERCO-S")
    private val bodies = listOf(
        "Your parcel is out for delivery and will reach you today.",
        "Dear Customer, your slot for the annual fire drill of block B is booked for 25 Dec 8:45 AM. Fee 4500.",
        "Parents meeting for class 5 is on 25 Dec at 8:45 AM in the main hall. Please be on time.",
        "Your visit is confirmed for 26 Dec, 10 AM.",
        "Your booking is confirmed for 26 Dec.",
        "Your bill of 64075 is due on 28 Dec.",
    )

    private fun of(id: Int, kind: ReminderKind, sender: Int, at: Long, detail: Detail?, allDay: Boolean = false, amount: Money? = null, title: String = senders[sender]) =
        Reminder(ReminderId("c$id"), kind, title, at, allDay, amount, sourceMessageId = MessageId("s$sender"), detail = detail)

    private fun parcel(at: Long, item: String? = null) = Detail.Parcel(item, null, null, Detail.Parcel.Stage.OUT_FOR_DELIVERY, at, null)
    private fun event(at: Long, dayOnly: Boolean = false) = Detail.Event(null, null, at, emptyList(), null, dayOnly)
    private fun bill(id: Int, day: Int, amount: Money) = of(id, ReminderKind.BILL, 5, dec(day, 9, 0), Detail.Bill(null, amount, null, dec(day, 9, 0), null, "bills"), allDay = true, amount = amount)

    private val open = listOf(
        of(1, ReminderKind.PARCEL, 0, dec(25, 23, 59), parcel(dec(25, 23, 59))),
        of(2, ReminderKind.PARCEL, 0, dec(28, 23, 59), parcel(dec(28, 23, 59), "Kettle"), title = "Kettle"),
        of(3, ReminderKind.EVENT, 1, dec(25, 8, 45), event(dec(25, 8, 45))),
        of(4, ReminderKind.EVENT, 2, dec(25, 8, 45), event(dec(25, 8, 45))),
        of(5, ReminderKind.DOCTOR, 3, dec(26, 10, 0), event(dec(26, 10, 0))),
        of(6, ReminderKind.FLIGHT, 4, dec(26), Detail.Trip(Detail.Trip.Mode.FLIGHT, null, null, null, null, dec(26), null, emptyList(), "ABC123", "Confirmed")),
        bill(7, 28, Money(6407500)), bill(8, 28, Money(12559750, "USD")), bill(9, 29, Money(3439100, "SGD")), bill(10, 30, Money(8693550, "KES")),
        bill(11, 29, Money(12559750, "USD")),
    )
    private val done = (0 until 186).map { i -> of(100 + i, ReminderKind.EVENT, i % 3, dec(20, 8, 45), event(dec(20, 8, 45))).copy(done = true, doneAt = dec(20, 9, 0)) }

    private val accounts = listOf("HDFC Bank" to 5, "ICICI Bank" to 5, "State Bank of India" to 2).flatMap { (bank, count) ->
        (0 until count).map { i ->
            MoneyAccount(AccountId("$bank$i"), bank, AccountKind.SAVINGS, "${4820 + i}", balance = Money(4821250).takeIf { bank != "ICICI Bank" && i == 1 }, asOf = dec(25, 9, 18))
        }
    }

    private fun crowd(settings: AppSettings = AppSettings(startDone = true), mine: List<MoneyAccount> = accounts, open: List<Reminder> = this.open): AppGraph {
        shadowOf(ApplicationProvider.getApplicationContext<Context>().getSystemService(TelephonyManager::class.java)).setSimCountryIso("in")
        val fake = graph(settings)
        val sample = runBlocking { fake.messages.message(MessageId("m4")).first()!! }
        val chat = runBlocking { fake.conversations.conversation(sample.conversationId).first()!! }
        return object : AppGraph by fake {
            override val reminders = object : ReminderRepository by fake.reminders {
                override fun reminders(filter: ReminderFilter): Flow<List<Reminder>> = flowOf(when (filter) { ReminderFilter.UPCOMING -> open; ReminderFilter.DONE -> done; ReminderFilter.ALL -> open + done })
                override fun reminder(id: ReminderId): Flow<Reminder?> = flowOf((open + done).firstOrNull { it.id == id })
            }
            override val messages = object : MessageRepository by fake.messages {
                override fun message(id: MessageId): Flow<Message?> = id.value.removePrefix("s").toInt().let {
                    flowOf(sample.copy(id = id, conversationId = ConversationId("chat$it"), address = senders[it], body = bodies[it], insight = null))
                }
            }
            override val conversations = object : ConversationRepository by fake.conversations {
                override fun conversation(id: ConversationId): Flow<Conversation?> = flowOf(chat.copy(id = id, title = senders[id.value.removePrefix("chat").toInt()]))
            }
            override val money = object : MoneyRepository by fake.money {
                override val accounts: Flow<List<MoneyAccount>> = flowOf(mine)
            }
        }
    }

    private fun openReminders(graph: AppGraph = crowd(), spec: DesignSpec = Light) = show(spec, "Kettle", tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars) }

    @Test fun remindersSayWhatTheyAre() {
        openReminders()
        shoot("crowd_reminders")
        val said = spoken()
        senders.forEach { assertFalse("$it is a network name", it in said) }
        listOf(
            "Parcel from PORTAL", "Your slot for the annual fire drill", "8:45 AM, MYAPPS", "Parents meeting for class 5", "Appointment", "CLINIC", "Flight", "FLYNOW", "POWERCO bill",
        ).forEach { assertTrue("$it is missing", it in said.replace('\u202f', ' ').replace('\u00a0', ' ')) }
    }

    @Test fun aDayWithoutATimeHasNoTime() {
        openReminders()
        val said = spoken()
        listOf("11:59", "12:00").forEach { assertFalse(it, it in said) }
        assertTrue("By 28 Dec" in said)
        rule.onNodeWithText("Kettle").performClick()
        await("Any time")
    }

    @Test fun oneSumInTheMoneyOfTheUser() {
        openReminders()
        val said = spoken()
        assertTrue("the user's own money comes first", said.indexOf("₹64,075") in 0 until said.indexOf("\$251,195"))
        assertTrue("SGD" in said && "KES" in said)
    }

    @Test @Config(qualifiers = "en-rIN-w320dp-h2200dp-xhdpi") fun bigTextOnASmallPhone() {
        openReminders(spec = Big)
        shoot("crowd_reminders_big")
    }

    private val long = listOf(
        of(20, ReminderKind.DOCTOR, 3, dec(25, 10, 0), event(dec(25, 10, 0))),
        of(
            21, ReminderKind.TRAIN, 4, dec(25, 7, 0), title = "Rajdhani",
            detail = Detail.Trip(Detail.Trip.Mode.TRAIN, "12431", "Thiruvananthapuram Rajdhani", "Thiruvananthapuram", "Visakhapatnam", dec(25, 7, 0), dec(25, 19, 0), listOf("B1 21"), "4512345678", "Confirmed"),
        ),
        of(22, ReminderKind.PARCEL, 0, dec(25, 19, 0), parcel(dec(25, 19, 0), "Refrigerator thermostat"), title = "Kettle"),
        of(23, ReminderKind.OWN, 1, dec(26, 9, 0), null, title = "Anniversary photographer"),
        of(24, ReminderKind.BILL, 5, dec(27), Detail.Bill("Maharashtra Electricity", Money(6407500), null, dec(27), null, "bills"), allDay = true, amount = Money(6407500), title = "Maharashtra Electricity"),
        of(25, ReminderKind.EVENT, 2, dec(28, 8, 45), event(dec(28, 8, 45))),
    )

    private fun wholeWords(name: String, spec: DesignSpec) {
        val graph = crowd(open = long)
        show(spec, "Anniversary photographer", tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars) }
        shoot(name)
        assertEquals(emptyList<String>(), brokenWords())
        rule.onNodeWithText("Done 186").performClick()
        await("Parents meeting", substring = true)
        rule.waitForIdle()
        assertEquals(emptyList<String>(), brokenWords())
    }

    @Test @Config(qualifiers = "en-rIN-w320dp-h3000dp-xhdpi") fun wordsStayWholeInLargeText() = wholeWords("words_big", Big)
    @Test @Config(qualifiers = "en-rIN-w320dp-h2200dp-xhdpi") fun wordsStayWholeOnASmallPhone() = wholeWords("words_narrow", Light)

    @Test @Config(qualifiers = "en-rIN-w320dp-h3000dp-xhdpi") fun wordsOfMoneyStayWhole() {
        val graph = crowd()
        show(Big, "Savings accounts", tab = 2) { MoneyScreen(graph, money, contentPadding = bars) }
        assertEquals(emptyList<String>(), brokenWords())
    }

    /** "Nova Cinema seats D1 D2 show": the index calls every booking an appointment. */
    @Test fun whatHasSeatsIsAShowAndNoVisit() {
        val film = of(30, ReminderKind.DOCTOR, 1, dec(26, 20, 45), Detail.Event("Nova Cinema", null, dec(26, 20, 45), listOf("D1", "D2"), null), title = "Nova Cinema")
        val visit = of(31, ReminderKind.DOCTOR, 3, dec(26, 10, 0), Detail.Event("Dr Rao", null, dec(26, 10, 0), emptyList(), null), title = "Dr Rao")
        val model = RemindersModel(crowd(open = listOf(film, visit)))
        var shown = emptyList<Reminder>()
        show {
            val rows = (model.state.collectAsState().value as? Load.Ready)?.value?.agenda?.rows.orEmpty()
            SideEffect { shown = rows.mapNotNull { it.reminder } }
        }
        rule.waitUntil(10_000) { rule.waitForIdle(); shown.isNotEmpty() }
        assertEquals(listOf(ReminderKind.DOCTOR, ReminderKind.FILM), shown.map { it.kind })
        assertEquals(listOf(CategoryIcon.Health.ref, CategoryIcon.Entertainment.ref), shown.map { it.icon() })
        // The same for a new reminder that the user makes from the message.
        val sample = runBlocking { graph().messages.message(MessageId("m4")).first()!! }
        val insight = sample.insight!!.copy(kind = MessageKind.APPOINTMENT, detail = film.detail)
        assertEquals(ReminderKind.FILM, draftFrom(sample.copy(insight = insight), FakeData.NOW, ZoneId.of(FakeData.ZONE)).kind)
    }

    @Test fun sharingADateWithAnAmericanSimFollowsThePhoneLocale() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val parcel = FakeData.reminders.first { it.id.value == "r6" }
        fun shared(tag: String): String {
            val context = app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) })
            shadowOf(context.getSystemService(TelephonyManager::class.java)).setSimCountryIso("us")
            return parcel.toSend(context, Dates(context, Times(context, ZoneId.of(FakeData.ZONE), false)))!!
        }
        assertTrue("Dec 25" in shared("en-US"))
        assertTrue("25 Dec" in shared("en-IN"))
        assertTrue("25 दिस" in shared("hi-IN"))
    }

    @Test fun theMoneyOfTheUsersCountryComesFirst() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val phone = shadowOf(app.getSystemService(TelephonyManager::class.java))
        fun money(sim: String, region: String, network: String = ""): String {
            phone.setSimCountryIso(sim)
            phone.setNetworkCountryIso(network)
            return homeCurrency(app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.Builder().setLanguage("en").setRegion(region).build()) }))
        }
        assertEquals("an Indian SIM in a phone set to the US", "INR", money("in", "US"))
        assertEquals("a phone set to India with a foreign SIM", "INR", money("us", "IN"))
        assertEquals("no SIM, set to India", "INR", money("", "IN"))
        assertEquals("the SIM before the region", "USD", money("us", "GB"))
        assertEquals("no SIM: the region", "GBP", money("", "GB"))
        assertEquals("abroad, the network does not count", "INR", money("in", "IN", network = "ae"))
        assertEquals("nothing is known", "INR", money("", ""))
        val sums = listOf(Money(12559750, "USD"), Money(6407500))
        assertEquals(Money(6407500), sums.main(money("in", "US")))
    }

    /** Forty late bills stand under today. The date stays beside them, and a tap on the day goes back to its first card. */
    @Test @Config(qualifiers = "en-rIN-w390dp-h844dp-xhdpi") fun theDateStaysBesideALongDay() {
        val late = List(40) { i -> bill(200 + i, 1, Money(10_000L + i)).copy(title = "Late $i", at = dec(1, 9, 0) + i) }
        val graph = crowd(open = late + bill(300, 27, Money(5_000)).copy(title = "Next"))
        show(waitFor = "Late 0", tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars) }
        rule.onAllNodes(hasScrollToKeyAction())[1].performScrollToIndex(12).performTouchInput { down(center); moveBy(Offset(0f, -viewConfiguration.touchSlop - 60f)); up() }
        rule.waitForIdle()
        shoot("crowd_long_day")
        assertFalse("Late 0" in spoken().split("|").map { it.substringBefore(",") })
        rule.onNodeWithContentDescription("Friday, 25 December, 40 reminders").assertIsSelected().performClick()
        await("Late 0")
        // The end of the day takes its date along, and the next day comes with its own.
        rule.onAllNodes(hasScrollToKeyAction())[1].performScrollToIndex(41)
        rule.waitForIdle()
        shoot("crowd_long_day_end")
    }

    @Test fun picturesAndColours() {
        val event = open[2]
        assertEquals(LineIcons.Calendar.ref, event.icon())
        assertEquals(CategoryIcon.Entertainment.ref, event.copy(kind = ReminderKind.FILM).icon())
        assertEquals(CategoryIcon.Health.ref, event.copy(kind = ReminderKind.DOCTOR).icon())
        assertEquals(CategoryIcon.Travel.ref, open[5].copy(kind = ReminderKind.EVENT).icon())
        var browns = emptyList<Color>()
        show {
            val colours = listOf(kindColours(FakeData.categories), kindColours(emptyList()))
            SideEffect { browns = colours.map { it.of(ReminderKind.PARCEL) } }
        }
        // Home paints a delivery code in the colour of the Orders tab.
        assertEquals(listOf(OrdersColor.Category, OrdersColor.Category), browns)
    }

    @Test fun hiddenAmountsStayOutOfTheNames() {
        openReminders(crowd(AppSettings(startDone = true).let { it.copy(money = it.money.copy(hideAmounts = true)) }))
        val said = spoken()
        listOf("64,075", "251,195", "SGD", "KES", "25 Dec 8:45").forEach { assertFalse("$it is there", it in said) }
    }

    @Test fun aLockedChatGivesNoWords() {
        val graph = crowd(AppSettings(startDone = true, lock = LockSettings(LockScope.CHOSEN_CHATS, setOf(ConversationId("chat1")))))
        graph.lock.lockNow()
        openReminders(graph)
        assertFalse("fire drill" in spoken())
        assertTrue("Event" in spoken() && "Parents meeting" in spoken())
        graph.lock.unlock(LockScope.CHOSEN_CHATS)
        await("fire drill", substring = true)
    }

    @Test fun theDoneListHasNamesToo() {
        openReminders()
        rule.onNodeWithText("Done 186").performClick()
        await("Parents meeting", substring = true)
        rule.waitUntil(10_000) { senders.none { it in spoken() } }
    }

    @Test fun accountsWithoutABalanceComeAfterTheOthers() {
        val graph = crowd()
        show(waitFor = "Savings accounts", tab = 2) { MoneyScreen(graph, money, contentPadding = bars) }
        shoot("crowd_money")
        assertTrue(rule.onAllNodesWithText("Savings 4821")[0].getUnclippedBoundsInRoot().top < rule.onAllNodesWithText("Savings 4820")[0].getUnclippedBoundsInRoot().top)
        rule.onNode(hasScrollToKeyAction()).performScrollToNode(hasText("State Bank of India"))
        rule.onAllNodesWithText("State Bank of India").onLast().performClick()
        rule.waitForIdle()
        assertEquals(1, opened.size)
    }

    @Test fun noBalanceAtAll() {
        val graph = crowd(mine = accounts.filter { it.balance == null })
        show(waitFor = "Savings accounts", tab = 2) { MoneyScreen(graph, money, contentPadding = bars) }
    }

    @Test fun namesAndDays() {
        assertEquals("MYAPPS", cleanSender("AD-MYAPPS"))
        assertEquals("SCHOOL", cleanSender("AK-SCHOOL-S"))
        assertEquals("Blue Dart", cleanSender("Blue Dart"))
        assertEquals("Your slot is booked", firstWords("Dear Customer, your slot is booked"))
        assertEquals("Parents meeting for class 5 is on 25 Dec at 8:45…", firstWords(bodies[2]))
        val zone = ZoneId.of(FakeData.ZONE)
        assertTrue(open[0].dayOnly(zone))
        assertFalse("the user set 11:59 PM", open[0].copy(edited = true).dayOnly(zone))
        assertFalse(open[0].copy(at = dec(25, 19, 0)).dayOnly(zone))
        assertTrue("a trip with a day only", open[5].dayOnly(zone))
        assertFalse(open[2].dayOnly(zone))
        assertTrue(open[2].copy(detail = event(dec(25, 9, 0), dayOnly = true)).dayOnly(zone))
    }
}
