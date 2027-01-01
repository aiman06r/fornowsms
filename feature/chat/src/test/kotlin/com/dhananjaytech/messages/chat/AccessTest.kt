package com.dhananjaytech.messages.chat

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.dhananjaytech.messages.design.theme.DesignSpec
import org.junit.Assert.assertTrue
import com.dhananjaytech.messages.testing.assertSizes
import org.junit.Test

/** Everything that can be tapped is large enough and has words for TalkBack. */
class AccessTest : Stage() {
    private fun SemanticsNode.spoken(): Boolean =
        !config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty() || !config.getOrNull(SemanticsProperties.Text).isNullOrEmpty() ||
            !config.getOrNull(SemanticsProperties.EditableText).isNullOrEmpty() || config.contains(SemanticsProperties.EditableText)

    /** Nothing under 48 dp to tap, no text under 11 sp, and a word for every control. */
    private fun check(where: String, vararg small: String) {
        // A bubble of one line is a text, not a control: a tap on it only shows its time.
        rule.assertSizes(except = setOf("Show the time") + small)
        val silent = rule.onAllNodes(tappable).fetchSemanticsNodes().filterNot { it.spoken() }.map { it.touchBoundsInRoot }
        assertTrue("$where: no words at $silent", silent.isEmpty())
    }

    private fun page(id: String, wait: String, spec: DesignSpec = Light) {
        detail(id, spec = spec)
        await(wait)
        check(id)
    }

    private fun talk(id: String, wait: String, spec: DesignSpec = Light) {
        chat(id, spec = spec)
        await(wait)
        check(id)
    }

    @Test fun chatWithAPerson() = talk("t2", "Reach by 1")
    @Test fun chatWithAPersonBig() = talk("t2", "Reach by 1", Big)
    @Test fun chatWithACode() = talk("t1", "482 916")
    @Test fun chatWithABill() = talk("t4", "Tata Power")
    @Test fun chatWithAnOffer() = talk("t12", "FEAST60")
    @Test fun chatWithAScam() = talk("t10", "Likely a scam")
    @Test fun code() = page("m1", "Delete codes automatically")
    @Test fun payment() = page("m3", "Balance after this")
    @Test fun paymentBig() = page("m3", "Balance after this", Big)
    @Test fun bill() = page("m4", "Mark as paid")
    @Test fun parcel() = page("m6", "Mark as delivered")
    @Test fun train() = page("m7", "Copy PNR")
    @Test fun offer() = page("m12", "FEAST60")
    @Test fun film() = page("m16", "Seats")
    @Test fun scam() = page("m10", "Not a scam")

    @Test fun newMessage() {
        show { NewMessageScreen(graph(), freshNav, to = listOf("+91 90000 00002")) }
        await("Remove Rohan Kulkarni")
        check("new message")
    }

    @Test fun sheets() {
        detail("m3")
        await("Correct the details")
        tap("Correct the details")
        await("Save")
        check("correct the details")
    }

    private fun sheet(id: String, wait: String, vararg taps: String, then: String) {
        detail(id)
        await(wait)
        taps.forEach { tap(it) }
        await(then)
        check(then)
    }

    @Test fun moveSheet() = sheet("m3", "Balance after this", "Move", then = "Always for")
    @Test fun forwardSheet() = sheet("m3", "Balance after this", "More", "Forward", then = "Forward to")
    @Test fun reportSheet() = sheet("m10", "Not a scam", "Report", then = "Report to 1909")
    @Test fun menuOfAPage() = sheet("m3", "Balance after this", "More", then = "Archive chat")
    @Test fun attachSheet() {
        chat("t2")
        await("Reach by 1")
        tap("Attach")
        await("Schedule send")
        check("attach")
    }

    @Test fun later() {
        chat("t2")
        await("Remind me at")
        tap("Remind me at", part = true)
        await("Previous month")
        // The number fields of `TimeSteps` in :core:design: the drawn box is 48 dp, the field inside it 36 (REQUESTS.md).
        check("time sheet", "\"Hour\"", "\"Minute\"")
    }
}
