package com.dhananjaytech.messages.settings

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.AppTextField
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.MessageRow
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.text.rememberTimes
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.BlockKind
import com.dhananjaytech.messages.model.BlockRule
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.settings.SpamSettings
import com.dhananjaytech.messages.model.settings.SpamStrictness

private const val DAY = 86_400_000L

@Composable
internal fun BlockedPage(graph: AppGraph, back: () -> Unit, modifier: Modifier) {
    val page = rememberPageState(graph)
    val settings = graph.settingsNow()
    val rules by graph.spam.blockRules.collectAsStateWithLifecycle(emptyList())
    val since = remember(graph) { graph.clock.now() - DAY }
    val caught by remember(graph) { graph.spam.blockedSince(since) }.collectAsStateWithLifecycle(emptyList())
    var adding by remember { mutableStateOf<Boolean?>(null) } // true = to the allow list
    var fresh by remember { mutableStateOf<String?>(null) } // the block that was just saved: its gate closes once
    val times = rememberTimes(graph.clock, settings.language.use24Hour)
    val undo = stringResource(DesignR.string.common_undo)
    fun change(edit: (SpamSettings) -> SpamSettings) = page.change { it.copy(spam = edit(it.spam)) }

    @Composable
    fun RuleCard(allow: Boolean) {
        val listed = rules.filter { it.allow == allow }
        AppCard {
            LinkRow(
                (if (allow) LineIcons.ShieldCheck else LineIcons.ShieldAlert).ref, stringResource(if (allow) R.string.settings_allow_add else DesignR.string.common_block),
                { adding = allow }, listed.size.takeIf { it > 0 }?.toString(), if (allow) TileTint.Green else TileTint.Red, first = true,
            )
            listed.forEach { rule ->
                val removed = stringResource(R.string.settings_removed, rule.start ?: rule.value)
                key(rule.id) {
                    RuleRow(rule, rule.id == fresh, seen = adding == null, onShut = { fresh = null }) {
                        page.finish { graph.spam.delete(rule.id) }
                        page.toast.show(removed, undo) { page.finish { graph.spam.save(rule) } }
                    }
                }
            }
        }
    }

    SettingsPage(stringResource(R.string.settings_blocked), back, modifier, page.toast) {
        RuleCard(allow = false)
        RuleCard(allow = true)
        ChoiceCard(
            stringResource(R.string.settings_strictness), SpamStrictness.entries, settings.spam.strictness,
            { stringResource(it.title()) }, { pick -> change { it.copy(strictness = pick) } },
        )
        AppCard {
            SwitchRow(LineIcons.Alert.ref, stringResource(R.string.settings_scam_warnings), settings.spam.scamWarnings, { on -> change { it.copy(scamWarnings = on) } }, TileTint.Red, first = true)
            SwitchRow(
                LineIcons.Link.ref, stringResource(DesignR.string.common_warn_before_links), settings.screens.chat.linkPreviewWarning,
                { on -> page.change { it.copy(screens = it.screens.copy(chat = it.screens.chat.copy(linkPreviewWarning = on))) } }, TileTint.Orange,
            )
        }
        if (caught.isNotEmpty()) AppCard {
            com.dhananjaytech.messages.design.component.SectionBand(stringResource(R.string.settings_caught_today))
            caught.forEachIndexed { i, chat ->
                MessageRow(
                    chat.title, AnnotatedString(chat.last?.body.orEmpty()), chat.last?.let { times.time(it.at) }.orEmpty(),
                    leading = { IconTile(LineIcons.ShieldAlert.ref, color = TileTint.Grey, size = AppTheme.sizes.avatar) }, onClick = {}, divider = i > 0,
                    trailing = { SmallButton(stringResource(DesignR.string.common_not_spam), { page.finish { graph.conversations.apply(setOf(chat.id), ConversationAction.NOT_SPAM) } }) },
                )
            }
        }
    }

    adding?.let { allow ->
        AppSheet({ adding = null }, title = stringResource(if (allow) R.string.settings_allow_title else R.string.settings_block_title)) { closer ->
            RuleForm(rules.filter { it.allow == allow }) { kind, value ->
                val rule = BlockRule("rule-${graph.clock.now()}-${value.hashCode()}", kind, value, allow)
                if (!allow) fresh = rule.id
                page.finish { graph.spam.save(rule) }
                closer.close { }
            }
        }
    }
}

@Composable
internal fun RuleRow(rule: BlockRule, fresh: Boolean, seen: Boolean, onShut: () -> Unit, onRemove: () -> Unit) = SettingRow(
    rule.start ?: rule.value, divider = true, value = stringResource((if (rule.start != null) RuleKind.START else rule.kind.asRuleKind()).title),
    leading = {
        Box(if (rule.allow) Modifier else Modifier.gate(fresh, seen, onShut)) { RowTile(rule.kind.icon().ref, TileTint.Grey) }
    },
    trailing = { RoundButton(LineIcons.Close, stringResource(DesignR.string.common_remove_named, rule.start ?: rule.value), onRemove, filled = false) },
)

/**
 * A closed gate at the foot of the tile: this one does not get in. An allowed one has none. For a [fresh] block the two
 * halves meet once, as soon as the sheet over the page is gone ([seen]). Calm fades the closed gate in.
 */
