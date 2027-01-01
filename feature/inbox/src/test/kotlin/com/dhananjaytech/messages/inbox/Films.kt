package com.dhananjaytech.messages.inbox

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.dhananjaytech.messages.design.motion.SharedScreen
import com.dhananjaytech.messages.design.motion.SharedStage
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.Playfulness
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.inbox.common.HomeMemory
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.model.SystemRepository
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** Six frames of each movement of Home and Search, side by side: `film_*.png`. A film without a movement fails. */
@Config(qualifiers = "en-rIN-w390dp-h1040dp-xhdpi")
class Films : Stage() {
    private val MovingDark = Moving.copy(mode = ThemeMode.Dark)
    private val folder = "build/outputs/roborazzi"
    private var now = 0

    /** Stops the clock; from here only [film] moves it. */
    private fun hold() {
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
    }

    private fun frame() {
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        // The data comes from a background thread.
        Thread.sleep(3)
    }

    private fun picture(top: Int, bottom: Int): Bitmap {
        val file = File("$folder/film_frame.png")
        rule.onAllNodes(isRoot()).onFirst().captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        val whole = BitmapFactory.decodeFile(file.path)
        file.delete()
        return Bitmap.createBitmap(whole, 0, top, whole.width, minOf(bottom, whole.height) - top)
    }

