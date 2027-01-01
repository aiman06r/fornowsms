package com.dhananjaytech.messages.start

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppTextField
import com.dhananjaytech.messages.design.component.ColorDot
import com.dhananjaytech.messages.design.component.SegmentedSwitch
import com.dhananjaytech.messages.design.component.SimCard
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.simFill
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AccentSwatch
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.Argb
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.ThemeMode

/** A SIM as first start shows it: the user's own name and colour on top of what the phone reports. */
internal class SimView(val sim: Sim, val name: String, val colour: Argb)

private val Swatches = listOf(
    AccentSwatch.Violet to DesignR.string.common_colour_violet,
    AccentSwatch.Blue to DesignR.string.common_colour_blue,
    AccentSwatch.Teal to DesignR.string.common_colour_teal,
    AccentSwatch.Green to DesignR.string.common_colour_green,
    AccentSwatch.Amber to R.string.start_colour_amber,
    AccentSwatch.Rose to R.string.start_colour_rose,
    AccentSwatch.Graphite to R.string.start_colour_graphite,
)

private val Modes = listOf(
    ThemeMode.AUTO to DesignR.string.common_auto, ThemeMode.LIGHT to DesignR.string.common_mode_light,
    ThemeMode.DARK to DesignR.string.common_mode_dark, ThemeMode.BLACK to DesignR.string.common_mode_black,
)

/**
 * Colour, light or dark, and the SIM cards. Every tap is saved at once and the small phone above shows it.
 * A tap on a SIM card chooses it: only then the line with its name and colour stands below the cards.
 */
@Composable
internal fun LookControls(
    look: LookSettings,
    sims: List<SimView>,
    onAccent: (Argb) -> Unit,
    onMode: (ThemeMode) -> Unit,
    onSimName: (Sim, String) -> Unit,
    onSimColour: (SimView) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AppTheme.colors
    Column(modifier, Arrangement.spacedBy(12.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp)) {
            Swatches.forEach { (swatch, name) ->
                val argb = swatch.light.toArgb()
                ColorDot(
                    if (colors.isDark) swatch.dark else swatch.light,
                    selected = !look.wallpaperColours && look.accent == argb,
                    label = stringResource(name),
                    onClick = { onAccent(argb) },
                )
            }
        }
        // Auto is what a new phone has, so it must be one of the choices: after a tap on Dark there is a way back.
        SegmentedSwitch(
            Modes.map { stringResource(it.second) },
            selected = Modes.indexOfFirst { it.first == look.mode }.coerceAtLeast(0),
            onSelect = { onMode(Modes[it].first) },
            modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth(),
        )
        if (sims.isNotEmpty()) {
            // No card is chosen at first. A tap on one brings its name and colour under the cards.
            var chosen by rememberSaveable { mutableIntStateOf(-1) }
            Row(Modifier.padding(horizontal = 20.dp).fillMaxWidth().selectableGroup(), Arrangement.spacedBy(12.dp)) {
                sims.forEachIndexed { i, sim ->
                    key(sim.sim.id) {
                        SimCard(
                            sim.name, stringResource(DesignR.string.common_sim_slot, i + 1), simFill(Color(sim.colour)), i == chosen, { chosen = i },
                            if (sims.size == 1) Modifier.widthIn(max = 260.dp) else Modifier.weight(1f), height = 104.dp, editable = true,
                        )
                    }
                }
            }
            sims.getOrNull(chosen)?.let { sim ->
                key(sim.sim.id) { SimEditor(chosen + 1, sim, { onSimName(sim.sim, it) }, { onSimColour(sim) }, Modifier.padding(horizontal = 20.dp)) }
            }
        }
    }
}

/**
 * Name and colour of the chosen SIM, right under its card. The card above and the small phone show each letter as it
 * is typed. The dot gives the next colour.
 */
@Composable
private fun SimEditor(number: Int, sim: SimView, onName: (String) -> Unit, onColour: () -> Unit, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf(sim.name) }
    // A name changed elsewhere shows here, but never while the user types.
    LaunchedEffect(sim.name, focused) { if (!focused) name = sim.name }
    Row(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        AppTextField(
            name,
            {
                if (it.length <= StartState.SimNameLength) {
                    name = it
                    onName(it)
                }
            },
            hint = stringResource(R.string.start_sim_name, number),
            modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused },
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            actions = KeyboardActions(onDone = { focus.clearFocus() }),
        )
        ColorDot(simFill(Color(sim.colour)), false, stringResource(R.string.start_sim_colour, number), onColour, icon = LineIcons.Palette.ref)
    }
}
