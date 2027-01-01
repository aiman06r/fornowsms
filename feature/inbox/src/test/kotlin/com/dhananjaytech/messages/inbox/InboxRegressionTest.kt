package com.dhananjaytech.messages.inbox

import android.os.Looper
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.paging.PagingData
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.inbox.lists.ListKind
import com.dhananjaytech.messages.inbox.lists.ListModel
import com.dhananjaytech.messages.inbox.lists.ListScreen
import com.dhananjaytech.messages.inbox.search.Search
import com.dhananjaytech.messages.inbox.search.SearchModel
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.SearchHit
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SearchRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

class InboxRegressionTest : Stage() {
    private val base = graph()
    private val first = base.chat("t5")!!.last!!.copy(body = "Rain today")
    private val second = base.chat("t3")!!.last!!.copy(body = "Rain tomorrow")
    private val page = MutableStateFlow(listOf(first))
    private var all = mapOf(first.id to first.conversationId)
    private val phone = object : AppGraph by base {
        override val search = object : SearchRepository by base.search {
            override fun search(query: SearchQuery) = page.map { rows -> PagingData.from(rows.map { SearchHit(it, "Weather") }) }
            override fun count(query: SearchQuery) = page.map { all.size }
            override suspend fun all(query: SearchQuery) = all
        }
    }

    private fun search(): SearchModel {
        val model = SearchModel(phone, null)
        show { Search(phone, list, Modifier, null, model) }
        rule.onNode(hasSetTextAction()).performTextInput("rain")
        await("1 message", true)
        return model
    }

    private fun pick(): SearchModel {
        val model = search()
        await("Rain today", true)
        rule.onNode(hasContentDescription("Rain today", true)).performTouchInput { longClick() }
        await("1 selected")
        return model
    }

    @Test fun replacingAHitWithAnotherDropsTheOldPick() {
        val model = pick()
        all = mapOf(second.id to second.conversationId)
        page.value = listOf(second)
        await("Rain tomorrow", true)
        rule.waitForIdle()
        assertTrue(model.selection.ids.isEmpty())
        text("Clear").assertDoesNotExist()
    }

    @Test fun aResultCanLeaveThePageWithoutLeavingTheQuery() {
        val model = pick()
        all = all + (second.id to second.conversationId)
        page.value = listOf(second)
        await("Rain tomorrow", true)
        rule.waitForIdle()
        assertEquals(setOf(first.id), model.selection.ids)
        text("Clear").assertDoesNotExist()
    }

    @Test fun deleteChecksTheQueryAgainBeforeTheNextPageArrives() {
        val model = pick()
        all = emptyMap()
        rule.runOnIdle { model.act(MessageAction.DELETE) }
        assertEquals(first.id, base.chat("t5")!!.last?.id)
    }

    @Test fun archiveUsesTheChatOfTheMessageAtTheTap() {
        pick()
        all = mapOf(first.id to second.conversationId)
        rule.onNode(hasText("Archive") or hasContentDescription("Archive")).performClick()
        rule.waitForIdle()
        assertEquals(Folder.INBOX, base.chat("t5")!!.folder)
        assertEquals(Folder.ARCHIVE, base.chat("t3")!!.folder)
    }

    @Test fun aHiddenCodeStaysHiddenInASubjectAndTheWordIsMarked() {
        val subject = "OTP 482916 for   rain"
        page.value = listOf(first.copy(body = " ", subject = subject, insight = null))
        val hidden = graph(Proto.copy(otp = Proto.otp.copy(hideInList = true)))
        val store = object : AppGraph by hidden { override val search = phone.search }
        show { SearchScreen(store, list) }
        rule.onNode(hasSetTextAction()).performTextInput("rain")
        await("1 message")
        val line = rule.onNode(hasText("OTP ", substring = true), useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].single()
        assertEquals("OTP •••••• for rain", line.text)
        assertEquals("rain", line.spanStyles.single().let { line.text.substring(it.start, it.end) })
    }

    @Test fun aCodeIsHiddenWhenOnlyTheSubjectSaysThatItIsOne() {
        page.value = listOf(first.copy(body = "482916 for rain", subject = "Your OTP", insight = null))
        val hidden = graph(Proto.copy(otp = Proto.otp.copy(hideInList = true)))
        val store = object : AppGraph by hidden { override val search = phone.search }
        show { SearchScreen(store, list) }
        rule.onNode(hasSetTextAction()).performTextInput("rain")
        await("1 message")
        await("•••••• for rain", true)
        assertEquals(0, rule.onAllNodes(hasText("482916", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun anArchiveReplacementOfTheSameSizeDropsTheOldPick() {
        val ids = MutableStateFlow(setOf(first.conversationId))
        val store = base.with(object : ConversationRepository by base.conversations {
            override fun ids(filter: ConversationFilter) = ids
        })
        val model = ListModel(store, ListKind.ARCHIVE)
        model.selection.start(first.conversationId)
        show { ListScreen(store, list, ListKind.ARCHIVE, Modifier, model) }
        await("Clear")
        ids.value = setOf(second.conversationId)
        rule.waitForIdle()
        assertTrue(model.selection.ids.isEmpty())
    }

    @Test fun theBinChecksAgainWhenPermanentDeletionIsConfirmed() {
        val deleted = mutableSetOf<ConversationId>()
        val store = base.with(object : ConversationRepository by base.conversations {
            override suspend fun apply(ids: Set<ConversationId>, action: ConversationAction) {
                if (action == ConversationAction.DELETE_FOREVER) deleted += ids
            }
        })
        val bin = ListModel(store, ListKind.BIN)
        base.does(ConversationAction.DELETE, "t5")
        val picked = setOf(first.conversationId)
        bin.selection.start(first.conversationId)
        base.does(ConversationAction.RESTORE, "t5")
        bin.act(picked, ConversationAction.DELETE_FOREVER)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(deleted.isEmpty())
        assertTrue("t5" in base.ids())
    }

    @Test fun aChatThatLeftSpamCannotBeBlockedByAnOldSelection() {
        val model = InboxModel(base)
        base.does(ConversationAction.SPAM, "t5")
        model.pick(first.conversationId)
        base.does(ConversationAction.NOT_SPAM, "t5")
        model.act(model.selection.ids, ConversationAction.BLOCK, CategoryId.SPAM)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("t5" in base.ids())
    }

    @Test fun unarchivedChatsCannotBeDeletedFromAnOldSelection() {
        val model = ListModel(base, ListKind.ARCHIVE)
        base.does(ConversationAction.ARCHIVE, "t5")
        model.selection.start(first.conversationId)
        base.does(ConversationAction.UNARCHIVE, "t5")
        model.act(model.selection.ids, ConversationAction.DELETE)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("t5" in base.ids())
    }

    @Test fun anArchivedChatCannotBeDeletedFromAnOldInboxSelection() {
        val model = InboxModel(base)
        model.pick(first.conversationId)
        base.does(ConversationAction.ARCHIVE, "t5")
        model.act(model.selection.ids, ConversationAction.DELETE, CategoryId.ALL)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("t5" in base.ids(Folder.ARCHIVE))
    }

    @Test fun aNewerOrdinaryMessageStandsBesideTheCodeTicket() {
        val chats = OwnChats(base.conversations) {
            if (it.id.value != "t1") it else it.copy(last = it.last!!.copy(id = MessageId("new"), body = "Rain alert", at = FakeData.NOW, insight = null))
        }
        home(base.with(chats))
        rule.onNode(hasContentDescription("Rain alert", substring = true)).assertExists()
    }
}
