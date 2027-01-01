package com.dhananjaytech.messages.design

import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.OrdersColor
import com.dhananjaytech.messages.design.component.CopyChip
import com.dhananjaytech.messages.design.component.Avatar
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.MessageRow
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.dhananjaytech.messages.design.motion.ConfettiBurst
import com.dhananjaytech.messages.design.motion.openTravel
import androidx.compose.animation.AnimatedContent
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeWithVelocity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.*
import com.dhananjaytech.messages.design.glass.BarItem
import com.dhananjaytech.messages.design.glass.BottomDock
import com.dhananjaytech.messages.design.glass.DockButton
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.*
import com.dhananjaytech.messages.design.theme.Accent
import com.dhananjaytech.messages.design.theme.AccentSwatch
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.Playfulness
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.dhananjaytech.messages.design.theme.mixInto
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import kotlinx.coroutines.delay
import com.dhananjaytech.messages.design.theme.ChangeHighlights
import com.dhananjaytech.messages.design.theme.SendEffect
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.component.cardAngle
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The ten showpieces of docs/build/MOTION.md as film strips, `film_*.png`: one row each for Calm, Normal and Playful,
 * time from left to right. Every name and number is invented. Look at the pictures after a change.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w392dp-h700dp-xhdpi")
class ShowpieceTest {
    @get:Rule val rule = createComposeRule()

    private val light = DesignSpec(mode = ThemeMode.Light)
    private val folder = "build/outputs/roborazzi"

    /** Films [content] at [times], in ms after `go` turned true. Returns the frames of each level. */
    private fun film(
        name: String, width: Int, height: Int, times: List<Int>, spec: DesignSpec = light, start: () -> Unit = {},
        content: @Composable (go: Boolean) -> Unit,
    ): Map<Playfulness, List<Bitmap>> {
        var play by mutableStateOf(Playfulness.Calm)
        var go by mutableStateOf(false)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            key(play) {
                AppTheme(spec.copy(playfulness = play)) {
                    Box(Modifier.size(width.dp, height.dp).testTag("stage").drawBehind { drawRect(Color(0xFFF8F4EE)) }) { content(go) }
                }
            }
        }
        val shots = LinkedHashMap<Playfulness, List<Bitmap>>()
        for (level in Playfulness.entries) {
            go = false
            play = level
            repeat(6) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
            go = true
            start()
            var now = 0
            shots[level] = times.map { time ->
                while (now + 8 < time) {
                    rule.mainClock.advanceTimeByFrame()
                    rule.waitForIdle()
                    now += 16
                }
                val file = File("$folder/film_frame.png")
                frame(file) { rule.onNodeWithTag("stage").captureRoboImage(file.path, it) }
            }
        }
        val first = shots.values.first().first()
        val gap = 8
        val sheet = Bitmap.createBitmap((first.width + gap) * times.size, (first.height + gap) * shots.size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(0xFF8A8D9A.toInt()) }
        shots.values.forEachIndexed { row, frames ->
            frames.forEachIndexed { i, frame -> canvas.drawBitmap(frame, i * (first.width + gap).toFloat(), row * (first.height + gap).toFloat(), null) }
        }
        File("$folder/film_$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return shots
    }

    private fun Map<Playfulness, List<Bitmap>>.moves() = forEach { (level, frames) ->
        assertFalse("$level: nothing happens", frames.first().sameAs(frames.last()) && frames.first().sameAs(frames[frames.size / 2]))
    }

    /** Every level ends in the same picture. */
    private fun Map<Playfulness, List<Bitmap>>.agree() =
        assertTrue("the levels end differently", values.map { it.last() }.zipWithNext().all { (a, b) -> a.sameAs(b) })

    @Test fun tear() = film("tear", 392, 150, listOf(0, 32, 64, 96, 128, 208, 320, 1400)) { go ->
        Box(Modifier.fillMaxSize().padding(16.dp), Alignment.Center) { CodeTicket(MyntraPay, "482 916", "HDFC Bank · 4:08 left", {}, timeLeft = 0.8f, copied = go) }
    }.run { moves(); agree() }

    /** The same sender's next code, while the old one hangs torn off. Then a code that is only uncovered: no brackets. */
    @Test fun freshCode() = film("fresh", 392, 150, listOf(0, 16, 48, 80, 128, 176, 208, 480)) { go ->
        Box(Modifier.fillMaxSize().padding(16.dp), Alignment.Center) {
            CodeTicket(MyntraPay, if (go) "739 204" else "482 916", "HDFC Bank · 4:59 left", {}, copied = !go)
        }
    }.run { moves(); agree() }

