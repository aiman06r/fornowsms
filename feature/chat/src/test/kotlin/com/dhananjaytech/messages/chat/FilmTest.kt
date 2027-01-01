package com.dhananjaytech.messages.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.chat.common.Cue
import com.dhananjaytech.messages.chat.common.rememberCue
import com.dhananjaytech.messages.chat.detail.DetailModel
import com.dhananjaytech.messages.chat.detail.DetailState
import com.dhananjaytech.messages.chat.detail.DetailUi
import com.dhananjaytech.messages.chat.detail.OriginalCard
import com.dhananjaytech.messages.chat.detail.ParcelTop
import com.dhananjaytech.messages.chat.detail.TripTop
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.chat.text.rememberTimeText
import com.dhananjaytech.messages.chat.write.Composer
import com.dhananjaytech.messages.chat.write.ComposerBar
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.ChangeHighlights
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.Playfulness
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Why
import com.dhananjaytech.messages.intel.WhyCode
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.SimId
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The five small marks of docs/build/MOTION_IDEAS.md, part B, as film strips `film_*.png`: one row each for Calm,
 * Normal and Playful, time from left to right. Every name and number is invented.
 */
class FilmTest : Stage() {
    private val folder = "build/outputs/roborazzi"
    private val times = listOf(0, 64, 112, 160, 240, 700)

    private fun film(name: String, width: Int, height: Int, start: () -> Unit = {}, content: @Composable BoxScope.(go: Boolean) -> Unit) {
        var play by mutableStateOf(Playfulness.Calm)
        var go by mutableStateOf(false)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            key(play) {
                AppTheme(Moving.copy(playfulness = play)) {
                    Box(Modifier.size(width.dp, height.dp).testTag("stage").drawBehind { drawRect(Color(0xFFF8F4EE)) }) { content(go) }
                }
            }
        }
        val rows = Playfulness.entries.map { level ->
            go = false
            play = level
            repeat(8) { frame() }
            go = true
            start()
            var now = 0
            times.map { time ->
                while (now + 8 < time) {
                    frame()
                    now += 16
                }
                val file = File("$folder/film_frame.png")
                rule.onNodeWithTag("stage").captureRoboImage(file.path)
                BitmapFactory.decodeFile(file.path)
            }
        }
        File("$folder/film_frame.png").delete()
        val first = rows.first().first()
        val sheet = Bitmap.createBitmap((first.width + 8) * times.size, (first.height + 8) * rows.size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(0xFF8A8D9A.toInt()) }
        rows.forEachIndexed { y, frames -> frames.forEachIndexed { x, frame -> canvas.drawBitmap(frame, x * (first.width + 8f), y * (first.height + 8f), null) } }
        File("$folder/film_$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        rows.forEachIndexed { i, frames -> assertFalse("${Playfulness.entries[i]}: nothing moves", frames[1].sameAs(frames.last())) }
        assertTrue("the levels end differently", rows.map { it.last() }.zipWithNext().all { (a, b) -> a.sameAs(b) })
    }

    private fun frame() {
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
    }

    @Composable
    private fun BoxScope.Bar(go: Boolean, before: String, after: String, sim: Int) {
        val graph = remember { graph() }
        val composer = remember { Composer(before) }
        val sims by graph.sims.sims.collectAsState()
        LaunchedEffect(go) { if (go) composer.set(after) }
        ComposerBar(
            composer, sims, sims.first { it.id == SimId(sim) }, { graph.composer.cost(it, 0, 1) }, false, {}, {},
            Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp), onAttach = {}, cameOn = SimId(1),
        )
    }

    @Test fun splitSms() = film("split_sms", 340, 150) { go -> Bar(go, "a ".repeat(80).trim(), "a ".repeat(90).trim(), 1) }

    @Test fun replySim() = film("reply_sim", 340, 90) { go -> Bar(go, "", "On my way", 2) }

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Composable
    private fun Page(category: CategoryId, body: String, detail: Detail, why: Why, tint: Color, content: @Composable (DetailUi) -> Unit) {
        val graph = remember { graph() }
        val ui = remember {
            val chat = company("i1", "Sample", "VM-SAMPLE-S", category)
            val message = companyMessage("i-1", chat, body, detail, why = why)
            DetailUi(
                graph, DetailModel(graph, message.id), detailNav, DetailState(message, chat, null, null, null), now(graph.categories.categories).firstOrNull { it.id == category },
                graph.sims.sims.value, Proto, at(25, 12, 0), tint, context, { _, _ -> }, {}, {},
            )
        }
        CompositionLocalProvider(LocalTimeText provides rememberTimeText(graph)) { Column(Modifier.padding(12.dp), Arrangement.spacedBy(10.dp)) { content(ui) } }
    }

    @Test fun parcelDelayed() = film("parcel_delayed", 366, 340) { go ->
        val parcel = Detail.Parcel("Headphones", "Flipkart", null, Detail.Parcel.Stage.DELAYED, at(27, 9, 0), null)
        if (go) Page(CategoryId.ORDERS, "Your headphones are delayed.", parcel, Why(WhyCode.PARCEL, "delayed"), Color(0xFF9A5B13)) { ParcelTop(it, parcel) }
    }

    @Test fun overnightTrip() = film("overnight_trip", 366, 440) { go ->
        val trip = Detail.Trip(Detail.Trip.Mode.TRAIN, "11007", "Deccan Express", "Mumbai CSMT", "Thiruvananthapuram", at(30, 19, 10), at(31, 14, 0), listOf("B2 41"), "0000000456", "Confirmed")
        if (go) Page(CategoryId.TRAVEL, "PNR 0000000456", trip, Why(WhyCode.TICKET, "PNR"), Color(0xFF0B7A75)) { TripTop(it, trip) }
    }

    @Test fun whyBills() = film("why_bills", 366, 330, start = { rule.onNode(named("Why is this in", true) and tappable).performClick() }) {
        val bill = Detail.Bill("Tata Power", rupees(2_084), null, at(28, 0, 0), null, "electricity", false)
        Page(CategoryId.BILLS, "Your electricity bill of Rs 2,084 for Dec is due on 28-12-2026. Consumer no. XXXX3310.", bill, Why(WhyCode.BILL_DUE, "is due on 28-12-2026"), Color(0xFFB4530A)) { OriginalCard(it, false) }
    }

    @Test fun marksPlayOnlyWhenTheUserWantsThem() {
        val specs = listOf(
            Triple(DesignSpec(motion = MotionLevel.Off), true, false), Triple(DesignSpec(motion = MotionLevel.Reduced), true, false),
            Triple(Moving.copy(highlights = ChangeHighlights.None), true, false),
            Triple(Moving.copy(highlights = ChangeHighlights.WhileEditing), false, false), Triple(Moving.copy(highlights = ChangeHighlights.WhileEditing), true, true),
            Triple(Moving, false, true),
        )
        val cues = mutableMapOf<Int, Cue>()
        rule.mainClock.autoAdvance = false
        rule.setContent { specs.forEachIndexed { i, (spec, editing, _) -> AppTheme(spec) { cues[i] = rememberCue(true, 200, editing) } } }
        assertEquals(specs.size, cues.size)
        specs.forEachIndexed { i, (_, _, plays) -> assertEquals("$i at the start", if (plays) 0f else 8f, cues.getValue(i).size(0f, 4f, 10f, 8f), 0f) }
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()
        specs.indices.forEach { assertEquals("$it at the end", 8f, cues.getValue(it).size(0f, 4f, 10f, 8f), 0f) }
    }
}
