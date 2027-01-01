package com.dhananjaytech.messages.plan

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.IgnoredRepository
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.plan.edit.EditSheet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** What the app made of an SMS shows that SMS first, and one tap ignores it. */
class SourceTest : Stage() {
    private fun top(text: String, part: Boolean = false) =
        rule.onAllNodes(hasText(text, part) or hasContentDescription(text, part), useUnmergedTree = true).fetchSemanticsNodes().minOf { it.boundsInWindow.top }

    private fun page(reminder: Reminder = wrongBill, messages: List<Message> = listOf(voucher), spec: DesignSpec = Light, graph: AppGraph = graph()) {
        show(spec, "Save") { ReminderEditScreen(graph.withSource(reminder, messages), {}, reminderId = reminder.id, openMessage = { opened += it }) }
    }

    private fun sheet(graph: AppGraph, name: String) {
        show(waitFor = name, tab = 1) { RemindersScreen(graph, reminders, contentPadding = bars) }
        rule.onNodeWithText(name).performClick()
        await("Save")
    }

    private fun FakeAppGraph.reminder(id: String) = runBlocking { reminders.reminder(ReminderId(id)).first() }

    // ---- The SMS

    @Test fun theSheetBeginsWithTheSms() {
        sheet(graph().withSource(wrongBill, listOf(voucher)), "Sample Mart")
        rule.onNodeWithText(VOUCHER).assertIsDisplayed()
        assertTrue("who and when", "VM-SMPLMT-S" in spoken() && "11:42" in spoken())
        assertTrue("above the fields", top(VOUCHER) < top("Title"))
        rule.onNodeWithText(VOUCHER).performClick()
        rule.waitForIdle()
        assertEquals(listOf<Any>(voucher.id), opened)
    }

    @Test fun thePageOfANotificationBeginsWithTheSms() {
        page()
        rule.onNodeWithText(VOUCHER).assertIsDisplayed()
        assertTrue(top(VOUCHER) < top("Title"))
        rule.onNodeWithText("Ignore").assertIsDisplayed()
        rule.onNodeWithContentDescription("Delete").assertDoesNotExist()
        rule.onNodeWithText(VOUCHER).performClick()
        rule.waitForIdle()
        assertEquals(listOf<Any>(voucher.id), opened)
    }

    @Test fun withoutTheSmsThePageStillWorks() {
        page(messages = emptyList())
        assertFalse("SMPLMT" in spoken())
        rule.onNodeWithText("Ignore").assertIsDisplayed()
    }

    @Test fun aLongSmsWaitsForShowAll() {
        val end = "The last words of this message."
        val long = sms("s-long", List(40) { "Rule ${it + 1} of this offer holds in every shop." }.joinToString(" ") + " " + end, time(23, 11, 42))
        page(messages = listOf(long))
        assertTrue("the fields stay near", top("Title") < 844 * 2)
        assertEquals(listOf(long.body), cutTexts())
        rule.onNodeWithText("Show all").performClick()
        rule.waitForIdle()
        assertEquals(emptyList<String>(), cutTexts())
        rule.onNodeWithText("Show all").assertDoesNotExist()
    }

    @Test fun olderMessagesAreOneTapAway() {
        val first = sms("s-0", "Sample Mart: your voucher of Rs 1000 is here.", time(20, 9), chat = "s1")
        page(messages = listOf(first, voucher))
        rule.onNodeWithText(VOUCHER).assertIsDisplayed()
        rule.onNodeWithContentDescription("Newer message").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Older message").performClick()
        await(first.body)
        rule.onNodeWithText(VOUCHER).assertDoesNotExist()
        rule.onNodeWithContentDescription("Older message").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Newer message").performClick()
        await(VOUCHER)
    }

    @Test fun whatTheUserTypedHasNoSmsAndKeepsDelete() {
        val graph = graph()
        show(waitFor = "Save") { ReminderEditScreen(graph, {}, reminderId = ReminderId("r7"), openMessage = { opened += it }) }
        rule.onNodeWithText("Ignore").assertDoesNotExist()
        rule.onNodeWithContentDescription("Delete").assertIsDisplayed()
        rule.onNodeWithContentDescription("Open message").assertDoesNotExist()
    }

    // ---- Ignore