    @Test fun `an uncovered code is not a new code`() = film("uncovered", 392, 150, listOf(48, 480)) { go ->
        Box(Modifier.fillMaxSize().padding(16.dp), Alignment.Center) { CodeTicket("Google", if (go) "739 204" else "••• •••", "4:59 left", {}) }
    }.values.forEach { (early, late) -> assertTrue(early.sameAs(late)) }

    @Test fun glass() = film("glass", 392, 110, listOf(0, 32, 64, 96, 128, 176, 240, 800)) { go ->
        Page {
            BottomDock(
                listOf(BarItem("m", LineIcons.Message, "Messages", 12), BarItem("r", LineIcons.Bell, "Reminders"), BarItem("w", LineIcons.Wallet, "Money"), BarItem("s", LineIcons.Gear, "Settings")),
                if (go) 2 else 0, {}, DockButton(LineIcons.Pencil, "New message", {}), Modifier.align(Alignment.BottomCenter), dock = null,
            )
        }
    }.run { moves(); agree() }

    @Test fun shortReply() = film("send_short", 300, 330, listOf(0, 16, 48, 80, 112, 192, 288, 400, 640)) { go -> Sending(go, "On my way", late = 32) }.moves()

    @Test fun onlyTheOutlineFlies() = film("send_outline", 300, 330, listOf(0, 48, 80, 112, 192, 288, 640)) { go ->
        AppTheme(light.copy(playfulness = AppTheme.spec.playfulness, sendEffect = SendEffect.Outline)) { Sending(go, "On my way") }
    }.moves()

    @Test fun picking() = film("picking", 392, 190, listOf(0, 32, 64, 96, 128, 176, 240, 480)) { go ->
        Page { Column(Modifier.padding(13.dp)) { AppCard {
            MessageRow("Aai", AnnotatedString("Reach by 1"), "9:32", { Avatar("Aai") }, {}, selecting = go, selected = go)
            MessageRow("Priya", AnnotatedString("See you there"), "8:02", { Avatar("Priya") }, {}, selecting = go, divider = true)
        } } }
    }.run { moves(); agree() }

    @Test fun pinAndStar() = film("pin_star", 392, 90, listOf(0, 32, 64, 96, 128, 176, 240, 640)) { go ->
        Page { Column(Modifier.padding(13.dp)) { AppCard { MessageRow("Aai", AnnotatedString("Reach by 1"), "9:32", { Avatar("Aai") }, {}, pinned = go, starred = go) } } }
    }.run { moves(); agree() }

    @Test fun parcelCode() = film("parcel_code", 392, 110, listOf(0, 32, 64, 96, 128, 208, 320, 640)) { go ->
        Page { Column(Modifier.padding(13.dp)) { CopyChip("6071", OrdersColor.Category, {}, large = true, copied = go, label = "Delivery code") } }
    }.run { moves(); agree() }

    /** Each tab is tapped once; its icon moves in Normal and Playful. */
    @Test fun barIcons() {
        val items = listOf(BarItem("m", LineIcons.Message, "Messages"), BarItem("r", LineIcons.Bell, "Reminders"), BarItem("w", LineIcons.Wallet, "Money"), BarItem("s", LineIcons.Gear, "Settings"))
        var open by mutableStateOf(0)
        film("bar_icons", 392, 110, listOf(0, 48, 96, 144, 192, 256, 320, 900), start = { rule.onNodeWithContentDescription("Reminders").performClick() }) { go ->
            Page { BottomDock(items, if (go) open else 0, { open = it }, null, Modifier.align(Alignment.BottomCenter), dock = null) }
        }.moves()
    }

    @Test fun openPage() = film("open", 200, 330, listOf(0, 32, 64, 96, 128, 176, 240, 480)) { go ->
        val motion = AppTheme.motion
        AnimatedContent(go, transitionSpec = { motion.openTravel(back = !targetState) }, label = "page") { new ->
            Page { AppText(if (new) "A conversation with Aai and all of its words" else "The list of messages that was here before", Modifier.padding(16.dp)) }
        }
    }.run { moves(); agree() }

    /** The three celebrations: a few bits of paper at Normal, everything at Playful, nothing at Calm. */
    @Test fun celebration() {
        val frames = film("celebration", 300, 300, listOf(0, 96, 192, 320, 480, 640, 1000, 1500)) { go ->
            Page { Box(Modifier.fillMaxSize(), Alignment.Center) { ConfettiBurst(go, Modifier.size(56.dp)) } }
        }
        assertTrue("Calm stays still", frames.getValue(Playfulness.Calm).zipWithNext().all { (a, b) -> a.sameAs(b) })
        for (level in listOf(Playfulness.Normal, Playfulness.Playful)) assertFalse("$level throws paper", frames.getValue(level).let { it[0].sameAs(it[2]) })
    }

