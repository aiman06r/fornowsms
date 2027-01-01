package com.dhananjaytech.messages.look.screen

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppTextField
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SimCard
import com.dhananjaytech.messages.design.component.ToggleRow
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.component.simFill
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.look.common.Choice
import com.dhananjaytech.messages.look.common.ColourActions
import com.dhananjaytech.messages.look.common.ColourRow
import com.dhananjaytech.messages.look.common.ControlCard
import com.dhananjaytech.messages.look.common.Editor
import com.dhananjaytech.messages.look.common.Labelled
import com.dhananjaytech.messages.look.common.SettingsPage
import com.dhananjaytech.messages.look.common.rememberEditor
import com.dhananjaytech.messages.look.preview.style
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimChoice
import com.dhananjaytech.messages.model.SimColours
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SimLook
import com.dhananjaytech.messages.model.SimRule
import com.dhananjaytech.messages.model.settings.AppSettings

@Composable
internal fun DualSimPage(graph: AppGraph, back: () -> Unit, modifier: Modifier) {
    val toast = rememberToastState()
    val editor = rememberEditor(graph, toast)
    val phone by graph.sims.sims.collectAsStateWithLifecycle()
    // The card follows the colour sliders before the colour is saved.
    val sims = phone.map { sim -> sim.copy(colour = editor.value.sims.looks[sim.id.value]?.colour ?: sim.colour) }
    var chosen by rememberSaveable { mutableIntStateOf(0) }
    val undo = stringResource(DesignR.string.common_undo)
    val resetDone = stringResource(R.string.look_reset_done)
    val before = editor.value
    SettingsPage(
        stringResource(DesignR.string.common_dual_sim), back, toast, modifier,
        actions = {
            if (before.simPart() != AppSettings().simPart()) RoundButton(LineIcons.Reset, stringResource(DesignR.string.common_reset), {
                editor.change({ toast.show(resetDone, undo) { editor.change { it.withSims(before) } } }) { it.withSims(AppSettings()) }
            })
        },
    ) {
        if (sims.isEmpty()) {
            EmptyState(stringResource(R.string.look_no_sim), LineIcons.Sim.ref)
            return@SettingsPage
        }
        val index = chosen.coerceIn(sims.indices)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp).selectableGroup(), Arrangement.spacedBy(12.dp)) {
            sims.forEachIndexed { i, sim ->
                key(sim.id) {
                    SimCard(
                        sim.style.name, stringResource(DesignR.string.common_sim_slot, sim.slot + 1), simFill(sim.style.color), i == index, { chosen = i },
                        if (sims.size == 1) Modifier.widthIn(max = 260.dp) else Modifier.weight(1f), editable = true,
                    )
                }
            }
        }
        key(sims[index].id) { SimEditor(sims[index], index, sims.size, editor) }
        if (sims.size > 1) {
            val fixed = sims.map { SimChoice(SimRule.FIXED, it.id) to it.style.name }
            val ask = SimChoice(SimRule.ASK) to stringResource(R.string.look_sim_ask)
            ControlCard(stringResource(R.string.look_reply_with)) {
                Choice(listOf(SimChoice(SimRule.SAME_SIM) to stringResource(DesignR.string.common_same_sim)) + fixed + ask, editor.value.sims.replyWith.known(sims, SimRule.SAME_SIM), { choice ->
                    editor.change { it.copy(sims = it.sims.copy(replyWith = choice)) }
                })
            }
            ControlCard(stringResource(R.string.look_new_with)) {
                Choice(fixed + ask, editor.value.sims.newMessagesWith.known(sims, SimRule.ASK).asNew(), { choice ->
                    editor.change { it.copy(sims = it.sims.copy(newMessagesWith = choice)) }
                })
            }
            AppCard {
                val screens = editor.value.screens
                ToggleRow(stringResource(R.string.look_sim_mark), screens.inbox.simMark && screens.chat.simOnBubble, { on ->
                    editor.screens { it.copy(inbox = it.inbox.copy(simMark = on), chat = it.chat.copy(simOnBubble = on)) }
                })
            }
        }
    }
}

/** A choice of a SIM that is no longer in the phone falls back to [rule]. */
internal fun SimChoice.known(sims: List<Sim>, rule: SimRule): SimChoice =
    if (this.rule == SimRule.FIXED && sims.none { it.id == simId }) SimChoice(rule) else this

/** What may stand in a phone number. The digits of other scripts become 0 to 9. */
internal fun String.asNumber(): String =
    mapNotNull { c -> c.digitToIntOrNull()?.digitToChar() ?: c.takeIf { it == '+' || it == ' ' } }.joinToString("").take(17)

