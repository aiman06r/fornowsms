package com.dhananjaytech.messages.look.common

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppSlider
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.AppTextField
import com.dhananjaytech.messages.design.component.ChoiceChip
import com.dhananjaytech.messages.design.component.ColorDot
import com.dhananjaytech.messages.design.component.HueTrack
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.FoldAway
import com.dhananjaytech.messages.design.theme.AccentSwatch
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.readableOn
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.model.Argb
import com.dhananjaytech.messages.model.argb
import kotlin.math.roundToInt

/** The seven accents of the design. */
internal val AccentColours: List<Argb> = AccentSwatch.entries.map { it.light.toArgb() }

/** For categories. White icons and dark text can both be read with them. */
internal val CategoryColours: List<Argb> =
    listOf(0xFF0E8F8E, 0xFFC2571A, 0xFFB0467F, 0xFF4F7EC4, 0xFF6E62D9, 0xFF147538, 0xFFB7791F, 0xFF8A5A2B).map(::argb)

/** A plain word for a colour, for TalkBack. */
@StringRes
internal fun colourName(colour: Argb): Int {
    val hsl = FloatArray(3).also { ColorUtils.colorToHSL(colour, it) }
    val (hue, strength, light) = hsl
    return when {
        light < 0.08f -> R.string.look_colour_black
        light > 0.95f -> R.string.look_colour_white
        strength < 0.22f -> R.string.look_colour_grey
        hue < 14f || hue >= 346f -> R.string.look_colour_red
        hue < 42f -> if (light < 0.40f) R.string.look_colour_brown else R.string.look_colour_orange
        hue < 68f -> R.string.look_colour_yellow
        hue < 160f -> DesignR.string.common_colour_green
        hue < 196f -> DesignR.string.common_colour_teal
        hue < 238f -> DesignR.string.common_colour_blue
        hue < 288f -> DesignR.string.common_colour_violet
        else -> R.string.look_colour_pink
    }
}

/** What a row of colours can do with the picked one. [from] is the middle of the tapped dot in the root. */
internal class ColourActions(
    val pick: (colour: Argb, from: Offset) -> Unit,
    /** While a slider of the colour picker moves. */
    val hold: (Argb) -> Unit,
    val release: () -> Unit,
)

/**
 * A row of colours, and a last dot that opens a picker for any colour. With [auto] there is also a chip for "no own
 * colour". [extra] adds dots in front.
 */
@Composable
internal fun ColourRow(
    colours: List<Argb>,
    value: Argb?,
    actions: ColourActions,
    modifier: Modifier = Modifier,
    auto: String? = null,
    onAuto: () -> Unit = {},
    autoSelected: Boolean = value == null,
    extra: (@Composable () -> Unit)? = null,
    /** How a picked colour really looks, when that is another shade. */
    shown: (Argb) -> Color = { Color(it) },
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val own = value != null && value !in colours && !autoSelected
    Column(modifier.fillMaxWidth()) {
        EvenFlow(Modifier.selectableGroup()) {
            if (auto != null) ChoiceChip(auto, autoSelected, { picking = false; onAuto() }, Modifier.padding(end = 6.dp))
            extra?.invoke()
            for (colour in colours) Dot(colour, shown(colour), !autoSelected && colour == value) { actions.pick(colour, it) }
            AnyColourDot(if (own) shown(value) else null, picking || own) { picking = !picking }
        }
        FoldAway(picking) { ColourPicker(value ?: colours.first(), actions, Modifier.padding(top = 6.dp)) }
    }
}

@Composable
private fun Dot(colour: Argb, shown: Color, selected: Boolean, onPick: (Offset) -> Unit) {
    val place = remember { Place() }
    ColorDot(shown, selected, stringResource(colourName(colour)), { onPick(place.middle) }, Modifier.middle(place))
}

/** Where something is on the screen, kept outside of the state: it is only read in a tap. */
internal class Place { var middle = Offset.Zero }

internal fun Modifier.middle(place: Place) = onGloballyPositioned { place.middle = it.boundsInRoot().center }

@Composable
private fun AnyColourDot(own: Color?, selected: Boolean, onClick: () -> Unit) {
    val colors = AppTheme.colors
    val label = stringResource(R.string.look_any_colour)
    Box(
        Modifier.smallTap(press = 0.86f, ink = false, onClick = onClick).size(44.dp)
            .semantics { contentDescription = label; this.selected = selected }
            .drawBehind {
                val r = 16.dp.toPx()
                drawCircle(Rainbow, r)
                drawCircle(own ?: colors.card, r - 4.dp.toPx())
                if (selected) drawCircle(colors.ink, r + 3.dp.toPx(), style = Stroke(2.dp.toPx()))
            },
        Alignment.Center,
    ) { AppIcon(LineIcons.Plus, size = 16.dp, tint = if (own == null) colors.ink else readableOn(own)) }
}