    @Test fun `nothing flies`() {
        film("send_instant", 300, 330, listOf(48, 640)) { go ->
            AppTheme(light.copy(playfulness = AppTheme.spec.playfulness, sendEffect = SendEffect.Instant)) { if (go) Sending(go, "On my way") }
        }.let { shots -> assertTrue(shots.getValue(Playfulness.Calm).let { (early, late) -> early.sameAs(late) }) }
    }

    @Test fun `no code is marked`() {
        film("unmarked", 392, 150, listOf(48, 640)) { go ->
            AppTheme(light.copy(playfulness = AppTheme.spec.playfulness, highlights = ChangeHighlights.WhileEditing)) {
                Box(Modifier.fillMaxSize().padding(16.dp), Alignment.Center) { CodeTicket("Google", if (go) "739 204" else "482 916", "4:59 left", {}) }
            }
        }.values.forEach { (early, late) -> assertTrue(early.sameAs(late)) }
    }

    @Test fun `which marks play`() {
        fun plays(level: MotionLevel, highlights: ChangeHighlights) = AppMotion(level, 1f, highlights = highlights).let { it.marks(editing = false) to it.marks(editing = true) }
        assertEquals(true to true, plays(MotionLevel.Full, ChangeHighlights.All))
        assertEquals(false to true, plays(MotionLevel.Full, ChangeHighlights.WhileEditing))
        assertEquals(false to false, plays(MotionLevel.Full, ChangeHighlights.None))
        assertEquals(false to false, plays(MotionLevel.Reduced, ChangeHighlights.All))
    }

    @Test fun `a turned SIM can be read after 140 ms`() {
        for (playful in listOf(false, true)) for (ms in 140..600) {
            val face = kotlin.math.cos(Math.toRadians(cardAngle(ms.toFloat(), playful).toDouble()))
            assertTrue("$playful at $ms: $face", face > 0.95)
        }
    }

    @Composable
    private fun Bill(struck: () -> Float, modifier: Modifier = Modifier) = AppCard(modifier) {
        Row(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            IconTile(CategoryIcon.Electricity.ref)
            Column(Modifier.weight(1f)) {
                StrikeText("Tata Power", struck)
                AppText("Due 28 Dec", style = AppTheme.type.meta, color = AppTheme.colors.inkSoft)
            }
            Amount("₹2,084", Money.Plain, Modifier.underStamp(struck))
        }
    }

    @Test fun paidAndFolded() {
        var gone = 0
        film("paid", 300, 210, listOf(0, 32, 64, 96, 128, 208, 400, 448, 480, 560, 900)) { go ->
            Column(Modifier.padding(12.dp)) {
                FileAway(go, { gone++ }, stamp = "Paid") { Bill(it, Modifier.padding(bottom = 10.dp)) }
                AppCard { SettingRow("The next card") }
            }
        }.moves()
        assertEquals("each level tells the list once", 3, gone)
    }

    @Test fun foldsSideways() = film("paid_strip", 392, 110, listOf(0, 160, 400, 448, 480, 560, 900)) { go ->
        Row(Modifier.padding(12.dp), Arrangement.spacedBy(10.dp)) {
            FileAway(go, {}, stamp = "Paid", sideways = true) { Bill(it, Modifier.width(230.dp)) }
            AppCard(Modifier.width(120.dp)) { SettingRow("Next") }
        }
    }.moves()

    @Test fun train() = film("train", 300, 90, listOf(0, 96, 192, 288, 448, 640, 960)) { go ->
        Box(Modifier.fillMaxSize().padding(16.dp), Alignment.Center) { if (go) RouteLine(LineIcons.Train, Color(0xFF0B7A75), trip = "Deccan Queen") }
    }.agree()

    @Test fun parcel() = film("parcel", 300, 110, listOf(0, 96, 208, 320, 480, 640, 900)) { go ->
        Box(Modifier.fillMaxSize().padding(12.dp), Alignment.Center) {
            StepLine(listOf("Packed", "On the way", "Out for delivery", "Delivered"), if (go) 2 else 0, rider = CategoryIcon.Shopping.ref)
        }
    }.run { moves(); agree() }

