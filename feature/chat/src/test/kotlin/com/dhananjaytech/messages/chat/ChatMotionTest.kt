package com.dhananjaytech.messages.chat

import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.paging.InvalidatingPagingSourceFactory
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.dhananjaytech.messages.chat.talk.Sent
import com.dhananjaytech.messages.chat.talk.flashRing
import com.dhananjaytech.messages.chat.talk.sendsOf
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ComposerRepository
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessageRepository
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimId
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What moves in a chat, frame by frame: nothing waits for a movement, and a reader keeps the place. Every word is invented. */
class ChatMotionTest : Stage() {
    private val asha = person("t9", "Asha")

    private fun said(id: String, body: String, minute: Int, mine: Boolean = false) =
        Message(MessageId(id), asha.id, "+91 90000 00042", body, at(25, 8, 0) + minute * 60_000L, mine, state = if (mine) DeliveryState.SENT else DeliveryState.NONE, simId = SimId(1))

    /** A chat whose messages come and go, and whose store takes its time. */
    private inner class Live(private val fake: FakeAppGraph, first: List<Message>) : AppGraph by fake {
        /** Newest first. */
        val all = MutableStateFlow(first)
        private val sources = InvalidatingPagingSourceFactory { Rows() }
        var loading = CompletableDeferred(Unit)
        /** Holds the answer of "send" back; the message itself is stored before it with [early]. */
        var sending = CompletableDeferred(Unit)
        var early = false
        var full = false
        val requests = ArrayList<SendRequest>()
        val deleted = ArrayList<MessageId>()
        val read = mutableSetOf<MessageId>()

        fun add(message: Message) {
            all.value = listOf(message) + all.value
            sources.invalidate()
        }

        private inner class Rows : PagingSource<Int, Message>() {
            private val rows = all.value
            override val jumpingSupported get() = true
            override fun getRefreshKey(state: PagingState<Int, Message>) = state.anchorPosition?.let { maxOf(0, it - 50) }
            override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Message> {
                val key = params.key ?: 0
                if (key > 100) loading.await()
                val from = if (params is LoadParams.Prepend) maxOf(0, key - params.loadSize) else minOf(key, rows.size)
                val to = if (params is LoadParams.Prepend) key else minOf(from + params.loadSize, rows.size)
                return LoadResult.Page(rows.subList(from, to), from.takeIf { it > 0 }, to.takeIf { it < rows.size }, from, rows.size - to)
            }
        }

        override val conversations = object : ConversationRepository by fake.conversations {
            override fun conversation(id: ConversationId): Flow<Conversation?> = all.map { asha.copy(last = it.firstOrNull()) }
            override fun siblings(id: ConversationId): Flow<List<Conversation>> = flowOf(emptyList())
        }
        override val messages = object : MessageRepository by fake.messages {
            override fun paged(conversationId: ConversationId, binned: Boolean): Flow<PagingData<Message>> = Pager(PagingConfig(50, 50, true, 100, jumpThreshold = 300), pagingSourceFactory = sources).flow
            override fun message(id: MessageId): Flow<Message?> = all.map { list -> list.firstOrNull { it.id == id } }
            override suspend fun indexOf(conversationId: ConversationId, id: MessageId): Int? = all.value.indexOfFirst { it.id == id }.takeIf { it >= 0 }
            override suspend fun apply(ids: Set<MessageId>, action: MessageAction) {
                if (action == MessageAction.DELETE) deleted += ids
                if (action == MessageAction.MARK_READ) read += ids
            }
        }
        override val composer = object : ComposerRepository by fake.composer {
            override suspend fun send(request: SendRequest): MessageId {
                requests += request
                val message = said("out:${requests.size}", request.body, 500 + requests.size, true).copy(at = clock.now(), state = DeliveryState.SENDING)
                if (early) add(message)
                sending.await()
                if (full) throw IOException("the phone is full")
                if (!early) add(message)
                return message.id
            }
        }
    }

    private fun words(n: Int) = said("m$n", "Invented words number $n, and some more after them", 60 - n, n % 3 == 0)
    private val tall = (1..30).joinToString("\n") { "Line $it of a long letter" }

    private fun live(list: List<Message>, focus: String? = null) = Live(graph(), list).also { chat("t9", it, Moving, focus) }