private val Rainbow = Brush.sweepGradient(
    listOf(0f, 60f, 120f, 180f, 240f, 300f, 360f).map { Color.hsl(it % 360f, 0.85f, 0.55f) },
)

/** Hue, strength and lightness, and the colour as a code. */
@Composable
internal fun ColourPicker(value: Argb, actions: ColourActions, modifier: Modifier = Modifier) {
    val start = remember { FloatArray(3).also { ColorUtils.colorToHSL(value, it) } }
    var hue by remember { mutableFloatStateOf(start[0]) }
    var strength by remember { mutableFloatStateOf(start[1]) }
    var light by remember { mutableFloatStateOf(start[2]) }
    var typed by remember { mutableStateOf(hex(value)) }
    var last by remember { mutableStateOf(value) }
    if (last != value) {
        // Picked somewhere else, such as a dot or Undo.
        last = value
        FloatArray(3).also { ColorUtils.colorToHSL(value, it) }.let { hue = it[0]; strength = it[1]; light = it[2] }
        typed = hex(value)
    }
    fun show() {
        val colour = Color.hsl(hue.coerceIn(0f, 360f), strength, light).toArgb()
        last = colour
        typed = hex(colour)
        actions.hold(colour)
    }
    val percent = { part: Float -> "${(part * 100).roundToInt()}%" }
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(2.dp)) {
        AppSlider(
            hue, { hue = it; show() }, stringResource(R.string.look_colour_hue), range = 0f..359f, track = HueTrack,
            valueText = stringResource(colourName(last)), onDone = actions.release,
        )
        AppSlider(
            strength, { strength = it; show() }, stringResource(R.string.look_colour_strength), valueText = percent(strength),
            track = Brush.horizontalGradient(listOf(Color.hsl(hue, 0f, light), Color.hsl(hue, 1f, light))), onDone = actions.release,
        )
        AppSlider(
            light, { light = it; show() }, stringResource(R.string.look_colour_light), range = 0.08f..0.92f, valueText = percent(light),
            track = Brush.horizontalGradient(listOf(Color.hsl(hue, strength, 0.08f), Color.hsl(hue, strength, 0.5f), Color.hsl(hue, strength, 0.92f))),
            onDone = actions.release,
        )
        AppTextField(
            typed,
            { text ->
                typed = text.take(7).uppercase()
                parseHex(typed)?.let { colour ->
                    last = colour
                    FloatArray(3).also { ColorUtils.colorToHSL(colour, it) }.let { hue = it[0]; strength = it[1]; light = it[2] }
                    actions.hold(colour)
                    actions.release()
                }
            },
            stringResource(R.string.look_colour_code), Modifier.fillMaxWidth().padding(top = 4.dp), AppTheme.type.bodyMedium,
            error = typed.length == 7 && parseHex(typed) == null,
            keyboard = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
            leading = { Box(Modifier.size(24.dp).drawBehind { drawCircle(Color(last)) }) },
        )
    }
}

internal fun hex(colour: Argb): String = "#%06X".format(colour and 0xFFFFFF)

/** "#0E8F8E" or "0E8F8E"; null for anything else. */
internal fun parseHex(text: String): Argb? =
    text.removePrefix("#").takeIf { it.length == 6 && it[0] != '+' && it[0] != '-' }?.toLongOrNull(16)?.let { argb(0xFF000000 or it) }

/** Says that a colour is hard to read, with a button that repairs it. */
@Composable
internal fun GuardStrip(visible: Boolean, onFix: () -> Unit, modifier: Modifier = Modifier) = FoldAway(visible, modifier) {
    val colors = AppTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .drawBehind { drawRoundRect(colors.warnSoft, cornerRadius = CornerRadius(14.dp.toPx())) }
            .padding(start = 12.dp, end = 4.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        AppIcon(LineIcons.Alert, size = 20.dp, tint = colors.warn)
        AppText(stringResource(R.string.look_hard_to_read), Modifier.weight(1f), AppTheme.type.value)
        SmallButton(stringResource(R.string.look_fix), onFix)
    }
}
