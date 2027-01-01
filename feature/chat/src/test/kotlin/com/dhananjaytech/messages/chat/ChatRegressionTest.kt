package com.dhananjaytech.messages.chat

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntSize
import com.dhananjaytech.messages.chat.common.forwarded
import com.dhananjaytech.messages.chat.talk.pictureShift
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ContactRepository
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessagePart
import com.dhananjaytech.messages.model.Participant
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatRegressionTest : Stage() {
    private val chat = person("t9", "Asha")
    private fun message(n: Int) = Message(MessageId("m$n"), chat.id, "90000 00042", "Note $n.", at(25, 9, 0) - n * 60_000L)

    @Test fun nextSkipsTheOnlyFrequentContact() {
        val base = graph()
        val phone = object : AppGraph by base {
            override val contacts = object : ContactRepository by base.contacts {
                override fun frequent(limit: Int) = flowOf(listOf(Participant("90000 00043", "Mina")))
            }
        }
        show { NewMessageScreen(phone, freshNav, to = listOf("90000 00042"), body = "Private") }
        await("Mina")
        val fields = rule.onAllNodes(hasSetTextAction())
        fields.onFirst().performClick().performImeAction()
        rule.onNode(named("Remove Mina")).assertDoesNotExist()
        fields.onLast().assertIsFocused()
    }

    @Test fun aMissingContactStillHasASafeTitle() {
        chat("t9", OneChat(graph(), chat.copy(participants = emptyList()), listOf(message(1))))
        await("Asha")
        tap("Asha")
        rule.onNode(named("Call Asha")).assertDoesNotExist()
    }

    @Test fun restoringThePageKeepsThePlaceAfterAJump() {
        val store = OneChat(graph(), chat, List(60, ::message))
        val restore = StateRestorationTester(rule)
        val request = mutableIntStateOf(0)
        restore.setContent { AppTheme(Light) { ChatScreen(store, chat.id, nav, focusMessage = MessageId("m40"), focusRequest = request.intValue) } }
        await("Note 40.")
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        await("Note 0.")
        restore.emulateSavedInstanceStateRestore()
        await("Asha")
        rule.waitForIdle()
        rule.onNode(named("Note 0.", true)).assertExists()
        rule.onNode(named("Note 40.", true)).assertDoesNotExist()
        request.intValue++
        await("Note 40.")
    }

    @Test fun aPictureWithOnlyASubjectCanBeCopied() {
        val note = message(1).copy(body = " ", subject = "Summer rain")
        chat("t9", OneChat(graph(), chat, listOf(note)))
        await("Summer rain")
        rule.onAllNodes(named("Summer rain", true) and tappable).onFirst().performTouchInput { longClick() }
        await("Forward")
        tap("Copy")
        assertEquals("Summer rain", clip())
    }

    @Test fun forwardingUsesTheSubjectOnlyForABlankBody() {
        val messages = listOf(message(0).copy(subject = "Ignored"), message(1).copy(body = "  ", subject = "Summer rain"))
        assertEquals("Summer rain\nNote 0.", messages.forwarded("").body)
    }

    @Test fun picturesFollowTheirWordsInTimeOrder() {
        val messages = List(2) { message(it).copy(parts = listOf(MessagePart("$it", "image/jpeg", "content://gallery/$it"))) }
        val draft = messages.forwarded("")
        assertEquals("Note 1.\nNote 0.", draft.body)
        assertEquals(listOf("content://gallery/1", "content://gallery/0"), draft.attachments.map { it.uri })
    }

    @Test fun panningStopsAtTheFittedPictureEdgesAlsoAfterRotation() {
        val far = Offset(900f, -900f)
        val image = IntSize(600, 150)
        val landscape = pictureShift(far, IntSize(400, 200), image, 3f)
        assertEquals(Offset(400f, -50f), landscape)
        val portrait = pictureShift(landscape, IntSize(200, 400), image, 3f)
        assertEquals(Offset(200f, 0f), portrait)
        assertEquals(Offset(0f, -200f), pictureShift(far, IntSize(400, 200), IntSize(150, 600), 3f))
        assertEquals(Offset.Zero, pictureShift(portrait, IntSize(200, 400), image, 1f))
    }
}