    @Test fun parcelArrives() = film("parcel_last", 300, 110, listOf(0, 48, 96, 128, 160, 192, 240, 640)) { go ->
        Box(Modifier.fillMaxSize().padding(12.dp), Alignment.Center) {
            StepLine(listOf("Packed", "On the way", "Out for delivery", "Delivered"), if (go) 3 else 2, rider = CategoryIcon.Shopping.ref)
        }
    }.agree()

    @Test fun pockets() = film("pockets", 300, 260, listOf(0, 112, 208, 320, 432, 560, 1800)) { go ->
        val density = LocalDensity.current
        val colors = listOf(Color(0xFF2F8F4E), Color(0xFFC98A12), Color(0xFF2B63D9))
        val icons = listOf(CategoryIcon.Cash, CategoryIcon.Bills, CategoryIcon.Travel)
        val motion = AppTheme.motion
        fun place(x: Float, y: Float) = with(density) { Offset(x.dp.toPx(), y.dp.toPx()) }
        colors.forEachIndexed { i, color ->
            Box(Modifier.offset((12 + i * 94).dp, 150.dp).size(88.dp, 60.dp).drawBehind { drawRoundRect(color.mixInto(Color.Black, 0.72f), cornerRadius = CornerRadius(18.dp.toPx())) })
        }
        val landed = remember { colors.map { mutableIntStateOf(0) } }
        colors.indices.forEach { i ->
            val time = remember { Animatable(0f) }
            LaunchedEffect(go) {
                if (!go) return@LaunchedEffect
                kotlinx.coroutines.delay(motion.millis(65 * i).toLong())
                time.animateTo(1f, motion.tween(340, easing = LinearEasing))
                landed[i].intValue++
            }
            Column(
                Modifier.arcFlight(place(70f + 70 * i, 40f + 14 * i), place(56f + 94 * i, 192f), { time.value }, turn = if (i % 2 == 0) 9f else -9f, endScale = 0.5f)
                    .size(130.dp, 58.dp).drawBehind { drawRoundRect(Color.White, cornerRadius = CornerRadius(12.dp.toPx())) }.padding(10.dp),
            ) {
                AppText(listOf("AX-HDFCBK", "VM-TPOWER", "JD-IRCTCS")[i], style = AppTheme.type.section)
                AppText("Rs 1,856 debited", style = AppTheme.type.meta, maxLines = 1)
            }
        }
        colors.forEachIndexed { i, color ->
            Box(
                Modifier.offset((12 + i * 94).dp, 172.dp).size(88.dp, 76.dp).catches(landed[i].intValue).drawBehind { drawRoundRect(color.mixInto(Color.White, 0.3f), cornerRadius = CornerRadius(18.dp.toPx())) },
                Alignment.Center,
            ) { AppIcon(icons[i].ref, size = 40.dp) }
        }
    }.run { moves(); agree() }

    @Test fun wave() = film("wave", 260, 330, listOf(0, 64, 128, 224, 320, 560)) { go ->
        val play = AppTheme.spec.playfulness
        var accent by remember { mutableStateOf<Accent>(Accent.Swatch(AccentSwatch.Violet)) }
        val outside = AppTheme.motion
        AppTheme(light.copy(accent = accent, motion = MotionLevel.Off, playfulness = play)) {
            CompositionLocalProvider(LocalMotion provides outside) {
                val wave = rememberColorWave()
                LaunchedEffect(go) { if (go) wave.paint(Offset(130f, 560f)) { accent = Accent.Swatch(AccentSwatch.Teal) } }
                Page {
                    Column(Modifier.fillMaxSize().colorWave(wave).drawBehind { drawRect(Color(0xFFF8F4EE)) }.padding(12.dp), Arrangement.spacedBy(10.dp)) {
                        CodeTicket(MyntraPay, "482 916", "HDFC Bank", {})
                        AppButton("Send", {}, Modifier.fillMaxWidth())
                        SettingRow("Colour", trailing = { AppToggle(true, {}) })
                    }
                }
            }
        }
    }.run { moves(); agree() }

    @Test fun sendLift() = film("send", 300, 330, listOf(0, 16, 48, 80, 112, 192, 288, 400, 640)) { go -> Sending(go, "On my way, ten minutes. Shall I bring something for lunch?") }.moves()