@Composable
private fun Modifier.gate(fresh: Boolean, seen: Boolean, onShut: () -> Unit): Modifier {
    val motion = AppTheme.motion
    val color = AppTheme.colors.error
    val shut = remember { Animatable(if (fresh && motion.marks(editing = true)) 0f else 1f) }
    val done by rememberUpdatedState(onShut)
    LaunchedEffect(fresh, seen) {
        if (!fresh || !seen) return@LaunchedEffect
        shut.animateTo(1f, if (motion.lively) motion.tween(160, easing = LinearEasing) else motion.fade(100))
        done()
    }
    return drawBehind {
        val line = 3.dp.toPx()
        val y = size.height + 4.dp.toPx()
        val from = 3.dp.toPx()
        val half = if (motion.lively) gateGap(shut.value).dp.toPx() / 2 else 0f
        val alpha = if (motion.lively) 1f else shut.value
        if (half == 0f) {
            drawLine(color, Offset(from, y), Offset(size.width - from, y), line, StrokeCap.Round, alpha = alpha)
        } else {
            val end = size.width / 2 - half - line / 2
            drawLine(color, Offset(from, y), Offset(end, y), line, StrokeCap.Round)
            drawLine(color, Offset(size.width - from, y), Offset(size.width - end, y), line, StrokeCap.Round)
        }
    }
}

/** 16, 10, 3 and 0 dp at 0, 30, 60 and 100% of the time. */
internal fun gateGap(p: Float): Float = when {
    p < 0.3f -> 16f - 6f * p / 0.3f
    p < 0.6f -> 10f - 7f * (p - 0.3f) / 0.3f
    p < 1f -> 3f - 3f * (p - 0.6f) / 0.4f
    else -> 0f
}

/** What a user can block. [START] is stored as a pattern with a star at its end. */
internal enum class RuleKind(@param:StringRes val title: Int, val kind: BlockKind) {
    NUMBER(R.string.settings_kind_number, BlockKind.NUMBER),
    SENDER(DesignR.string.common_sender, BlockKind.SENDER_ID),
    WORD(R.string.settings_kind_word, BlockKind.WORD),
    START(R.string.settings_kind_start, BlockKind.PATTERN),
    /** Only shown for a rule that has one; nobody makes it here. */
    PATTERN(R.string.settings_kind_pattern, BlockKind.PATTERN),
}

private fun BlockKind.asRuleKind() = RuleKind.entries.last { it.kind == this }

/** "140" for the pattern "140*": the numbers that start with it. Null for every other rule. */
internal val BlockRule.start: String?
    get() = value.takeIf { kind == BlockKind.PATTERN && it.endsWith('*') }?.dropLast(1)?.takeIf { it.isNotEmpty() && it.all { c -> c.isDigit() || c == '+' } }

@Composable
internal fun RuleForm(existing: List<BlockRule>, onSave: (BlockKind, String) -> Unit) {
    var kind by remember { mutableStateOf(RuleKind.NUMBER) }
    var text by remember { mutableStateOf("") }
    // Spaces help to read a number and are not part of it.
    val value = if (kind == RuleKind.START) text.filter { it.isDigit() || it == '+' }.let { if (it.isEmpty()) it else "$it*" } else text.trim()
    val double = existing.any { it.kind == kind.kind && it.value.equals(value, ignoreCase = true) }
    val needed = when (kind) { RuleKind.NUMBER -> 3; RuleKind.START -> 2; else -> 0 }
    val ready = value.isNotEmpty() && !double && value.count(Char::isDigit) >= needed
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppCard { Choice(null, RuleKind.entries - RuleKind.PATTERN, kind, { stringResource(it.title) }, { kind = it }) }
        AppTextField(
            text, { text = it }, stringResource(if (kind == RuleKind.START) R.string.settings_start_hint else kind.title), error = double,
            keyboard = KeyboardOptions(
                capitalization = if (kind == RuleKind.SENDER) KeyboardCapitalization.Characters else KeyboardCapitalization.None,
                autoCorrectEnabled = false, keyboardType = if (needed > 0) KeyboardType.Phone else KeyboardType.Text, imeAction = ImeAction.Done,
            ),
            actions = KeyboardActions(onDone = { if (ready) onSave(kind.kind, value) }),
        )
        if (double) AppText(stringResource(R.string.settings_rule_double), Modifier.padding(horizontal = 6.dp), color = AppTheme.colors.error)
        AppButton(stringResource(DesignR.string.common_save), { onSave(kind.kind, value) }, Modifier.fillMaxWidth(), enabled = ready)
    }
}

private fun BlockKind.icon() = when (this) {
    BlockKind.NUMBER -> LineIcons.Phone
    BlockKind.SENDER_ID -> LineIcons.Work
    BlockKind.WORD -> LineIcons.File
    BlockKind.PATTERN -> LineIcons.Phone
}

private fun SpamStrictness.title() = when (this) {
    SpamStrictness.RELAXED -> R.string.settings_relaxed
    SpamStrictness.NORMAL -> R.string.settings_normal
    SpamStrictness.STRICT -> R.string.settings_strict
}