    /** Pictures of the band from [top] to [bottom] (in dp) at [times] in ms after [act]. [each] runs before frame n. */
    private fun film(name: String, top: Int, bottom: Int, times: List<Int>, each: (Int) -> Unit = {}, act: () -> Unit): List<Bitmap> {
        act()
        repeat(12) { Thread.sleep(20); rule.waitForIdle() }
        now = 0
        val frames = times.mapIndexed { i, time ->
            each(i)
            while (now + 8 < time) { frame(); now += 16 }
            picture(top * 2, bottom * 2)
        }
        val gap = 10
        val w = frames[0].width + gap
        val h = frames[0].height + gap
        val sheet = Bitmap.createBitmap(w * 3 - gap, h * 2 - gap, Bitmap.Config.ARGB_8888)
        Canvas(sheet).run {
            drawColor(0xFF6A6D7A.toInt())
            frames.forEachIndexed { i, f -> drawBitmap(f, (i % 3 * w).toFloat(), (i / 3 * h).toFloat(), null) }
        }
        File("$folder/film_$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertFalse("$name: nothing moves", frames.drop(1).all { it.sameAs(frames[0]) })
        return frames
    }

    /** How far the card that begins at [y] dp of a frame reaches without a hole, in dp. Looked at beside its rows' words, against the page beside the card. */
    private fun Bitmap.cardFrom(y: Int): Int {
        val page = 3 * 2
        val card = width - 18 * 2
        fun parts(c: Int) = listOf(c shr 16 and 255, c shr 8 and 255, c and 255)
        var at = y * 2
        while (at < height && parts(getPixel(card, at)).zip(parts(getPixel(page, at))).sumOf { (a, b) -> kotlin.math.abs(a - b) } > 16) at++
        return at / 2
    }

    /** The card "Today" is one surface in every frame: it never ends before its old and its new end. */
    private fun List<Bitmap>.stayWhole(name: String, from: Int) {
        val ends = map { it.cardFrom(from) }
        assertTrue("$name: no card at $from dp", ends.first() > from + 100)
        ends.forEachIndexed { i, end -> assertTrue("$name: a hole in frame $i, ends $ends", end >= minOf(ends.first(), ends.last()) - 2) }
    }

    /** How many dp of plain page lie below a card that ends at [end] dp. Only in dark, where the page and the cards are far apart. */
    private fun Bitmap.pageBelow(end: Int): Int = ((end - 6) * 2 until minOf((end + 24) * 2, height)).count { y ->
        (40 * 2 until width - 40 * 2 step 2).all { x -> getPixel(x, y).let { (it shr 16 and 255) + (it shr 8 and 255) + (it and 255) } < 52 }
    } / 2

    /** Something happens to the rows of "Today", in light and in dark. */
    private fun moves(name: String, graph: AppGraph, top: Int, bottom: Int, times: List<Int>, spec: DesignSpec, waitFor: String = "Rohan Kulkarni", clear: Boolean = false, act: () -> Unit) {
        home(graph, spec, waitFor)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(3))
        val band = rule.onAllNodesWithText("Today", useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInRoot.center.y / 2
        hold()
        val from = band.toInt() + 100 - top
        val before = picture(top * 2, bottom * 2).cardFrom(from)
        val frames = film(name + if (spec.mode == ThemeMode.Dark) "_dark" else "", top, bottom, times, act = act)
        frames.stayWhole(name, from)
        if (clear) frames.forEachIndexed { i, it -> it.pageBelow(it.cardFrom(from)).let { free -> assertTrue("$name: only $free dp of page below the card in frame $i", free >= 6) } }
        val start = frames.first().cardFrom(from)
        assertTrue("$name: the card jumps from $before to $start dp before anything moves", kotlin.math.abs(start - before) <= 2)
    }

    private fun readAll(name: String, playfulness: Playfulness) {
        home(spec = Moving.copy(playfulness = playfulness))
        rule.onNode(hasContentDescription("All", substring = true) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and !hasContentDescription("All tabs")).performTouchInput { longClick() }
        await("Mark all read")
        hold()
        film(name, 60, 700, listOf(100, 220, 340, 480, 700, 1_300)) { text("Mark all read").performClick() }
    }

    /** 9.11 and 9.1: the dots leave one after another, then the paper bits. */
    @Test fun allRead() = readAll("all_read", Playfulness.Normal)
    @Test fun allReadPlayful() = readAll("all_read_playful", Playfulness.Playful)

    /** 9.2: the round button grows into the search field. */
    @Test fun search() {
        var searching by mutableStateOf(false)
        val graph = graph()
        show(Moving, waitFor = "Aai") {
            SharedStage {
                AnimatedContent(searching, transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) }, label = "pages") { on ->
                    SharedScreen(this) { if (on) SearchScreen(graph, list) else InboxScreen(graph, nav, contentPadding = bars) }
                }
            }
        }
        hold()
        film("search", 0, 300, listOf(0, 60, 120, 200, 300, 600)) { rule.runOnIdle { searching = true } }
    }

    /** 9.5: a message lands. The card stays one surface while the rows change places. */
    private fun lands(spec: DesignSpec) {
        val base = graph()
        val chats = OwnChats(base.conversations)
        moves("lands", base.with(chats), 230, 620, listOf(0, 80, 160, 240, 340, 900), spec) { chats.receive("t5", "See you at 5", FakeData.NOW) }
    }
    @Test fun lands() = lands(Moving)
    @Test fun landsDark() = lands(MovingDark)

    /** A message of yesterday's chat comes: its row goes from one card into the other. */
    @Test fun crosses() {
        val base = graph()
        val chats = OwnChats(base.conversations)
        moves("crosses", base.with(chats), 330, 1000, listOf(0, 80, 160, 240, 340, 900), Moving) { chats.receive("t9", "See you at 5", FakeData.NOW) }
    }

    private fun gone(name: String, spec: DesignSpec, action: ConversationAction, id: String) {
        val graph = graph()
        moves(name, graph, 330, 1000, listOf(0, 50, 100, 160, 260, 700), spec, clear = spec.mode == ThemeMode.Dark) { graph.does(action, id) }
    }
    @Test fun archived() = gone("archived", Moving, ConversationAction.ARCHIVE, "t4")
    @Test fun archivedDark() = gone("archived", MovingDark, ConversationAction.ARCHIVE, "t4")
    @Test fun deletedLast() = gone("deleted_last", Moving, ConversationAction.DELETE, "t7")
    @Test fun deletedLastDark() = gone("deleted_last", MovingDark, ConversationAction.DELETE, "t7")
    @Test fun pinned() = gone("pinned", Moving, ConversationAction.PIN, "t5")

    /** 9.7: the time of the code is over, and the ticket is punched. */
    @Test fun punched() {
        val graph = graph()
        home(graph, Moving)
        hold()
        // The next look of the ticket at the clock is the start of a second.
        graph.clock.time -= 5_000
        var frames = 0
        while (rule.onAllNodes(hasContentDescription("4:17", substring = true)).fetchSemanticsNodes().isEmpty() && rule.onAllNodesWithText("4:17", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
            frame()
            assertTrue("the ticket has no clock", frames++ < 120)
        }
        film("punched", 100, 420, listOf(960, 1_100, 1_200, 1_300, 1_420, 1_900)) { graph.clock.time += 3_600_000 }
    }

    /** 9.8: the envelope behind the list. */
    @Test fun pull() {
        home(spec = Moving)
        hold()
        val root = rule.onAllNodes(isRoot()).onFirst()
        film("pull", 90, 330, listOf(0, 50, 100, 260, 340, 900), each = { i ->
            when (i) {
                1, 2, 3 -> root.performTouchInput { repeat(4) { moveBy(Offset(0f, 22f)) } }
                4 -> root.performTouchInput { up() }
            }
        }) { root.performTouchInput { down(Offset(300f, 900f)); moveBy(Offset(0f, 40f)) } }
    }

    /** 9.10: Undo brings the row back from the side it left to. */
    private fun undo(spec: DesignSpec) {
        val graph = graph()
        home(graph, spec)
        rule.onAllNodesWithText("Rohan Kulkarni", useUnmergedTree = true).onFirst().performTouchInput { swipe(Offset(500f, 10f), Offset(-150f, 10f), 250) }
        rule.waitUntil(8_000) { "t5" !in graph.ids() }
        // Undo before the page has let the row go would show nothing.
        rule.waitUntil(8_000) { rule.onAllNodesWithText("Rohan Kulkarni", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        rule.waitForIdle()
        hold()
        film("undo" + if (spec.mode == ThemeMode.Dark) "_dark" else "", 330, 900, listOf(0, 60, 110, 170, 240, 600)) { graph.undoLast() }.stayWhole("undo", 92)
    }
    @Test fun undo() = undo(Moving)
    @Test fun undoDark() = undo(MovingDark)

    /** 9.20: the end of the first read. */
    @Test fun sorted() {
        val base = graph()
        val index = MutableStateFlow(IndexState(IndexPhase.FIRST_READ, 41_200, 100_000))
        val busy = object : SystemRepository by base.system { override val index = index }
        home(object : AppGraph by base { override val system: SystemRepository = busy }, Moving, waitFor = "Sorting 41,200")
        hold()
        film("sorted", 60, 420, listOf(0, 160, 360, 900, 1_560, 2_000)) { index.value = IndexState(IndexPhase.IDLE, 100_000, 100_000) }
    }

    /** Idea 3: once, the first row shows what a swipe does. */
    @Test fun nudge() {
        memory().edit().putBoolean(HomeMemory.NUDGED, false).commit()
        home(spec = Moving)
        hold()
        var frames = 0
        while (!memory().getBoolean(HomeMemory.NUDGED, false)) {
            frame()
            assertTrue("no hint", frames++ < 200)
        }
        film("nudge", 280, 480, listOf(0, 80, 160, 600, 1_220, 1_800)) {}
    }

    /** Idea 2: the edge of a code in a row runs out. */
    @Test fun codeRunsOut() {
        val graph = graph(Proto.section(HomeSectionKind.CODE_TICKET, on = false))
        home(graph, Moving)
        hold()
        val start = graph.clock.time
        film("code_runs_out", 150, 420, List(6) { it * 11_000 }, each = { i -> graph.clock.time = start + i * 60_000L }) {}
    }

    /** 9.7: three seconds after a copy the ticket is one line. */
    @Test fun ticketGetsSmall() {
        home(spec = Moving)
        hold()
        film("ticket_small", 100, 420, listOf(0, 160, 500, 3_060, 3_200, 3_700)) { say("Copy").performClick() }
    }
}