    @Composable
    private fun Sending(go: Boolean, words: String, late: Long = 0) {
        var sent by remember { mutableStateOf(false) }
        var there by remember { mutableStateOf(false) }
        val lift = rememberSendLift()
        val text = AnnotatedString(words)
        val density = LocalDensity.current.density
        LaunchedEffect(go) {
            if (!go) return@LaunchedEffect
            lift.start("new", text, Rect(12f * density, 262f * density, 236f * density, 318f * density), Offset(26f * density, 271f * density))
            sent = true
            delay(late)
            there = true
        }
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth().padding(12.dp).padding(top = 40.dp), Arrangement.spacedBy(8.dp)) {
                ChatBubble(false) { AppText("Lunch is at one, everyone is here.", style = AppTheme.type.bubble, color = it) }
                if (there) ChatBubble(true, Modifier.align(Alignment.End).widthIn(max = 230.dp).sendLanding(lift, "new")) { AppText(text, style = AppTheme.type.bubble, color = it) }
            }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(56.dp).drawBehind { drawRoundRect(Color.White, cornerRadius = CornerRadius(20.dp.toPx())) }.padding(horizontal = 14.dp, vertical = 9.dp)) {
                    if (!sent) AppText(text, style = AppTheme.type.bubble)
                }
                val accent = AppTheme.colors.accent
                Box(Modifier.size(48.dp).drawBehind { drawCircle(accent) }, Alignment.Center) { AppIcon(LineIcons.Send, Modifier.sendsOff(sent), 22.dp, Color.White) }
            }
            SendLiftLayer(lift)
        }
    }

    @Test fun previewGrows() {
        var done = 0
        film("grow", 200, 400, listOf(0, 48, 80, 112, 144, 176, 240, 320, 640)) { go ->
            val density = LocalDensity.current.density
            val from = Rect(50f * density, 90f * density, 150f * density, 290f * density)
            if (!go) Box(Modifier.offset(50.dp, 90.dp).size(100.dp, 200.dp)) { MiniPage("Sample") } else GrowReveal(from, { done++ }, sample = { MiniPage("Sample") }) {
                Page { Column { PageHeader("Messages"); Column(Modifier.padding(10.dp)) { AppCard { repeat(4) { SettingRow("Real row ${it + 1}", divider = it > 0) } } } } }
            }
        }.agree()
        assertEquals(3, done)
    }

    @Composable
    private fun MiniPage(title: String) = Box(Modifier.fillMaxSize().drawBehind { drawRoundRect(Color(0xFFE4DDF8), cornerRadius = CornerRadius(30.dp.toPx())) }.padding(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { repeat(5) { AppText("$title $it", style = AppTheme.type.meta) } }
    }

    @Test fun simFlip() = film("sim", 392, 170, listOf(0, 32, 64, 80, 112, 144, 208, 288, 1800)) { go ->
        Row(Modifier.fillMaxSize().padding(12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            SimCard("Airtel", "SIM 1", Airtel.color, !go, {}, Modifier.weight(1f), height = 130.dp, editable = true)
            SimCard("Jio", "SIM 2", Jio.color, go, {}, Modifier.weight(1f), height = 130.dp, editable = true)
        }
    }.run { moves(); agree() }

    @Test fun dateStrip() {
        val lists = ArrayList<LazyListState>()
        film(
            "strip", 392, 100, listOf(0, 80, 160, 280, 440, 640, 1600),
            start = { rule.onNodeWithTag("days").performTouchInput { swipeWithVelocity(Offset(width * 0.8f, 40f), Offset(width * 0.45f, 40f), 3200f, 160) } },
        ) {
            val list = remember { LazyListState().also { lists += it } }
            val pitch = with(LocalDensity.current) { 52.dp.toPx() }
            val fling = rememberSlotFling({ list.firstVisibleItemIndex * pitch + list.firstVisibleItemScrollOffset }) { at, speed -> slotAfter(at, speed, pitch) }
            LazyRow(Modifier.fillMaxWidth().padding(top = 14.dp).testTag("days"), list, PaddingValues(horizontal = 12.dp), flingBehavior = fling) {
                items(60) { day ->
                    Column(Modifier.size(52.dp, 70.dp), Arrangement.Center, Alignment.CenterHorizontally) { AppText("${day % 31 + 1}", style = AppTheme.type.figureSmall) }
                }
            }
        }.moves()
        for (list in lists.filter { it.firstVisibleItemIndex > 0 }) assertEquals("it stops on a day", 0, list.firstVisibleItemScrollOffset)
        assertTrue(lists.any { it.firstVisibleItemIndex > 2 })
    }

    @Test fun `a throw goes a week at the most`() {
        assertEquals(700f, slotAfter(0f, 90_000f, 100f), 0f)
        assertEquals(300f, slotAfter(240f, 100f, 100f), 0f)
        assertEquals(200f, slotAfter(240f, 0f, 100f), 0f)
        assertEquals(-100f, slotAfter(200f, -1_700f, 100f), 0f)
    }
}
