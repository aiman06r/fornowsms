package com.dhananjaytech.messages.chat

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import com.dhananjaytech.messages.chat.fresh.NewMessageModel
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.SimId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/** What the user chose for a message stays: its SIM, a picture that comes late, and the way to "Send". Every name and number is invented. */
class KeptTest : Stage() {
    private val asha = "+91 90000 00042"
    private fun FakeAppGraph.stored(chat: ConversationId): Draft? = now(composer.draft(chat))

    // ---------- the SIM of a draft ----------

    private fun withDraft(sim: Int?): Pair<FakeAppGraph, ConversationId> {
        val graph = graph()
        val chat = runBlocking { graph.conversations.findOrCreate(listOf(asha)).also { graph.composer.saveDraft(it, Draft("Meet at six", simId = sim?.let(::SimId))) } }
        return graph to chat
    }

    @Test fun wordsThatJoinADraftLeaveItsSim() {
        val (graph, chat) = withDraft(sim = 2)
        NewMessageModel(graph, listOf(asha), "Bring the keys", emptyList()).leave { }
        assertEquals(Draft("Meet at six\nBring the keys", simId = SimId(2)), graph.stored(chat))
    }

    @Test fun aSimThatIsChosenForTheNewWordsCounts() {
        val (graph, chat) = withDraft(sim = 2)
        NewMessageModel(graph, listOf(asha), "Bring the keys", emptyList()).apply { composer.pickedSim = SimId(1) }.leave { }
        assertEquals(Draft("Meet at six\nBring the keys", simId = SimId(1)), graph.stored(chat))
    }

    // ---------- Android ends the app while a picker is open ----------

