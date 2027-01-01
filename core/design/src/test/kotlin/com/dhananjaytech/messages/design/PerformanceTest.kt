@file:OptIn(InternalComposeTracingApi::class)

package com.dhananjaytech.messages.design

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.dhananjaytech.messages.design.sample.SampleInbox
import com.dhananjaytech.messages.design.theme.Accent
import com.dhananjaytech.messages.design.theme.AccentSwatch
import com.dhananjaytech.messages.design.theme.AppColors
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Counts what is composed, by name. Frame times need a phone; this proves that the phone has nothing to compose. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w392dp-h850dp-xhdpi")
class PerformanceTest {
    @get:Rule val rule = createComposeRule()

    private val composed = ArrayList<String>()
    private var spec by mutableStateOf(DesignSpec(mode = ThemeMode.Light))
    private val list = LazyListState()
    private lateinit var colors: AppColors

    @Before fun listen() = Composer.setTracer(
        object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) { composed += info }
            override fun traceEventEnd() = Unit
        },
    )

    @After fun quiet() = Composer.setTracer(null)

    private fun ours() = composed.filter { "messages.design.component" in it || "messages.design.glass" in it || "messages.design.sample" in it }

    private fun show() {
        rule.setContent { AppTheme(spec) { colors = AppTheme.colors; SampleInbox(list = list) } }
        rule.waitForIdle()
        assertTrue("the tracer hears nothing", ours().any { "MessageRow" in it })
        composed.clear()
    }

    @Test fun `a change of colour composes no row, tile or tab while it fades`() {
        show()
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/sample_inbox.png")
        rule.mainClock.autoAdvance = false
        spec = spec.copy(accent = Accent.Swatch(AccentSwatch.Rose))
        // The new look composes once. After that frame only drawing goes on.
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        assertTrue("the change has arrived", ours().any { "MessageRow" in it })
        composed.clear()
        val before = colors.accent
        repeat(20) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }
        assertEquals(emptyList<String>(), composed.filter { "messages.design" in it }.distinct())
        assertNotEquals("the colours did fade", before, colors.accent)
    }

    @Test fun `scrolling composes only the rows that come in`() {
        show()
        rule.runOnIdle { runBlocking { list.scrollTo(8) } }
        rule.waitForIdle()
        composed.clear()
        repeat(20) { rule.runOnIdle { runBlocking { list.scrollTo(1) } }; rule.waitForIdle() }
        val rows = ours().count { "MessageRow" in it }
        assertTrue("a move of 28 px brings one row at the most, composed $rows", rows <= 1)
        assertEquals("the dock has nothing to do", emptyList<String>(), ours().filter { ".glass." in it }.distinct())
        composed.clear()
        rule.waitForIdle()
        assertEquals("at rest nothing composes", emptyList<String>(), ours())
    }

    private suspend fun LazyListState.scrollTo(px: Int) {
        scroll { scrollBy(px.toFloat()) }
    }
}
