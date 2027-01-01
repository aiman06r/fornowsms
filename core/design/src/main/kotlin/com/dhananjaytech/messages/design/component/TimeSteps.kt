package com.dhananjaytech.messages.design.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.text.textLocale
import com.dhananjaytech.messages.design.text.uses24Hour
import com.dhananjaytech.messages.design.theme.AppTheme
import java.text.DateFormatSymbols
import java.time.LocalTime

/**
 * Hour and minute: a step up or down, or type the number. The minute steps by five, so an odd minute is typed.
 * A 12-hour clock also has AM and PM. [use24Hour] null follows the phone.
 */
@Composable
fun TimeSteps(time: LocalTime, onChange: (LocalTime) -> Unit, modifier: Modifier = Modifier, use24Hour: Boolean? = null) =
    MarkedTimeSteps(time, onChange, modifier, use24Hour) { 0f }

/** The time with a line of [mark] dp under the hour. */
@Composable
internal fun MarkedTimeSteps(time: LocalTime, onChange: (LocalTime) -> Unit, modifier: Modifier, use24Hour: Boolean?, mark: () -> Float) {
    val full = uses24Hour(use24Hour)
    val pm = time.hour >= 12
    val clock: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Step(
                if (full) time.hour.twoDigits() else ((time.hour + 11) % 12 + 1).toString(), stringResource(R.string.design_hour), if (full) 0..23 else 1..12, mark,
                { onChange(time.withHour(if (full) it else it % 12 + if (pm) 12 else 0)) },
            ) { onChange(time.plusHours(it.toLong())) }
            AppText(":", Modifier.padding(horizontal = 6.dp), AppTheme.type.figure.capped(1.4f))
            Step(time.minute.twoDigits(), stringResource(R.string.design_minute), 0..59, { 0f }, { onChange(time.withMinute(it)) }) { onChange(time.withMinute(nextMinute(time.minute, it))) }
        }
    }
    if (full) {
        Row(modifier.fillMaxWidth(), Arrangement.Center) { clock() }
        return
    }
    val locale = textLocale()
    val names = remember(locale) { DateFormatSymbols.getInstance(locale).amPmStrings.map { it.uppercase(locale) } }
    val halves: @Composable (Modifier) -> Unit = { place ->
        SegmentedSwitch(names, if (pm) 1 else 0, { if ((it == 1) != pm) onChange(time.plusHours(12)) }, place)
    }
    if (AppTheme.bigText) {
        Column(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) { clock(); halves(Modifier.fillMaxWidth()) }
    } else {
        Row(modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) { clock(); halves(Modifier.weight(1f)) }
    }
}

private fun Int.twoDigits() = toString().padStart(2, '0')

/** To the next five minutes, not from 9:41 to 9:46. The hour stays. */
internal fun nextMinute(minute: Int, step: Int): Int = ((if (step > 0) minute / 5 + 1 else (minute + 4) / 5 - 1) * 5 + 60) % 60

/** The number after a key press: the last two digits when they make a valid number, else the last one. Null: nothing valid yet. */
internal fun typedNumber(text: String, range: IntRange): Int? {
    val digits = text.filter { it.isDigit() }
    return digits.takeLast(2).toIntOrNull()?.takeIf { it in range } ?: digits.takeLast(1).toIntOrNull()?.takeIf { it in range }
}

@Composable
private fun Step(value: String, label: String, range: IntRange, mark: () -> Float, onType: (Int) -> Unit, onStep: (Int) -> Unit) {
    val colors = AppTheme.colors
    val focus = LocalFocusManager.current
    var empty by remember(value) { mutableStateOf(false) }
    val shown = if (empty) "" else value
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        StepButton(LineIcons.ChevronUp, stringResource(R.string.design_step_up, label)) { onStep(1) }
        BasicTextField(
            // The cursor stays at the end: a new digit pushes the old ones out to the left.
            TextFieldValue(shown, TextRange(shown.length)),
            { next ->
                if (next.text != shown) {
                    empty = next.text.isEmpty()
                    typedNumber(next.text, range)?.let(onType)
                }
            },
            Modifier.width(64.dp).semantics { contentDescription = label; liveRegion = LiveRegionMode.Polite }
                .drawBehind { drawRoundRect(colors.track, cornerRadius = CornerRadius(12.dp.toPx())) }
                .cueLine(mark, 5.dp) { colors.accent }
                .heightIn(min = Finger).padding(vertical = 6.dp),
            textStyle = AppTheme.type.figure.capped(1.4f).copy(color = colors.ink, textAlign = TextAlign.Center),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            singleLine = true,
            cursorBrush = SolidColor(colors.accent),
            decorationBox = { field -> Box(contentAlignment = Alignment.Center) { field() } },
        )
        StepButton(LineIcons.ChevronDown, stringResource(R.string.design_step_down, label)) { onStep(-1) }
    }
}

@Composable
private fun StepButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val colors = AppTheme.colors
    Box(Modifier.size(64.dp, Finger).clip(CircleShape).tap(press = 0.92f, onClick = onClick).semantics { contentDescription = label }, Alignment.Center) {
        AppIcon(icon, { colors.inkSoft }, size = 20.dp)
    }
}
