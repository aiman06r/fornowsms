package com.dhananjaytech.messages.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.CategoryRail
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.RailState
import com.dhananjaytech.messages.design.component.RailTab
import com.dhananjaytech.messages.design.component.ReorderList
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.ToastState
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.glass.BarAction
import com.dhananjaytech.messages.design.glass.BarItem
import com.dhananjaytech.messages.design.glass.BottomDock
import com.dhananjaytech.messages.design.glass.DockButton
import com.dhananjaytech.messages.design.glass.DockContent
import com.dhananjaytech.messages.design.glass.DockState
import com.dhananjaytech.messages.design.glass.LocalDock
import com.dhananjaytech.messages.design.glass.glassBackdrop
import com.dhananjaytech.messages.design.glass.rememberGlassBackdrop
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.ColorWave
import com.dhananjaytech.messages.design.motion.SwapIcon
import com.dhananjaytech.messages.design.motion.colorWave
import com.dhananjaytech.messages.design.motion.openTravel
import com.dhananjaytech.messages.design.motion.rememberColorWave
import com.dhananjaytech.messages.design.theme.AppColors
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.dhananjaytech.messages.design.theme.contrast
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/** An action happens at the tap, a new touch takes over from what is seen, and nothing that fades away can be pressed. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w392dp-h600dp-xhdpi")
class TakeOverTest {
    @get:Rule val rule = createComposeRule()

    private val light = DesignSpec(mode = ThemeMode.Light)
    private fun frames(count: Int) = repeat(count) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
    private fun picture(name: String) = File("build/outputs/roborazzi/takeover_$name.png").let { file -> frame(file) { rule.onRoot().captureRoboImage(file.path, it) } }
    private fun top(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y

    // ---------- sheets ----------

    private val events = mutableListOf<String>()

    private fun sheet(level: MotionLevel = MotionLevel.Full) {
        var open by mutableStateOf(true)
        rule.setContent {
            AppTheme(light.copy(motion = level)) {
                if (open) AppSheet({ events += "closed"; open = false }) { closer ->
                    AppText("Mark read", Modifier.testTag("act").tap { closer.act { events += "act" } })
                    AppText("Next sheet", Modifier.testTag("next").tap { closer.close { events += "next" } })
                    Box(Modifier.testTag("room").fillMaxWidth().height(240.dp))
                }
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
    }

    @Test fun `a sheet acts at the tap and only once`() {
        sheet()
        rule.onNodeWithTag("act").performClick()
        assertEquals(listOf("act"), events)
        frames(4)
        rule.onNodeWithTag("act").performTouchInput { click() }
        frames(1)
        assertEquals("the leaving sheet is deaf", listOf("act"), events)
        frames(20)
        assertEquals(listOf("act", "closed"), events)
    }

    @Test fun `what takes the place of a sheet waits for it`() {
        sheet()
        rule.onNodeWithTag("next").performClick()
        frames(4)
        assertEquals(emptyList<String>(), events)
        frames(20)
        assertEquals(listOf("closed", "next"), events)
    }

    @Test fun `without motion a sheet is gone before it acts`() {
        sheet(MotionLevel.Off)
        rule.onNodeWithTag("act").performClick()
        assertEquals(listOf("closed", "act"), events)
    }

    @Test fun `a sheet comes to rest without a step`() {
        sheet()
        val home = top("room")
        val room = rule.onNodeWithTag("room", useUnmergedTree = true)
        room.performTouchInput { down(center) }
        repeat(6) { room.performTouchInput { moveBy(Offset(0f, 12.dp.toPx())) }; frames(1) }
        frames(10)
        room.performTouchInput { up() }
        val way = List(60) { frames(1); top("room") }
        assertEquals("$way", home, way.last(), 0.01f)
        // The last way home, after the sheet was near its place for the first time.
        way.dropWhile { it > home + 6f }.zipWithNext { a, b -> assertTrue("no step at the end: $home $way", abs(b - a) <= 4f) }
    }

    @Test fun `a sheet is taken over where it is`() {
        sheet()
        val home = top("room")
        val room = rule.onNodeWithTag("room", useUnmergedTree = true)
        room.performTouchInput { down(center) }
        repeat(8) { room.performTouchInput { moveBy(Offset(0f, 12.dp.toPx())) }; frames(1) }
        frames(10) // rests, so the lift has no speed
        room.performTouchInput { up() }
        frames(3)
        val seen = top("room")
        assertTrue("on its way home: $home $seen", seen > home + 20f)
        room.performTouchInput { down(center); moveBy(Offset(0f, 20.dp.toPx())) }
        frames(1)
        val held = top("room")
        assertTrue("no jump: $seen $held", held - seen in -30f..45f)
        frames(20)
        assertEquals("it stays under the finger", held, top("room"), 1f)
        room.performTouchInput { up() }
        frames(60)
        assertEquals(home, top("room"), 1f)
        assertEquals(emptyList<String>(), events)
    }

    // ---------- toast ----------

    @Test fun `the button of a toast that fades does nothing and a new toast stays in place`() {
        val state = ToastState()
        var undone = 0
        rule.setContent { AppTheme(light) { Box(Modifier.fillMaxSize()) { ToastHost(state, Modifier.testTag("toast").align(Alignment.BottomCenter)) } } }
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { state.show("Archived", "Undo") { undone++ } }
        frames(40)
        val home = top("toast")
        rule.runOnIdle { state.show("Deleted", "Undo") { undone++ } }
        frames(2)
        assertEquals("only the words change", home, top("toast"), 0.5f)
        rule.runOnIdle { state.hide() }
        frames(2)
        rule.onNodeWithText("Undo").performTouchInput { click() }
        frames(1)
        assertEquals(0, undone)
    }

    // ---------- dock ----------

    private var picking by mutableStateOf(false)
    private var gone by mutableFloatStateOf(0f)
    private var deleted = 0
    private var painted = 0
    private var round by mutableStateOf<DockButton?>(null)

    @Composable private fun Dock() {
        val state = remember { DockState() }
        CompositionLocalProvider(LocalDock provides state) {
            AppTheme(light) {
                val backdrop = rememberGlassBackdrop()
                var tick by remember { mutableIntStateOf(0) }
                LaunchedEffect(Unit) { while (true) androidx.compose.runtime.withFrameNanos { tick++ } }
                Box(Modifier.fillMaxSize()) {
                    Page(Modifier.glassBackdrop(backdrop)) { Box(Modifier.fillMaxSize().drawBehind { drawRect(Color(0xFFE0E0E0 + tick % 2)); painted++ }) }
                    DockContent(round, actions = if (picking) listOf(BarAction(LineIcons.Trash, "Delete") { deleted++ }) else null)
                    BottomDock(
                        listOf(BarItem("a", LineIcons.Message, "Messages"), BarItem("b", LineIcons.Gear, "Settings")), 0, {}, null,
                        modifier = Modifier.testTag("dock").align(Alignment.BottomCenter), backdrop = backdrop, gone = { gone },
                    )
                }
            }
        }
    }

    @Test fun `an action of the bar is dead as soon as the selection ends`() {
        picking = true
        rule.mainClock.autoAdvance = false
        rule.setContent { Dock() }
        frames(30)
        val at = rule.onNodeWithText("Delete", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        rule.onRoot().performTouchInput { click(at) }
        frames(1)
        assertEquals(1, deleted)
        picking = false
        repeat(12) {
            frames(1)
            rule.onRoot().performTouchInput { click(at) }
        }
        frames(2)
        assertEquals("while it fades", 1, deleted)
    }

    @Test fun `the round button keeps its shadow while it fades`() {
        round = DockButton(LineIcons.Pencil, "New") {}
        rule.mainClock.autoAdvance = false
        rule.setContent { Dock() }
        frames(40)
        val at = rule.onNodeWithContentDescription("New", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        fun shade() = picture("button").getPixel(at.center.x.toInt(), (at.bottom + 6).toInt()).let { 0xE0 - android.graphics.Color.green(it) }
        val whole = shade()
        assertTrue("it has a shadow: $whole", whole > 8)
        round = null
        val way = List(4) { frames(1); shade() }
        assertTrue("it fades with the button: $whole $way", way.all { it > whole / 2 })
    }

    @Test fun `the bar stands where the page change says and records nothing out of the screen`() {
        rule.mainClock.autoAdvance = false
        rule.setContent { Dock() }
        frames(20)
        val words = { rule.onNodeWithContentDescription("Settings").fetchSemanticsNode().positionInRoot.y }
        val home = words()
        gone = 0.5f
        frames(1)
        assertEquals("half way", home + rule.onNodeWithTag("dock").fetchSemanticsNode().size.height / 2f, words(), 1f)
        gone = 1f
        frames(3)
        val from = painted
        frames(10)
        assertTrue("the page is drawn once a frame: ${painted - from}", painted - from <= 11)
    }

    // ---------- page change ----------

    @Test fun `no dark or empty moment when a page opens and closes`() {
        var open by mutableStateOf(false)
        var back = false
        rule.setContent {
            AppTheme(light) {
                val motion = AppTheme.motion
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AnimatedContent(open, transitionSpec = { motion.openTravel(back) }, label = "page") { Box(Modifier.fillMaxSize().background(if (it) Color.White else Color(0xFFFEFEFE))) }
                }
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        for (way in listOf(true, false)) {
            back = !way
            open = way
            repeat(18) { step ->
                frames(1)
                if (step % 3 != 0) return@repeat
                val ground = picture("travel").getPixel(300, 300) and 0xFF
                assertTrue("open $way, frame $step: $ground", ground >= 0xFD)
            }
        }
    }

    // ---------- reorder ----------

    @Test fun `one move takes a row over all the rows it passes`() {
        var items by mutableStateOf(listOf("One", "Two", "Three", "Four", "Five"))
        rule.setContent {
            AppTheme(light) {
                Column { ReorderList(items, { it }, { items = it }) { item, handle, _ -> Box(Modifier.testTag("row $item").fillMaxWidth().height(60.dp)) { Box(handle.testTag(item).fillMaxWidth().height(60.dp)) } } }
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        val grip = rule.onNodeWithTag("One", useUnmergedTree = true)
        grip.performTouchInput { down(center); moveBy(Offset(0f, 250.dp.toPx())) }
        frames(1)
        val held = top("row One")
        assertTrue("it is under the finger: $held", abs(held - 250 * 2) < 50f)
        grip.performTouchInput { up() }
        frames(3)
        assertEquals(listOf("Two", "Three", "Four", "Five", "One"), items)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(240 * 2f, top("row One"), 1f)
    }

    @Test fun `a row on its way home is taken where it stands`() {
        rule.setContent {
            AppTheme(light) {
                Column { ReorderList(listOf("One", "Two", "Three"), { it }, {}) { item, handle, _ -> Box(Modifier.testTag("row $item").fillMaxWidth().height(200.dp)) { Box(handle.testTag(item).fillMaxWidth().height(200.dp)) } } }
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        val grip = rule.onNodeWithTag("One", useUnmergedTree = true)
        grip.performTouchInput { down(center); repeat(9) { moveBy(Offset(0f, 10.dp.toPx())) } }
        frames(20)
        grip.performTouchInput { up() }
        frames(3)
        val seen = top("row One")
        assertTrue("still on its way: $seen", seen > 20f)
        grip.performTouchInput { down(center); moveBy(Offset(0f, 20.dp.toPx())) }
        frames(1)
        assertTrue("no jump: $seen ${top("row One")}", top("row One") - seen in -30f..45f)
    }

    // ---------- colour wave ----------

    @Test fun `a second colour goes on from what is seen`() {
        var ground by mutableStateOf(Color.Red)
        var turn by mutableIntStateOf(0)
        val next = listOf(Color.Red, Color.Blue, Color.Green)
        rule.setContent {
            AppTheme(light) {
                val wave: ColorWave = rememberColorWave()
                // Like the preview: a new turn cancels the one before it.
                LaunchedEffect(turn) { if (turn > 0) wave.paint(Offset(100f, 100f)) { ground = next[turn] } }
                Box(Modifier.fillMaxSize().colorWave(wave).background(ground))
            }
        }
        rule.waitForIdle()
        picture("wave")
        rule.mainClock.autoAdvance = false
        turn = 1
        frames(8)
        val half = picture("wave")
        assertEquals("blue inside", Color.Blue, Color(half.getPixel(110, 110)))
        assertEquals("red outside", Color.Red, Color(half.getPixel(770, 1180)))
        turn = 2
        repeat(4) {
            frames(1)
            assertEquals("the far corner never jumps", Color.Red, Color(picture("wave").getPixel(770, 1180)))
        }
    }

    // ---------- one thing on its way ----------

    @Test fun `the pill goes to a far tab in one move and turns where it is`() {
        val rail = RailState()
        val tabs = List(5) { RailTab("$it", "Tab $it", if (it % 2 == 0) Color.Red else Color.Blue) }
        var page by mutableIntStateOf(0)
        lateinit var scope: CoroutineScope
        rule.setContent { AppTheme(light) { scope = rememberCoroutineScope(); CategoryRail(tabs, { page.toFloat() }, {}, state = rail) } }
        rule.waitForIdle()
        fun x(): Float { picture("pill"); return rail.pill!!.first.left }
        val start = x()
        rule.mainClock.autoAdvance = false
        fun go(to: Int, level: MotionLevel = MotionLevel.Full) = rule.runOnIdle { scope.launch { rail.leap(AppMotion(level, 1f)) { page = to } } }

        go(4)
        val way = listOf(start) + List(9) { frames(1); x() }
        assertTrue("it moves at once: $way", way[2] > start)
        way.zipWithNext { a, b -> assertTrue("one way, without a jump: $way", b - a in -0.5f..260f) }

        go(0)
        frames(1)
        assertEquals("it turns where it is", way.last(), x(), 40f)
        frames(24)
        assertEquals(start, x(), 0.5f)

        go(4, MotionLevel.Off)
        frames(1)
        assertTrue("without motion it is there", x() > way.last())
    }

    @Test fun `an icon that changes is never away`() {
        var icon by mutableStateOf(LineIcons.Search)
        rule.setContent { AppTheme(light) { Box(Modifier.fillMaxSize().background(Color.White), Alignment.Center) { SwapIcon(icon, size = 48.dp) { Color.Black } } } }
        rule.waitForIdle()
        fun ink(): Int { val now = picture("swap"); var n = 0; for (y in 0 until now.height step 2) for (x in 0 until now.width step 2) if (Color(now.getPixel(x, y)).red < 0.8f) n++; return n }
        val whole = ink()
        rule.mainClock.autoAdvance = false
        fun turn(to: ImageVector, count: Int) { icon = to; repeat(count) { frames(1); ink().let { n -> assertTrue("frame $it: $n of $whole", n > whole / 8) } } }
        turn(LineIcons.Close, 4)
        // Changed again in the middle, and once more.
        turn(LineIcons.Search, 2)
        turn(LineIcons.Close, 24)
    }

    @Test fun `day and night change together and turn where they are`() {
        var mode by mutableStateOf(ThemeMode.Light)
        lateinit var colors: AppColors
        rule.setContent { AppTheme(light.copy(mode = mode)) { colors = AppTheme.colors; Page { AppText("Hello") } } }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        fun light() = colors.background.luminance()
        val day = light()
        mode = ThemeMode.Dark
        val steps = List(20) { frames(1); Triple(light(), colors.night, contrast(colors.ink, colors.background)) }
        assertTrue("it has begun in the fourth frame: $steps", steps[3].first < day)
        steps.zipWithNext { a, b -> assertTrue("$steps", b.first <= a.first + 0.001f && b.second >= a.second) }
        assertTrue("words can be read again soon: $steps", steps.count { it.third < 3f } <= 4)
        assertEquals(1f, steps.last().second, 0f)

        mode = ThemeMode.Light
        frames(8)
        val dusk = colors.night
        assertTrue("in the middle: $dusk", dusk in 0.05f..0.95f)
        mode = ThemeMode.Dark
        // The way to the day may take one more step before it turns.
        val back = listOf(dusk) + List(24) { frames(1); colors.night }
        assertTrue("it turns where it is: $back", back.zipWithNext().all { (a, b) -> b - a in -0.2f..0.2f })
        assertTrue("one way back: $back", back.drop(2).zipWithNext().all { (a, b) -> b >= a })
        assertEquals(1f, colors.night, 0f)
    }
}
