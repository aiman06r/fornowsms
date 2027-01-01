package com.dhananjaytech.messages.look.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.ToggleRow
import com.dhananjaytech.messages.design.motion.FoldAway
import com.dhananjaytech.messages.design.text.rememberTimes
import com.dhananjaytech.messages.design.theme.AccentSwatch
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.look.common.Choice
import com.dhananjaytech.messages.look.common.ColourActions
import com.dhananjaytech.messages.look.common.ColourRow
import com.dhananjaytech.messages.look.common.Editor
import com.dhananjaytech.messages.look.common.GuardStrip
import com.dhananjaytech.messages.look.common.Labelled
import com.dhananjaytech.messages.look.common.LabelledSlider
import com.dhananjaytech.messages.look.theme.darkRepairOf
import com.dhananjaytech.messages.model.Argb
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.MoneyColours
import java.time.LocalTime
import kotlin.math.roundToInt

private const val HalfHour = 30
private const val LastHalfHour = 24 * 60 - HalfHour
private const val NightFrom = 21 * 60
private const val NightTo = 7 * 60

internal fun LookSettings.hours(on: Boolean) = if (on) copy(nightFrom = NightFrom, nightTo = NightTo) else copy(nightFrom = null, nightTo = null)

/** Dark between two times, instead of when the phone gets dark. */
@Composable
internal fun NightHours(editor: Editor) {
    val look = editor.value.look
    val from = look.nightFrom
    val to = look.nightTo
    val on = from != null && to != null
    ToggleRow(stringResource(R.string.look_dark_hours), on, { yes -> editor.look { it.hours(yes) } }, divider = true)
    FoldAway(on) {
        val times = rememberTimes(editor.clock, editor.value.language.use24Hour)
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp), Arrangement.spacedBy(6.dp)) {
            @Composable
            fun time(label: Int, value: Int, normal: Int, set: LookSettings.(Int) -> LookSettings) = LabelledSlider(
                stringResource(label), value.toFloat(), 0f..LastHalfHour.toFloat(),
                { v -> editor.holdLook { it.set((v / HalfHour).roundToInt() * HalfHour) } }, editor::release,
                valueText = times.time(LocalTime.of(value / 60, value % 60)), steps = LastHalfHour / HalfHour - 1, normal = normal.toFloat(),
            )
            time(R.string.look_dark_from, from ?: 0, NightFrom) { copy(nightFrom = it) }
            time(R.string.look_dark_to, to ?: 0, NightTo) { copy(nightTo = it) }
        }
    }
}

/** The light partners of the seven accents. */
private val DarkColours: List<Argb> = AccentSwatch.entries.map { it.dark.toArgb() }

/** Another accent for the dark looks. */
@Composable
internal fun DarkAccent(editor: Editor) = Labelled(stringResource(R.string.look_dark_accent), below = true) { place ->
    ColourRow(
        DarkColours, editor.value.look.darkAccent,
        ColourActions({ c, _ -> editor.look { it.copy(darkAccent = c) } }, { c -> editor.holdLook { it.copy(darkAccent = c) } }, editor::release),
        place, auto = stringResource(DesignR.string.common_auto), onAuto = { editor.look { it.copy(darkAccent = null) } },
    )
    val look = editor.value.look
    val repaired = remember(look) { darkRepairOf(look) }
    GuardStrip(repaired != null, { editor.look { it.copy(darkAccent = repaired) } })
}

@Composable
internal fun MoneyColourChoice(value: MoneyColours, onPick: (MoneyColours) -> Unit) = Labelled(stringResource(R.string.look_money_colours), below = true) { place ->
    Choice(
        listOf(
            MoneyColours.RED_GREEN to stringResource(R.string.look_money_red_green), MoneyColours.ORANGE_BLUE to stringResource(R.string.look_money_orange_blue),
            MoneyColours.NONE to stringResource(R.string.look_money_none),
        ),
        value, onPick, place,
    )
}
