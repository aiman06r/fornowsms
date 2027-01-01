package com.dhananjaytech.messages.testing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.TextUnit
import kotlin.math.roundToInt

/**
 * The one size test of review 3, report 08: no text under 11 sp and nothing to tap under 48 dp. Call it after
 * `setContent`, on every main page and with each sheet open:
 *
 *     @Test fun sizes() { rule.setContent { AppTheme(spec) { MoneyScreen(…) } }; rule.assertSizes() }
 *
 * It measures the control itself, not the room that Compose adds around a small one, because that room is lost where
 * two controls meet. Use `Modifier.smallTap` or `Modifier.reach` of :core:design to draw smaller than 48 dp.
 *
 * It sees what is composed, also below the edge of the screen. It cannot see text that the screen hides from TalkBack
 * with `clearAndSetSemantics`. [except] names what may be smaller; write the reason beside it.
 */
fun SemanticsNodeInteractionsProvider.assertSizes(except: Set<String> = emptySet()) {
    val problems = sizeProblems().filter { problem -> except.none { it in problem } }
    if (problems.isNotEmpty()) throw AssertionError("Too small:\n" + problems.joinToString("\n"))
}

/** One line for each text or control that is too small, such as `"Undo" reacts on 61 × 20 dp`. */
fun SemanticsNodeInteractionsProvider.sizeProblems(): List<String> {
    val roots = onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
    return roots.flatMap { root -> root.andBelow().flatMap { it.problems(root.size.width / root.layoutInfo.density.density) } }.distinct()
}

private const val LeastText = 11f
private const val Finger = 48f

private fun SemanticsNode.andBelow(): List<SemanticsNode> = listOf(this) + children.flatMap { it.andBelow() }

private fun SemanticsNode.problems(screen: Float): List<String> = listOfNotNull(textProblem(), touchProblem(screen))

private fun SemanticsNode.textProblem(): String? {
    val results = mutableListOf<TextLayoutResult>()
    config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
    val layout = results.firstOrNull()?.layoutInput ?: return null
    fun dp(size: TextUnit): Float? = if (size.isSp) with(layout.density) { size.toPx() / density } else null
    val sizes = listOfNotNull(dp(layout.style.fontSize)) + layout.text.spanStyles.mapNotNull { dp(it.item.fontSize) }
    val least = sizes.minOrNull() ?: return null
    return if (layout.text.text.isBlank() || least >= LeastText - 0.05f) null else "\"${layout.text.text.take(40)}\" is written in ${(least * 10).roundToInt() / 10f} sp"
}

private fun SemanticsNode.touchProblem(screen: Float): String? {
    if (SemanticsActions.OnClick !in config || SemanticsProperties.Disabled in config || size.width == 0 || size.height == 0) return null
    val density = layoutInfo.density.density
    val width = size.width / density
    val height = size.height / density
    // A field may be 44 high; Compose gives it the rest. On a very narrow phone tabs and days stand closer.
    val leastHeight = if (SemanticsActions.SetText in config) 44f else Finger
    val leastWidth = if (screen < 340f) 40f else Finger
    if (width >= leastWidth - 0.6f && height >= leastHeight - 0.6f) return null
    return "\"${name()}\" reacts on ${width.roundToInt()} × ${height.roundToInt()} dp"
}

private fun SemanticsNode.name(): String = andBelow().flatMap { node ->
    node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
        listOfNotNull(node.config.getOrNull(SemanticsActions.OnClick)?.label)
}.joinToString(" ").take(60).ifEmpty { "no name" }
