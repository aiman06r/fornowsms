package com.dhananjaytech.messages.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.SwipeAction
import com.dhananjaytech.messages.design.component.SwipeRow
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A row goes home at once when the finger lifts, however long it was held and whatever ends the touch. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w392dp-h850dp-xhdpi")
class SwipeRowTest {
    @get:Rule val rule = createComposeRule()

    private var read = 0
    private var archived = 0
    private var opened = 0
    private var enabled by mutableStateOf(true)
    private var label by mutableStateOf("Read")
    private val row get() = rule.onNodeWithTag("row")
    private fun x() = rule.onNodeWithTag("inside", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.x
    private fun frames(n: Int) = repeat(n) { rule.mainClock.advanceTimeByFrame(); rule.waitForIdle() }

    private fun show(kept: Boolean = true) {
        rule.setContent {
            AppTheme(DesignSpec(mode = ThemeMode.Light)) {
                SwipeRow(
                    SwipeAction(label, LineIcons.MailOpen, Color.Blue) { read++; label = "Unread" },
                    SwipeAction("Archive", LineIcons.Archive, Color.Green, removes = !kept) { archived++ }, Modifier.testTag("row"), enabled,
                ) { Box(Modifier.testTag("inside").fillMaxWidth().height(72.dp).clickable { opened++ }) }
            }
        }
        rule.mainClock.autoAdvance = false
    }

    /** Pulls the row aside and holds it there. */
    private fun pull(dp: Float) {
        row.performTouchInput { down(center) }
        repeat(10) { row.performTouchInput { moveBy(Offset(dp * density / 10, 0f)) }; frames(1) }
    }

    /** About a third of a second at 60 frames. */
    private fun home(what: String) {
        frames(20)
        assertEquals(what, 0f, x(), 0.5f)
    }

    @Test fun aHeldRowGoesHomeAfterItsAction() {
        show()
        pull(150f); frames(120)
        assertTrue("it stays under the finger", x() > 150f)
        row.performTouchInput { up() }
        frames(2)
        assertEquals(1, read)
        home("after mark read")
        pull(-150f); frames(120)
        row.performTouchInput { up() }
        frames(2)
        assertEquals(1, archived)
        home("after the other side")
    }

    /** A resting finger trembles: its last move and the lift arrive together, before any frame. */
    @Test fun aLastMoveWithTheLiftDoesNotLeaveItOpen() {
        show()
        pull(150f); frames(60)
        row.performTouchInput { moveBy(Offset(1f, 0f)); moveBy(Offset(-2f, 0f)); up() }
        frames(2)
        assertEquals(1, read)
        home("move and lift in one frame")
    }

    @Test fun aShortPullGoesHomeWithoutAnAction() {
        show()
        pull(50f); frames(60)
        row.performTouchInput { moveBy(Offset(2f, 0f)); up() }
        home("not far enough")
        assertEquals(0, read)
    }

    @Test fun aTouchThatIsTakenAwayGoesHomeWithoutAnAction() {
        show()
        pull(150f)
        row.performTouchInput { cancel() }
        home("cancelled")
        assertEquals(0, read)
        pull(150f)
        enabled = false
        home("switched off under the finger")
        assertEquals(0, read)
    }

    @Test fun theRowNeverShowsTheOtherSideOnItsWayHome() {
        show()
        pull(150f)
        row.performTouchInput { up() }
        repeat(40) { frames(1); assertTrue("passed zero: ${x()}", x() >= -0.5f) }
    }

    @Test fun aRowOnItsWayHomeCanBeTakenAgain() {
        show()
        pull(150f)
        row.performTouchInput { up() }
        frames(4)
        val at = x()
        assertTrue("still on its way: $at", at > 4f)
        row.performTouchInput { down(center) }
        frames(10)
        assertEquals("it waits under the finger", at, x(), 24f)
        row.performTouchInput { up() }
        home("taken and let go")
        assertEquals(1, read)
    }

    @Test fun aRowThatTheListKeepsComesBack() {
        show(kept = false)
        pull(-150f)
        row.performTouchInput { up() }
        frames(20)
        assertTrue("it slid away: ${x()}", x() < -700f)
        frames(80)
        assertEquals(0f, x(), 0.5f)
        assertEquals(1, archived)
    }

    /** The store may need longer than the slide: the row must not come back in between. */
    @Test fun aRemovedRowGoesOnAtOnceAndWaitsOutOfSight() {
        show(kept = false)
        pull(-150f)
        val held = x()
        row.performTouchInput { up() }
        frames(2)
        assertTrue("it goes on at once: $held ${x()}", x() < held - 8f)
        var last = x()
        repeat(9) { frames(1); assertTrue("never back: $last ${x()}", x() <= last); last = x() }
        repeat(50) { frames(1); assertTrue("out of sight at $it: ${x()}", x() < -700f) }
        assertEquals(1, archived)
    }

    @Test fun aQuickFingerThrowsTheRowAsFastAsItMoves() {
        show(kept = false)
        row.performTouchInput { down(center) }
        repeat(6) { row.performTouchInput { moveBy(Offset(-40f, 0f), 8) } }
        frames(1)
        val held = x()
        row.performTouchInput { up() }
        frames(2)
        // 5 px in a millisecond.
        assertTrue("it keeps the speed of the finger: ${held - x()}", held - x() in 60f..200f)
        frames(8)
        assertTrue("${x()}", x() < -700f)
        assertEquals(1, archived)
    }

    @Test fun aTouchOnALeavingRowDoesNotRunItsActionAgain() {
        show(kept = false)
        pull(-150f)
        row.performTouchInput { up() }
        frames(3)
        row.performTouchInput { down(center) }
        repeat(6) { row.performTouchInput { moveBy(Offset(60f, 0f)) }; frames(1) }
        row.performTouchInput { up() }
        frames(4)
        assertTrue("it still leaves: ${x()}", x() < -700f)
        assertEquals(1, archived)
        assertEquals(0, read)
    }

    @Test fun aLeavingRowOpensNothingUntilItComesBack() {
        show(kept = false)
        fun actions() = row.fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        // Not the unmerged tree: that one also has what is hidden from TalkBack.
        fun forTalkBack() = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().size
        assertEquals(2, actions().size)
        assertEquals(1, forTalkBack())
        pull(-150f)
        row.performTouchInput { up() }
        frames(2)
        assertTrue("a part is still on the screen: ${x()}", x() in -700f..-200f)
        row.performTouchInput { click(Offset(20f, centerY)) }
        frames(1)
        assertEquals("a tap", 0, opened)
        assertEquals("TalkBack", 0, forTalkBack() + actions().size)
        frames(100)
        assertEquals("the list has kept it", 0f, x(), 0.5f)
        row.performTouchInput { click(Offset(20f, centerY)) }
        frames(1)
        assertEquals(1, opened)
        assertEquals(2, actions().size)
        assertEquals(1, archived)
    }
}