    @Test @Config(qualifiers = "en-rIN-w390dp-h1500dp-xhdpi") fun ignoreTakesItAwayAndTheListBringsItBack() {
        val graph = graph()
        sheet(graph, "Tata Power")
        rule.onNodeWithText("Ignore").performClick()
        awaitGone("Tata Power")
        assertNull(graph.reminder("r1"))
        assertNotNull("the undo of the app", graph.undo.pending.value)
        rule.onNodeWithContentDescription("More").performClick()
        await("Ignored")
        rule.onNodeWithText("Ignored").performClick()
        await("Restore")
        shoot("ignored_sheet")
        rule.onNodeWithText("Restore").performClick()
        await("Tata Power")
        assertNotNull(graph.reminder("r1"))
        // Nothing is left: the sheet and its menu are gone.
        awaitGone("Ignored")
        rule.waitUntil(10_000) { "More" !in spoken() }
    }

    @Test fun undoBringsItBack() {
        val graph = graph()
        sheet(graph, "Tata Power")
        rule.onNodeWithText("Ignore").performClick()
        awaitGone("Tata Power")
        runBlocking { graph.undo.undo(graph.undo.pending.value!!.id) }
        await("Tata Power")
    }

    @Test fun moneyHasTheListToo() {
        val graph = graph()
        runBlocking { graph.ignored.ignore(ReminderId("r1")) }
        show(waitFor = "HDFC Bank", tab = 2) { MoneyScreen(graph, money, contentPadding = bars) }
        rule.waitUntil(10_000) {
            rule.onNodeWithContentDescription("More").performClick()
            rule.waitForIdle()
            "Ignored" in spoken()
        }
        rule.onNodeWithText("Ignored").performClick()
        await("Restore")
    }

    // ---- What is hidden elsewhere

    private val chat = AppSettings(startDone = true, lock = LockSettings(chats = setOf(voucher.conversationId)))

    private fun locked(settings: AppSettings, part: LockScope) = LockedGraph(graph(settings.copy(lock = settings.lock.with(part, true))))

    @Test fun aLockedChatShowsNoWord() {
        val graph = locked(chat, LockScope.CHOSEN_CHATS)
        show(waitFor = "Locked") { ReminderEditScreen(graph.withSource(wrongBill, listOf(voucher)), {}, reminderId = wrongBill.id) }
        rule.onNodeWithText("Save").assertDoesNotExist()
        assertFalse("voucher" in spoken() || "SMPLMT" in spoken())
        graph.lock.unlock(LockScope.CHOSEN_CHATS)
        await(VOUCHER)
        graph.lock.lockNow()
        rule.waitUntil(10_000) { "voucher" !in spoken() }
    }

    @Test fun relockingTheSourceCoversTheWholeSheetUntilUnlock() {
        val graph = locked(chat, LockScope.CHOSEN_CHATS)
        graph.lock.unlock(LockScope.CHOSEN_CHATS)
        val source = graph.withSource(wrongBill, listOf(voucher))
        show(waitFor = "Save") {
            EditSheet(source, wrongBill.id, null, "Private bill", {}, {})
        }
        rule.onNodeWithContentDescription("Title").performTextReplacement("Unsaved bill")
        assertTrue("Unsaved bill" in spoken())
        graph.lock.lockNow()
        rule.waitForIdle()
        shoot("relocked_bill")
        val words = spoken()
        assertFalse(listOf("Private bill", "Unsaved bill", "1000", "voucher", "SMPLMT", "Save", "Ignore").any { it in words })
        await("Locked")
        graph.lock.unlock(LockScope.CHOSEN_CHATS)
        await("Save")
        await(VOUCHER)
        assertTrue("Unsaved bill" in spoken())
    }