    private fun stop() { rule.mainClock.autoAdvance = false }
    private fun frames(n: Int) = repeat(n) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
    private fun nodes(text: String) = rule.onAllNodes(named(text, true)).fetchSemanticsNodes()
    private fun place(text: String): Rect = nodes(text).last().let { Rect(it.positionInRoot, Offset(it.positionInRoot.x + it.size.width, it.positionInRoot.y + it.size.height)) }
    private fun field() = rule.onAllNodes(hasSetTextAction()).onLast()
    private fun box(): String = field().fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun list() = rule.onAllNodes(hasScrollToIndexAction()).let { all -> all[all.fetchSemanticsNodes().indexOfFirst { SemanticsProperties.VerticalScrollAxisRange in it.config }] }
    private fun scrolled() = list().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
    private fun press(text: String) = rule.onAllNodes(named(text, true) and tappable).onLast().performClick()
    private fun picture(): PixelMap = rule.onAllNodes(isRoot()).onFirst().look()
    private fun SemanticsNodeInteraction.look(): PixelMap {
        val file = File("build/outputs/roborazzi/motion_frame.png")
        captureRoboImage(file.path)
        return BitmapFactory.decodeFile(file.path).asImageBitmap().toPixelMap().also { file.delete() }
    }
    private fun PixelMap.count(at: Rect, color: Color): Int {
        var n = 0
        for (y in at.top.toInt() until minOf(at.bottom.toInt(), height)) for (x in at.left.toInt() until at.right.toInt()) if (this[x, y] == color) n++
        return n
    }

    // ---------- sending ----------

    @Test fun sentWordsStandInTheChatAtOnceAndNeverOverNewOnes() {
        val graph = live(List(5, ::words))
        await("number 0,")
        type("On my way, ten minutes")
        stop()
        graph.sending = CompletableDeferred()
        press("Send")
        frames(3)
        assertEquals("the words stand in the chat before the store has them", 1, nodes("On my way").size)
        assertTrue(place("On my way").bottom <= field().fetchSemanticsNode().positionInRoot.y)
        field().performTextReplacement("And")
        frames(2)
        val bubble = place("On my way")
        val now = picture()
        val fill = now[(bubble.left + 12).toInt(), bubble.center.y.toInt()]
        assertTrue("the bubble is drawn in its place", now.count(bubble, fill) > bubble.width * bubble.height / 3)
        val writing = field().fetchSemanticsNode().let { Rect(it.positionInRoot, Offset(it.positionInRoot.x + it.size.width, it.positionInRoot.y + it.size.height)) }
        assertTrue("nothing covers the new words: ${now.count(writing, fill)}", now.count(writing, fill) < 600)
        graph.sending.complete(Unit)
        repeat(30) {
            frames(1)
            assertEquals("frame $it", 1, nodes("On my way").size)
            assertEquals("frame $it", bubble.bottom, place("On my way").bottom, 1f)
        }
        assertEquals("And", box())
        assertEquals(listOf("On my way, ten minutes"), graph.requests.map { it.body })
    }

    @Test fun theSameWordsTwiceAreTwoBubblesWhateverComesFirst() {
        for (early in listOf(false, true)) assertEquals(early, runTwice(early))
    }

    private var shown by mutableStateOf<Live?>(null)

    private fun runTwice(early: Boolean): Boolean {
        val graph = Live(graph(), List(5, ::words)).also { it.early = early; it.sending = CompletableDeferred() }
        rule.mainClock.autoAdvance = true
        if (shown == null) {
            shown = graph
            show(Moving) { shown?.let { now -> androidx.compose.runtime.key(now) { androidx.compose.runtime.CompositionLocalProvider(androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner provides androidx.compose.runtime.remember { Owner() }) { ChatScreen(now, asha.id, nav) } } } }
        } else shown = graph
        await("number 0,")
        stop()
        repeat(2) { n ->
            field().performTextReplacement("Ok then")
            frames(1)
            press("Send")
            repeat(20) { frames(1); assertEquals("early $early, after tap $n", n + 1, nodes("Ok then").size) }
        }
        graph.sending.complete(Unit)
        repeat(40) { frames(1); assertEquals("early $early, frame $it", 2, nodes("Ok then").size) }
        assertEquals(2, graph.requests.size)
        return early
    }

    private class Owner : androidx.lifecycle.ViewModelStoreOwner { override val viewModelStore = androidx.lifecycle.ViewModelStore() }

    @Test fun wordsThatCouldNotBeSentLeaveTheChatAndComeBackToTheBox() {
        val graph = live(List(5, ::words))
        await("number 0,")
        type("On my way")
        graph.full = true
        graph.sending = CompletableDeferred()
        stop()
        press("Send")
        frames(4)
        graph.sending.complete(Unit)
        frames(12)
        assertEquals("On my way", box())
        // The box itself is one.
        assertEquals(1, nodes("On my way").size)
    }

