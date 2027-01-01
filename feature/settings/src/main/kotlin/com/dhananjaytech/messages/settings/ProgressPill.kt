package com.dhananjaytech.messages.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.PulseRing
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.HealthResult

/** A job as a pill as wide as its button. It fills only to the share that was reported. [total] 0 = not known. [counted] false = [phase] says the number itself. */
@Composable
internal fun ProgressPill(phase: String, done: Int, total: Int, modifier: Modifier = Modifier, counted: Boolean = true, onCancel: (() -> Unit)? = null) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val share = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
    val fill = remember { Animatable(share) }
    // A spring keeps its speed when the next report comes, so the fill does not stop at each one.
    LaunchedEffect(share, motion.level) { fill.animateTo(share, motion.spring(Springs.Card)) }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .drawBehind {
                drawRect(colors.track)
                val width = size.width * fill.value
                drawRect(colors.accent.copy(alpha = 0.3f), Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f, 0f), Size(width, size.height))
            }
            .heightIn(min = 44.dp)
            .padding(start = 20.dp, end = if (onCancel == null) 20.dp else 4.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        AppText(
            if (total > 0 && counted) stringResource(R.string.settings_progress, phase, count(done), count(total)) else phase,
            Modifier.weight(1f).padding(vertical = 8.dp).semantics { progressBarRangeInfo = if (total > 0) ProgressBarRangeInfo(share, 0f..1f) else ProgressBarRangeInfo.Indeterminate },
            AppTheme.type.button, colors.ink,
        )
        if (onCancel != null) RoundButton(LineIcons.Close, stringResource(DesignR.string.common_cancel), onCancel, filled = false)
    }
}

internal enum class JobPhase { READY, STARTING, RUNNING, DONE }

/**
 * A button that turns into its own progress and, after a success that the user started here, into a drawn tick for a
 * moment, with one ring round it. The four faces are equally wide, so they only fade over each other.
 */
@Composable
internal fun JobButton(
    text: String, phase: String, doneText: String, job: JobPhase, done: Int, total: Int,
    enabled: Boolean, onStart: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier,
) {
    val motion = AppTheme.motion
    AnimatedContent(
        job, modifier.fillMaxWidth(),
        transitionSpec = { fadeIn(motion.fade(120)) togetherWith fadeOut(motion.fade(120)) using null },
        label = "job",
    ) { face ->
        // The face that fades away does nothing any more.
        val start = { if (face == job) onStart() }
        val cancel = { if (face == job) onCancel() }
        when (face) {
            JobPhase.READY -> AppButton(text, start, Modifier.fillMaxWidth(), enabled = enabled)
            JobPhase.STARTING -> ProgressPill(stringResource(R.string.settings_starting), 0, 0, onCancel = cancel)
            JobPhase.RUNNING -> ProgressPill(phase, done, total, onCancel = cancel)
            JobPhase.DONE -> DonePill(doneText)
        }
    }
}

@Composable
private fun DonePill(text: String) {
    var ring by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { ring = 1 }
    Row(
        Modifier.fillMaxWidth().background(AppTheme.colors.accentSoft, CircleShape).heightIn(min = 44.dp).padding(horizontal = 16.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            PulseRing(ring, Modifier.size(34.dp), TileTint.Green)
            DrawnMark(HealthResult.OK, TileTint.Green, 26.dp)
        }
        AppText(text, style = AppTheme.type.button)
    }
}