    /** The user deletes the only SMS on its page and comes back. Then the lock closes. */
    @Test fun theLockCoversTheFormAlsoWhenTheSmsIsGone() {
        val base = locked(chat, LockScope.CHOSEN_CHATS)
        base.lock.unlock(LockScope.CHOSEN_CHATS)
        val texts = MutableStateFlow(listOf(voucher))
        // As the real store: a reminder of a locked chat says only from whom it is and when.
        val hidden = wrongBill.copy(title = "Sample Mart", amount = null, detail = null, sourceMessageId = null, covered = true)
        val graph = object : AppGraph by base.withSource(wrongBill, listOf(voucher)) {
            override val reminders = object : ReminderRepository by base.reminders {
                override fun reminder(id: ReminderId) = base.lock.unlocked(LockScope.CHOSEN_CHATS).map { open -> if (open) wrongBill else hidden }
            }
            override val ignored = object : IgnoredRepository by base.ignored { override fun messages(id: ReminderId) = texts }
        }
        var page by mutableStateOf("sheet")
        show(waitFor = "Save") {
            val pages = rememberSaveableStateHolder()
            pages.SaveableStateProvider(page) { if (page == "sheet") EditSheet(graph, wrongBill.id, null, "Private bill", { page = "message" }, {}) else Box(Modifier) }
        }
        rule.onNodeWithContentDescription("Title").performTextReplacement("Unsaved bill")
        rule.onNodeWithText(VOUCHER).performClick()
        rule.waitUntil(10_000) { page == "message" }
        rule.waitForIdle()
        texts.value = emptyList()
        page = "sheet"
        await("Unsaved bill")
        assertFalse("the SMS is gone", "voucher" in spoken())
        fun assertCovered() = assertEquals(emptyList<String>(), spoken().let { words -> listOf("Private bill", "Unsaved bill", "1000", "Save", "Ignore").filter { it in words } })
        base.lock.lockNow()
        rule.waitForIdle()
        assertCovered()
        await("Locked")
        assertCovered()
        base.lock.unlock(LockScope.CHOSEN_CHATS)
        await("Save")
        assertTrue("what was typed is still there", "Unsaved bill" in spoken())
    }

    @Test fun lockedMoneyShowsNoBill() {
        val graph = locked(AppSettings(startDone = true), LockScope.MONEY)
        page(graph = graph)
        assertFalse("voucher" in spoken())
        graph.lock.unlock(LockScope.MONEY)
        await(VOUCHER)
    }

    @Test fun hiddenAmountsStayHiddenUntilATap() {
        page(graph = graph(AppSettings(startDone = true).let { it.copy(money = it.money.copy(hideAmounts = true)) }))
        await("voucher worth", substring = true)
        assertFalse("Rs 1000" in spoken() || "4999" in spoken())
        rule.onNodeWithText("voucher worth", substring = true).performClick()
        await(VOUCHER)
        assertEquals("the first tap only shows", emptyList<Any>(), opened)
    }

    @Test fun hiddenCodesStayHiddenUntilATap() {
        val body = "Your parcel comes today. Give the delivery code 6071 to the rider."
        val parcel = sms("s-p", body, time(25, 9), Detail.Parcel("Sample Mart", null, null, Detail.Parcel.Stage.OUT_FOR_DELIVERY, null, deliveryCode = "6071"), MessageKind.ORDER)
        val reminder = Reminder(ReminderId("parcel"), ReminderKind.PARCEL, "Parcel", time(25), sourceMessageId = parcel.id, byApp = true)
        page(reminder, listOf(parcel), graph = graph(AppSettings(startDone = true).let { it.copy(otp = it.otp.copy(hideInList = true)) }))
        await("Your parcel comes", substring = true)
        assertFalse("6071" in spoken())
        rule.onNodeWithText("Your parcel comes", substring = true).performClick()
        await(body)
    }

    // ---- Sizes

    private fun fits(spec: DesignSpec, name: String) {
        page(spec = spec)
        rule.onNodeWithText("Ignore").assertIsDisplayed()
        rule.onNodeWithText("VM-SMPLMT-S", substring = true).assertIsDisplayed()
        assertEquals(emptyList<String>(), brokenWords())
        shoot(name)
    }

    @Test fun bigText() = fits(Big, "source_page_big")
    @Test fun black() = fits(Black, "source_page_black")
    @Test @Config(qualifiers = "en-rIN-w320dp-h640dp-xhdpi") fun bigTextOnASmallPhone() = fits(Big, "source_page_big_small")

    private fun language() {
        show(Big) { ReminderEditScreen(graph().withSource(wrongBill, listOf(voucher)), {}, reminderId = wrongBill.id) }
        await(VOUCHER)
        rule.waitForIdle()
        assertEquals(emptyList<String>(), cutTexts().filter { it != VOUCHER })
    }

    @Test @Config(qualifiers = "ta-rIN-w360dp-h780dp-xhdpi") fun tamil() = language()
    @Test @Config(qualifiers = "ml-rIN-w360dp-h780dp-xhdpi") fun malayalam() = language()
    @Test @Config(qualifiers = "kn-rIN-w360dp-h780dp-xhdpi") fun kannada() = language()
    @Test @Config(qualifiers = "hi-rIN-w360dp-h780dp-xhdpi") fun hindi() = language()
}