    @Test fun aMessageBelongsToItsTapByIdAndNotByItsWords() {
        val old = said("a", "Ok", 1, true)
        fun tap(id: String) = Sent(old.copy(id = MessageId("tap:$id")), old.id, true)
        val one = tap("1")
        val two = tap("2")
        val a = old.copy(id = MessageId("out:1"), at = old.at + 1)
        val b = old.copy(id = MessageId("out:2"), at = old.at + 2)
        assertEquals("nothing came", listOf(two, one), sendsOf(listOf(one, two), listOf(old)).waiting)
        sendsOf(listOf(one, two), listOf(a, old)).let { assertEquals(one, it[a.id]); assertEquals(null, it[old.id]); assertEquals(listOf(two), it.waiting) }
        one.id = a.id
        sendsOf(listOf(one, two), listOf(b, a, old)).let { assertEquals(one, it[a.id]); assertEquals(two, it[b.id]); assertTrue(it.waiting.isEmpty()); it.settle() }
        assertTrue("deleted messages do not come back", sendsOf(listOf(one, two), listOf(old)).waiting.isEmpty())
        val other = old.copy(id = MessageId("in"), at = old.at + 3, outgoing = false)
        assertEquals("an incoming message is nobody's tap", 1, sendsOf(listOf(tap("3")), listOf(other, old)).waiting.size)
    }

    @Test fun aReadyReplyIsInTheBoxAtTheTap() {
        chat("t2", spec = Moving)
        await("Will call you")
        stop()
        press("Will call you")
        frames(1)
        assertEquals("Will call you", box())
        frames(1)
        assertTrue(field().fetchSemanticsNode().config[SemanticsProperties.Focused])
    }

    // ---------- the reader's place ----------

    @Test fun aLoadedArrivalStaysUnreadUntilItScrollsIntoView() {
        val graph = live(List(50, ::words))
        await("number 0,")
        list().performScrollToIndex(25)
        rule.waitForIdle()
        val arrival = said("new", "A new message", 61).copy(read = false)
        graph.add(arrival)
        await("1 new message")
        assertFalse(arrival.id in graph.read)
        list().performScrollToIndex(0)
        await("A new message")
        rule.waitUntil(6_000) { arrival.id in graph.read }
    }

    @Test fun aNewMessageLeavesTheReaderOfALongOneAlone() {
        val graph = live(listOf(said("long", tall, 60)) + List(5) { words(it + 1) })
        await("Line 30")
        list().performTouchInput { down(center); moveBy(Offset(0f, 20f)); repeat(5) { moveBy(Offset(0f, 32f)) }; advanceEventTime(500); up() }
        rule.waitForIdle()
        val before = place("Line 30")
        assertTrue("the end is out of sight: ${scrolled()}", scrolled() > 100)
        graph.add(said("new", "Something new", 61))
        rule.waitForIdle()
        assertEquals(before.top, place("Line 30").top, 1f)
        await("1 new message")
    }

    @Test fun aNewMessageDoesNotMoveTheListUnderAFinger() {
        val graph = live(listOf(said("long", tall, 60)) + List(5) { words(it + 1) })
        await("Line 30")
        stop()
        list().performTouchInput { down(center); moveBy(Offset(0f, 40f)) }
        frames(1)
        list().performTouchInput { moveBy(Offset(0f, 40f)) }
        frames(4)
        val before = place("Line 30").top
        assertTrue("it is under the finger: ${scrolled()}", scrolled() in 10f..90f)
        graph.add(said("new", "Something new", 61))
        frames(40)
        assertEquals("it came", 1, nodes("1 new message").size)
        assertEquals(before, place("Line 30").top, 1f)
        list().performTouchInput { up() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
    }

    @Test fun aNewMessageIsSeenByAReaderAtTheEnd() {
        val graph = live(List(20, ::words))
        await("number 0,")
        graph.add(said("new", "Something new", 61))
        await("Something new")
        rule.waitForIdle()
        assertTrue(place("Something new").bottom <= field().fetchSemanticsNode().positionInRoot.y)
    }

    @Test fun theWayToTheNewestShowsNoPageInBetween() {
        val letters = List(400) { n -> said("m$n", (1..6).joinToString("\n") { "Letter $n line $it" }, 400 - n) }
        live(letters)
        await("Letter 0 line")
        list().performScrollToIndex(200)
        rule.waitForIdle()
        stop()
        press("Go to the newest message")
        repeat(40) { frame ->
            frames(1)
            for (n in 10..30) assertTrue("letter $n at frame $frame", nodes("Letter $n line").isEmpty())
        }
        assertEquals(1, nodes("Letter 0 line").size)
    }

    @Test fun aShortWayToTheNewestMovesAndEndsThere() {
        live(List(60, ::words))
        await("number 0,")
        list().performScrollToIndex(6)
        rule.waitForIdle()
        stop()
        press("Go to the newest message")
        val steps = ArrayList<Float>()
        repeat(24) { frames(1); steps += scrolled() }
        assertTrue("it moves: $steps", steps.distinct().size > 6)
        assertEquals(steps.sortedDescending(), steps)
        assertEquals(0f, steps.last(), 1f)
    }

    // ---------- a jump ----------

    @Test fun aJumpDoesNotTakeTheListBackFromTheUser() {
        val graph = Live(graph(), List(2_000, ::words)).also { it.loading = CompletableDeferred() }
        chat("t9", graph, Moving, focus = "m1500")
        rule.waitUntil(6_000) { scrolled() > 10_000 }
        list().performTouchInput { down(center); repeat(10) { moveBy(Offset(0f, 60f)) }; advanceEventTime(500); up() }
        rule.waitForIdle()
        graph.loading.complete(Unit)
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1_000)
        // 500 for each row, and the user went several rows on.
        assertTrue("back at the target: ${scrolled()}", scrolled() > 1_500 * 500)
    }

