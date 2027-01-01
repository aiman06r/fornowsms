package com.dhananjaytech.messages.inbox

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.SimFilter
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What moves on Home, frame by frame: a row that goes keeps going, nothing is pushed aside late, and a held row stays under the finger. */
class HomeMotionTest : Stage() {
    /** A store that archives when it is told to. */
    private class Slow(val own: OwnChats) : ConversationRepository by own {
        val answer = CompletableDeferred<Unit>()
        override fun conversation(id: ConversationId): Flow<Conversation?> = own.all.map { all -> all.firstOrNull { it.id == id } }
        override suspend fun apply(ids: Set<ConversationId>, action: ConversationAction) {
            answer.await()
            if (action == ConversationAction.ARCHIVE) own.all.update { all -> all.filter { it.id !in ids } }
        }
        override suspend fun apply(ids: Set<ConversationId>, action: ConversationAction, sim: SimFilter) = apply(ids, action)
    }

    private val root get() = rule.onAllNodes(isRoot()).onFirst()
    private fun stop() { rule.waitForIdle(); rule.mainClock.autoAdvance = false }
    private fun frames(n: Int) = repeat(n) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle(); Thread.sleep(1); rule.waitForIdle() }
    private fun places(text: String) = rule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().map { it.positionInRoot }
    private fun tab(name: String) = rule.onNode(hasContentDescription(name, substring = true) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    // ---------- swipe ----------

    /** The store answers after [answer] frames: before the row is gone, or long after it. */
    private fun archive(answer: Int) {
        val base = graph()
        val chats = Slow(OwnChats(base.conversations))
        home(base.with(chats), Moving)
        stop()
        val home = places("Rohan Kulkarni").first()
        val next = places("Amazon").first().y
        root.performTouchInput { down(Offset(600f, home.y + 20f)) }
        repeat(10) { root.performTouchInput { moveBy(Offset(-32f, 0f), 16) }; frames(1) }
        val held = places("Rohan Kulkarni").first().x
        root.performTouchInput { up() }
        val way = ArrayList<Float>()
        val below = ArrayList<Float>()
        repeat(answer + 40) { frame ->
            if (frame == answer) chats.answer.complete(Unit)
            frames(1)
            places("Rohan Kulkarni").firstOrNull()?.let { way += it.x }
            below += places("Amazon").first().y
        }
        assertTrue("it goes on at once: $held $way", way[1] < held - 8f)
        (listOf(held) + way).zipWithNext { a, b -> assertTrue("it never comes back: $way", b <= a + 0.5f) }
        if (answer > 10) assertTrue("it is out of sight: $way", way.any { it < -500f })
        below.take(answer).forEach { assertEquals("the next row waits for the answer: $below", next, it, 0.5f) }
        assertTrue("it closes up step by step: $below", (listOf(next) + below).zipWithNext { a, b -> a - b }.all { it in -0.5f..60f })
        assertTrue("the place is closed: $home $below", below.last() < next - 60f)
        assertTrue("it is gone", places("Rohan Kulkarni").isEmpty())
    }

    @Test fun anArchivedRowGoesOnWhenItsListAnswersInTheMiddle() = archive(3)
    @Test fun anArchivedRowStaysAwayWhileItsListIsSlow() = archive(30)

    // ---------- tabs ----------

    /** The pinned chats of a tab come with its rows, not some frames later on top of them. */
    @Test fun aTabStandsStillFromItsFirstFrame() {
        home(graph(), Moving)
        stop()
        val rest = places("Aai").first().x
        tab("Personal").performClick()
        val seen = ArrayList<Float>()
        repeat(40) {
            frames(1)
            // The tab comes from the right. The same chat on the page that goes is to the left of its place.
            places("Aai").lastOrNull { it.x > rest + 1f || places("Aai").size == 1 && seen.isNotEmpty() }?.let { seen += it.y }
        }
        assertTrue("it was seen: $seen", seen.size > 10)
        assertEquals("one place: $seen", 1, seen.map { it.toInt() }.distinct().size)
    }

    /** A thrown page goes on as fast as the finger, lands without swinging back, and can be caught. */
    @Test fun aThrownPageKeepsItsSpeedAndCanBeCaught() {
        home(graph(), Moving)
        stop()
        val y = places("Today").first().y + 10f
        val x = { places("Today").first().x }
        val home = x()
        root.performTouchInput { down(Offset(700f, y)) }
        repeat(6) { root.performTouchInput { moveBy(Offset(-50f, 0f), 16) }; frames(1) }
        val held = x()
        assertTrue("under the finger: $home $held", held < home - 200f)
        root.performTouchInput { up() }
        frames(2)
        val on = x()
        assertTrue("it goes on at once: $held $on", held - on in 40f..160f)
        root.performTouchInput { down(Offset(300f, y)) }
        frames(1)
        val caught = x()
        frames(3)
        assertEquals("it waits under the finger", caught, x(), 1f)
        repeat(4) { root.performTouchInput { moveBy(Offset(-30f, 0f), 16) }; frames(1) }
        root.performTouchInput { up() }
        val way = List(30) { frames(1); places("Today").minOf { it.x } }
        assertTrue("one way: $way", way.zipWithNext().all { (a, b) -> b <= a + 0.5f || abs(a - b) > 400f })
    }

    // ---------- pulling ----------

    /** A list that was pulled down all the way goes back in the first frames after the finger, also from a quick pull. */
    @Test fun aPulledListGoesBackAtOnce() {
        home(graph(), Moving)
        stop()
        val y = { places("Rohan Kulkarni").first().y }
        val home = y()
        root.performTouchInput { down(Offset(300f, 700f)) }
        repeat(12) { root.performTouchInput { moveBy(Offset(0f, 30f), 16) }; frames(1) }
        val low = y()
        assertTrue("pulled: $home $low", low > home + 40f)
        root.performTouchInput { up() }
        frames(3)
        assertTrue("it goes back at once: $low ${y()}", y() < low - 1f)
        val way = List(40) { frames(1); y() }
        assertTrue("one way: $way", way.zipWithNext().all { (a, b) -> b <= a + 0.5f })
        assertEquals("home", home, way.last(), 0.5f)
    }

    // ---------- choosing ----------

    private fun hold(scroll: Int) {
        home(graph(), Moving)
        if (scroll > 0) rule.onAllNodes(hasScrollToIndexAction()).let { all -> all[all.fetchSemanticsNodes().indexOfFirst { SemanticsProperties.VerticalScrollAxisRange in it.config }] }.performScrollToIndex(scroll)
        stop()
        val place = places("Rohan Kulkarni").first().y
        val row = rule.onAllNodesWithText("Rohan Kulkarni", useUnmergedTree = true).onFirst()
        row.performTouchInput { longClick() }
        repeat(30) { frames(1); assertEquals("choosing, frame $it", place, places("Rohan Kulkarni").first().y, 2f) }
        rule.onNode(hasContentDescription("Stop selecting")).performClick()
        repeat(30) { frames(1); assertEquals("done, frame $it", place, places("Rohan Kulkarni").first().y, 2f) }
    }

    @Test fun aHeldRowStaysUnderTheFingerAtTheTop() = hold(0)
    @Test fun aHeldRowStaysUnderTheFingerFurtherDown() = hold(4)

    /** The cards above the rows stay to keep the place, but they do not answer. */
    @Test fun theCardsAreDeafWhileChatsAreChosen() {
        home(graph(), Moving)
        stop()
        val copy = say("Copy").fetchSemanticsNode().boundsInRoot.center
        rule.onAllNodesWithText("Rohan Kulkarni", useUnmergedTree = true).onFirst().performTouchInput { longClick() }
        frames(20)
        root.performTouchInput { down(copy); advanceEventTime(40); up() }
        frames(10)
        assertTrue("nothing was opened or copied: $opened", opened.isEmpty() && places("Copied").isEmpty())
        rule.onNode(hasContentDescription("Stop selecting")).performClick()
        frames(20)
        say("Copy").performClick()
        frames(20)
        assertTrue("and answer again", places("Copied").isNotEmpty())
    }
}
