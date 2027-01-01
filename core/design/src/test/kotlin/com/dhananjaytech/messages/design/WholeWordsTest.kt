package com.dhananjaytech.messages.design

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.WholeWords
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w392dp-h700dp-xhdpi")
class WholeWordsTest {
    @get:Rule val rule = createComposeRule()

    private fun layout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(text).fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!(results)
        return results.single()
    }

    /** The words of a parcel's steps on a narrow phone, and "Today" beside the day: none is cut or broken in the middle. */
    @Test fun longWordsShrinkBeforeTheyBreak() {
        val steps = listOf("டெலிவரிக்கு புறப்பட்டது", "ডেলিভারির জন্য বেরিয়েছে", "ഡെലിവറിക്ക് പുറപ്പെട്ടു", "డెలివరీకి బయలుదేరింది")
        var full = 0f
        rule.setContent {
            AppTheme(DesignSpec(mode = ThemeMode.Light)) {
                full = AppTheme.type.section.fontSize.value
                val ink = AppTheme.colors.ink
                Column {
                    steps.forEach { WholeWords(it, AppTheme.type.section, { ink }, Modifier.width(72.dp), maxLines = 2) }
                    WholeWords("இன்று", AppTheme.type.section, { ink }, Modifier.width(40.dp))
                    WholeWords("Out for delivery", AppTheme.type.section, { ink }, Modifier.width(72.dp), maxLines = 2)
                }
            }
        }
        (steps + "இன்று").forEach { text ->
            val layout = layout(text)
            assertFalse("$text is cut", layout.hasVisualOverflow || layout.isLineEllipsized(layout.lineCount - 1))
            for (line in 0 until layout.lineCount - 1) assertTrue("$text breaks inside a word", text[layout.getLineEnd(line) - 1].isWhitespace())
        }
        assertEquals("Latin letters keep their size", full, layout("Out for delivery").layoutInput.style.fontSize.value, 0f)
    }

    /** "Starred" beside "Bin": the smaller one does not lift the number under it. */
    @Test fun oneLineKeepsItsHeight() {
        val names = listOf("ஸ்டார் இட்டவை", "குப்பை")
        rule.setContent {
            AppTheme(DesignSpec(mode = ThemeMode.Light)) {
                val ink = AppTheme.colors.ink
                Column { names.forEach { WholeWords(it, AppTheme.type.section, { ink }, Modifier.width(78.dp)) } }
            }
        }
        val (small, whole) = names.map(::layout)
        assertFalse(small.isLineEllipsized(0))
        assertEquals(whole.size.height, small.size.height)
    }
}