    @Test fun onlyTheLastFoundMessageHasARing() {
        var flash by mutableStateOf(true)
        show(Moving) { Box(Modifier.testTag("ring").size(60.dp).flashRing(flash, RoundedCornerShape(0.dp))) }
        fun drawn(): Boolean = rule.onNodeWithTag("ring").look().let { map -> (0 until map.width).any { map[it, 2] != map[map.width / 2, map.height / 2] } }
        stop()
        flash = false; frames(2); flash = true
        frames(20)
        assertTrue(drawn())
        flash = false
        frames(2)
        assertFalse(drawn())
    }

    // ---------- the box ----------

    @Test fun theSendButtonStaysWhereItIsWhileTheBoxGrowsAndShrinks() {
        live(List(5, ::words))
        await("number 0,")
        type("Hi")
        stop()
        fun send() = rule.onAllNodes(named("Send", false) and tappable).onLast().fetchSemanticsNode().let { it.positionInRoot.y + it.size.height }
        val stands = send()
        for (text in listOf("Six lines\nof words\nthat I\nwrite\nto you\nnow", "One and\ntwo", "Hi", "Words that go on and on until they need a second line beside the SIM")) {
            field().performTextReplacement(text)
            repeat(14) { frames(1); assertEquals("frame $it of \"$text\"", stands, send(), 1f) }
        }
    }

    @Test fun theSimMovesUpForASecondLineAndComesBack() {
        live(List(5, ::words))
        await("number 0,")
        fun sim() = place("Sending with")
        fun top() = field().fetchSemanticsNode().positionInRoot.y
        type("Hi")
        assertTrue(sim().bottom > top())
        stop()
        // The middle of the chip: its touch area reaches over the words.
        fun above(text: String): Boolean { field().performTextReplacement(text); frames(2); return sim().center.y < top() }
        assertTrue("above the words", above("Words that go on and on until they need a second line"))
        assertFalse("beside them again", above("Hi"))
    }

    // ---------- the menu of a message ----------

    @Test fun aMenuThatGoesAwayDoesNothingMore() {
        val graph = live(List(5, ::words))
        await("number 1,")
        rule.onAllNodes(named("number 1,", true) and tappable).onFirst().performTouchInput { longClick() }
        await("Copy a part")
        stop()
        press("Star")
        frames(2)
        press("Delete")
        frames(20)
        assertEquals(emptyList<MessageId>(), graph.deleted)
        assertTrue("the menu is gone", nodes("Copy a part").isEmpty())
        assertEquals(1, nodes("number 1,").size)
    }

    // ---------- what makes room ----------

    /** Follows [at] for [count] frames and checks that it never goes more than [step] pixels in one of them. */
    private fun glides(what: String, count: Int, step: Float, at: () -> Float): List<Float> {
        val seen = listOf(at()) + List(count) { frames(1); at() }
        seen.zipWithNext { a, b -> assertTrue("$what jumps from $a to $b: $seen", abs(b - a) <= step) }
        return seen
    }