    /** Android's pickers. They answer when the test says so. */
    private class Pickers : ActivityResultRegistryOwner {
        var asked: Int? = null
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) { asked = requestCode }
        }
    }

    private fun aPictureComesToThePageThatIsMadeAgain(page: @Composable () -> Unit) {
        val pickers = Pickers()
        val again = StateRestorationTester(rule)
        again.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides pickers) { AppTheme(Light) { Box(Modifier.fillMaxSize()) { page() } } } }
        await("Attach")
        tap("Attach")
        tap("Photo")
        val asked = checkNotNull(pickers.asked) { "no picker opened" }
        again.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.runOnUiThread { pickers.activityResultRegistry.dispatchResult(asked, listOf(Uri.parse("content://pictures/1"))) }
        rule.waitForIdle()
    }

    @Test fun aPictureForAChatIsNotLost() {
        val graph = graph()
        aPictureComesToThePageThatIsMadeAgain { ChatScreen(graph, ConversationId("t2"), nav) }
        rule.waitUntil("the picture is in the draft", 6_000) { graph.stored(ConversationId("t2"))?.attachments?.map { it.uri } == listOf("content://pictures/1") }
    }

    @Test fun aPictureForANewMessageIsNotLost() {
        val graph = graph()
        aPictureComesToThePageThatIsMadeAgain { NewMessageScreen(graph, freshNav, to = listOf(asha)) }
        tap("Back")
        rule.waitUntil("the page is left", 6_000) { opened == listOf("back") }
        val chat = runBlocking { graph.conversations.findOrCreate(listOf(asha)) }
        assertEquals(listOf("content://pictures/1"), graph.stored(chat)?.attachments?.map { it.uri })
    }

    // ---------- a picture that comes while a sheet is open ----------

    /** A picture in the cloud: it takes a while until its name is known. */
    private class Cloud : ContentProvider() {
        val here = CountDownLatch(1)
        override fun onCreate() = true
        override fun query(uri: Uri, columns: Array<String>?, where: String?, values: Array<String>?, order: String?): Cursor {
            here.await(20, TimeUnit.SECONDS)
            return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf<Any>("Hill.jpg", 1_200L)) }
        }
        override fun getType(uri: Uri) = "image/jpeg"
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
        override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
    }

    /** The user chooses a picture and goes on to the time. The picture comes when [between] is done, and then the user taps [last]. */
    private fun aPictureThatNobodySawIsNotSent(page: @Composable () -> Unit, graph: FakeAppGraph, last: String, between: () -> Unit = {}) {
        val before = now(graph.composer.scheduled())
        val cloud = Robolectric.buildContentProvider(Cloud::class.java).create("cloud").get()
        val pickers = Pickers()
        show { CompositionLocalProvider(LocalActivityResultRegistryOwner provides pickers) { page() } }
        await("Attach")
        tap("Attach")
        tap("Photo")
        rule.runOnUiThread { pickers.activityResultRegistry.dispatchResult(checkNotNull(pickers.asked), listOf(Uri.parse("content://cloud/1"))) }
        rule.waitForIdle()
        tap("Schedule send")
        await("Previous month")
        between()
        cloud.here.countDown()
        await("Hill.jpg")
        tap(last, part = true)
        awaitGone("Previous month")
        awaitGone("Send with")
        assertEquals("the user has not seen the picture", before, now(graph.composer.scheduled()))
        await("Hill.jpg")
        await("Meet at six")
    }

    @Test fun aPictureThatComesWhileTheTimeIsChosenIsNotSentUnseen() {
        val graph = graph()
        runBlocking { graph.composer.saveDraft(ConversationId("t2"), Draft("Meet at six")) }
        aPictureThatNobodySawIsNotSent({ ChatScreen(graph, ConversationId("t2"), nav) }, graph, "Send ")
    }

    @Test fun aPictureThatComesWhileTheSimIsChosenIsNotSentUnseen() {
        val graph = graph()
        aPictureThatNobodySawIsNotSent({ NewMessageScreen(graph, freshNav, to = listOf(asha), body = "Meet at six") }, graph, "Jio") {
            tap("Send ", part = true)
            await("Send with")
        }
        assertTrue(opened.isEmpty())
    }

    // ---------- many people in a low window ----------

    private val many = (10..21).map { "+91 90000 000$it" }
    private val send get() = rule.onAllNodes(named("Send") and tappable).onLast()
    private val words get() = rule.onAllNodes(hasSetTextAction()).onLast()
    private val toField get() = rule.onNode(hasContentDescription("Add another") and hasSetTextAction())

    /** At least [least] of its height is really on the screen. */
    private fun SemanticsNodeInteraction.inReach(what: String, least: Int = 40) {
        assertIsDisplayed()
        val seen = fetchSemanticsNode().boundsInRoot.height
        assertTrue("$what: only ${seen / rule.density.density} dp can be seen", seen >= with(rule.density) { least.dp.toPx() })
    }

    private fun sendStaysInReach(spec: DesignSpec, name: String) {
        show(spec) { NewMessageScreen(graph(), freshNav, to = many, body = "Meet at six") }
        await("Attach")
        shoot(name)
        send.inReach("Send")
        words.inReach("the text", 20)
        toField.inReach("the field for people")
        // The first person comes back with a finger, however little of the list is on the screen.
        repeat(12) { toField.onParent().performTouchInput { swipeDown() }; rule.waitForIdle() }
        rule.onAllNodes(hasContentDescription("00010", substring = true) and tappable).onLast().inReach("the first person", 20)
    }

    @Test @Config(qualifiers = "en-rIN-w360dp-h320dp-xhdpi") fun splitScreenWithManyPeople() = sendStaysInReach(Light, "chat_new_many_split")
    @Test @Config(qualifiers = "en-rIN-w360dp-h320dp-xhdpi") fun splitScreenWithManyPeopleAndLargeText() = sendStaysInReach(Big, "chat_new_many_split_large")
    @Test fun manyPeopleOnAWholePhoneWithLargeText() = sendStaysInReach(Big, "chat_new_many_large")
}