/** For a new message SAME_SIM behaves like ASK. */
private fun SimChoice.asNew() = if (rule == SimRule.SAME_SIM) SimChoice(SimRule.ASK) else this

private fun AppSettings.simPart() = Triple(sims.copy(filter = AppSettings().sims.filter), screens.inbox.simMark, screens.chat.simOnBubble)

private fun AppSettings.withSims(from: AppSettings) = copy(
    sims = from.sims.copy(filter = sims.filter),
    screens = screens.copy(inbox = screens.inbox.copy(simMark = from.screens.inbox.simMark), chat = screens.chat.copy(simOnBubble = from.screens.chat.simOnBubble)),
)

/** Saves a name or colour; a SIM without either leaves the settings. */
internal fun AppSettings.simLook(id: SimId, edit: (SimLook) -> SimLook): AppSettings {
    val next = edit(sims.looks[id.value] ?: SimLook())
    return copy(sims = sims.copy(looks = if (next == SimLook()) sims.looks - id.value else sims.looks + (id.value to next)))
}

@Composable
private fun SimEditor(sim: Sim, index: Int, count: Int, editor: Editor) {
    val colors = AppTheme.colors
    val at = animateFloatAsState((index + 0.5f) / count, AppTheme.motion.spring(Springs.Indicator), label = "nub")
    val look = editor.value.sims.looks[sim.id.value]
    var name by remember(look?.label) { mutableStateOf(look?.label.orEmpty()) }
    var letters by remember(look?.shortName) { mutableStateOf(look?.shortName.orEmpty()) }
    var number by remember(look?.number) { mutableStateOf(look?.number.orEmpty()) }
    val saved = remember { sim.colour }
    ControlCard(
        null,
        Modifier.padding(top = 16.dp).drawBehind {
            // A small point towards the card that is edited.
            if (count < 2) return@drawBehind
            val x = size.width * (if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) 1f - at.value else at.value)
            val half = 9.dp.toPx()
            drawPath(Path().apply { moveTo(x - half, 1f); lineTo(x, -half); lineTo(x + half, 1f); close() }, colors.cardFill)
        },
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Field(DesignR.string.common_name, Modifier.weight(1f)) { place ->
                AppTextField(
                    name,
                    { text ->
                        name = text.take(14)
                        editor.change { it.simLook(sim.id) { look -> look.copy(label = name.trim().ifEmpty { null }) } }
                    },
                    sim.carrier, place, keyboard = KeyboardOptions(KeyboardCapitalization.Words),
                )
            }
            // The letters on the small SIM mark.
            if (count > 1) Field(R.string.look_sim_letter, Modifier.width(if (AppTheme.bigText) 108.dp else 72.dp)) { place ->
                AppTextField(
                    letters,
                    { text ->
                        letters = text.take(2)
                        editor.change { it.simLook(sim.id) { look -> look.copy(shortName = letters.trim().ifEmpty { null }) } }
                    },
                    name.ifEmpty { sim.carrier }.take(1).uppercase(), place, keyboard = KeyboardOptions(KeyboardCapitalization.Characters),
                )
            }
        }
        // Empty shows what Android knows; many SIMs do not tell their number.
        Field(R.string.look_sim_number) { place ->
            AppTextField(
                number,
                { text ->
                    number = text.asNumber()
                    editor.change { it.simLook(sim.id) { look -> look.copy(number = number.trim().ifEmpty { null }) } }
                },
                sim.number?.takeIf { number.isEmpty() }.orEmpty(), place, keyboard = KeyboardOptions(keyboardType = KeyboardType.Phone),
            )
        }
        val colours = remember { if (saved in SimColours) SimColours else listOf(saved) + SimColours }
        ColourRow(
            colours, editor.value.sims.looks[sim.id.value]?.colour ?: sim.colour,
            ColourActions(
                { c, _ -> editor.change { it.simLook(sim.id) { look -> look.copy(colour = c) } } },
                { c -> editor.hold { it.simLook(sim.id) { look -> look.copy(colour = c) } } }, editor::release,
            ),
        )
    }
}

/** A text field with its name above it, also for TalkBack. */
@Composable
private fun Field(@StringRes name: Int, modifier: Modifier = Modifier, field: @Composable (Modifier) -> Unit) {
    val spoken = stringResource(name)
    Labelled(spoken, modifier, below = true) { place -> field(place.semantics { contentDescription = spoken }) }
}