    @Test fun theReadyRepliesMakeRoomStepByStep() {
        chat("t2", spec = Moving)
        await("Will call you")
        stop()
        val last = { place("Reach by 1").bottom }
        val home = last()
        field().performTextReplacement("H")
        val away = glides("the first letter", 14, 40f, last)
        assertTrue("it begins in the third frame: $away", away[3] > home)
        assertTrue("it has room for the messages: $away", away.last() > home + 60f)
        assertTrue("the replies are gone", nodes("Will call you").isEmpty())

        field().performTextReplacement("")
        val back = glides("the empty box", 5, 40f, last)
        assertTrue("on its way: $back", back.last() in home + 4f..away.last() - 4f)
        // Written again in the middle of it.
        field().performTextReplacement("H")
        glides("the letter that comes back", 14, 40f, last).let { assertEquals(away.last(), it.last(), 1f) }
        field().performTextReplacement("")
        frames(20)
        assertEquals(home, last(), 1f)
    }

    @Test fun repliesThatGoAwayDoNotAnswer() {
        chat("t2", spec = Moving)
        await("Will call you")
        stop()
        val reply = nodes("Will call you").last().boundsInRoot.center
        field().performTextReplacement("H")
        frames(3)
        rule.onAllNodes(isRoot()).onFirst().performTouchInput { down(reply); advanceEventTime(40); up() }
        frames(2)
        assertEquals("H", box())
    }

    @Test fun withoutMotionTheRepliesAreGoneAtOnce() {
        chat("t2", spec = Light)
        await("Will call you")
        stop()
        val home = place("Reach by 1").bottom
        field().performTextReplacement("H")
        frames(2)
        val now = place("Reach by 1").bottom
        assertTrue("$home $now", now > home + 60f)
        frames(10)
        assertEquals(now, place("Reach by 1").bottom, 0f)
    }

    /** The time under a bubble pushes everything above it, and nothing lies over something else. */
    @Test fun aLineThatUnfoldsTakesTheBubblesAboveAlong() {
        live(List(20, ::words))
        await("number 0,")
        stop()
        fun gap() = place("number 1,").top - place("number 2,").bottom
        val between = gap()
        val home = place("number 2,").top
        fun touch() = rule.onAllNodes(named("number 1,", true)).onLast().performTouchInput { down(center); advanceEventTime(40); up() }
        fun watch(count: Int) = List(count) { frames(1); assertEquals("frame $it", between, gap(), 2f); place("number 2,").top }
        touch()
        val up = watch(20)
        assertTrue("it unfolds: $home $up", up.last() < home - 20f)
        assertTrue("in the first frames: $up", up[3] < home)
        touch()
        val half = watch(4).last()
        assertTrue("half closed: $half", half > up.last() + 1f && half < home - 1f)
        touch()
        assertEquals("opened again in the middle", up.last(), watch(20).last(), 1f)
        touch()
        assertEquals(home, watch(20).last(), 1f)
    }

    // ---------- choosing ----------

    /** The words themselves: the row around them speaks for them while messages are chosen. */
    private fun written(text: String) = rule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().map { it.positionInRoot }

    /** The held bubble comes home to where the messages stand then: they have gone aside for the circles. */
    @Test fun aHeldBubbleComesHomeToItsPlace() {
        live(List(20, ::words))
        await("number 0,")
        val home = written("number 1,").single().x
        stop()
        rule.onAllNodes(named("number 1,", true)).onLast().performTouchInput { longClick() }
        val rises = List(50) { frames(1); written("number 1,").minOf { it.y } }
        assertTrue("it stands still at the end: $rises", rises[49] == rises[40] && rises[0] > rises[49] + 20f)
        rises.dropWhile { it > rises.last() + 5f }.zipWithNext { a, b -> assertTrue("no step at the end: $rises", abs(b - a) <= 3f) }
        press("Select")
        var last = emptyList<Offset>()
        repeat(40) {
            frames(1)
            val now = written("number 1,")
            if (now.size > 1) last = now
        }
        val rest = written("number 1,").single()
        assertEquals("aside for the circles", home + 80f, rest.x, 1f)
        assertTrue("two of them: $last", last.size > 1)
        for (copy in last) assertEquals("the copy ends on the bubble: $last $rest", rest.x, copy.x, 12f)
    }

    @Test fun theMessagesGoAsideForTheCirclesAndComeBack() {
        live(List(20, ::words))
        await("number 0,")
        val left = { written("number 2,").last().x }
        val home = left()
        rule.onAllNodes(named("number 1,", true)).onLast().performTouchInput { longClick() }
        await("Select")
        stop()
        press("Select")
        val aside = glides("choosing", 16, 30f, left)
        assertTrue("at once: $aside", aside[3] > home)
        assertEquals(home + 80f, aside.last(), 1f)
        press("Cancel")
        val back = glides("back", 5, 30f, left)
        assertTrue("on its way: $back", back.last() in home + 2f..home + 78f)
        glides("home", 14, 30f, left).let { assertEquals(home, it.last(), 1f) }
    }
}
