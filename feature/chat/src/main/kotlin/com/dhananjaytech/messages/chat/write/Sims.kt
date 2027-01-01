package com.dhananjaytech.messages.chat.write

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.Cue
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.SimStyle
import com.dhananjaytech.messages.design.component.SimTag
import com.dhananjaytech.messages.design.component.SolidTile
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.marked
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimId

internal val Sim.style: SimStyle get() = SimStyle(label ?: carrier, Color(colour), shortName)

/** The SIM of a message for a phone with two SIMs; nothing on a phone with one. A SIM that is gone has no tag either. */
internal fun List<Sim>.styleOf(id: SimId?): SimStyle? = if (size < 2 || id == null) null else firstOrNull { it.id == id }?.let(::look)

/** The style of [sim] with a mark of its own beside the other SIMs. */
internal fun List<Sim>.look(sim: Sim): SimStyle = map { it.style }.marked().getOrNull(indexOfFirst { it.id == sim.id }) ?: sim.style

/** Confirming a complete draft schedules it immediately, while the composer is behind the sheet. */
@Composable
internal fun scheduleTitle(sim: Sim?, passed: Boolean): String {
    val later = stringResource(if (passed) R.string.chat_time_passed else R.string.chat_send_later)
    return if (sim == null) later else stringResource(DesignR.string.common_pair, later, sim.style.name)
}

/** The SIM on the send row. One tap changes to the other SIM. [points] is a line towards Send: the answer leaves on another SIM. */
@Composable
internal fun SimChip(sim: Sim?, sims: List<Sim>, onClick: () -> Unit, modifier: Modifier = Modifier, short: Boolean = false, points: Cue? = null, /** One tap goes to the other SIM; else a list opens. */ swaps: Boolean = false) {
    val colors = AppTheme.colors
    val choose = stringResource(DesignR.string.common_sim)
    val spoken = if (sim == null) choose else stringResource(R.string.chat_sending_with, sim.style.name)
    Box(
        modifier.drawBehind {
            val length = points?.size(0f, 4f, 10f, 8f)?.dp?.toPx() ?: return@drawBehind
            if (sim == null || length <= 0f) return@drawBehind
            val rtl = layoutDirection == LayoutDirection.Rtl
            val from = if (rtl) -1.5.dp.toPx() else size.width + 1.5.dp.toPx()
            drawLine(Color(sim.colour), Offset(from, center.y), Offset(if (rtl) from - length else from + length, center.y), 3.dp.toPx(), StrokeCap.Round, alpha = points.alpha)
        }.smallTap(stringResource(R.string.chat_change_sim), press = 0.95f, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = spoken },
        Alignment.Center,
    ) {
        Row(
            Modifier.sizeIn(minHeight = 32.dp, minWidth = 36.dp).drawBehind {
                val line = 1.dp.toPx()
                drawRoundRect(colors.line, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(size.height / 2), Stroke(line))
            }.padding(horizontal = if (short) 8.dp else 10.dp),
            Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
        ) {
            if (sim == null) AppText(choose, style = AppTheme.type.section.capped(1.3f), color = colors.onAccentSoft, maxLines = 1) else SimTag(sims.look(sim), short = short)
            if (!short) AppIcon(if (swaps && sim != null) LineIcons.Swap else LineIcons.ChevronDown, size = 13.dp, tint = colors.inkSoft)
        }
    }
}

/** Asked when the user's rule is "ask each time". */
@Composable
internal fun SimSheet(sims: List<Sim>, onPick: (Sim) -> Unit, onDismiss: () -> Unit) {
    AppSheet(onDismiss, title = stringResource(R.string.chat_send_with)) { closer ->
        AppCard {
            sims.forEachIndexed { i, sim ->
                SettingRow(
                    sim.style.name, value = sim.number ?: sim.carrier.takeIf { it != sim.style.name } ?: stringResource(DesignR.string.common_sim_slot, sim.slot + 1).takeIf { sims.count { it.style.name == sim.style.name } > 1 }, divider = i > 0,
                    leading = { SolidTile(LineIcons.Sim.ref, color = Color(sim.colour)) }, onClick = { closer.act { onPick(sim) } },
                )
            }
        }
    }
}
