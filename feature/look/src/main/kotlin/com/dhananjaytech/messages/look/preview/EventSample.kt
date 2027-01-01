package com.dhananjaytech.messages.look.preview

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.CodeTicket
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.SimStyle
import com.dhananjaytech.messages.design.component.StepLine
import com.dhananjaytech.messages.design.component.Tag
import com.dhananjaytech.messages.design.component.cardSurface
import com.dhananjaytech.messages.design.component.sky
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.model.defaultSimColour
import kotlinx.coroutines.delay

/** Things that happen seldom, so the user can see here how they look. [millis] is how long the mark takes. */
internal enum class PreviewEvent(@param:StringRes val label: Int, val millis: Int, /** It happens while the user writes. */ val editing: Boolean) {
    NEW_CODE(R.string.look_event_code, 200, false),
    SPLIT_SMS(R.string.look_event_split, 180, true),
    PARCEL_DELAY(R.string.look_event_delay, 160, false),
    OTHER_SIM(R.string.look_event_sim, 220, true),
}

/** One event on a page of the small phone: the state before, then the change with its short mark. A new [play] shows it again. */
@Composable
internal fun EventSample(event: PreviewEvent, options: PreviewOptions, play: Int) {
    val motion = AppTheme.motion
    val mark = remember(event) { Mark() }
    mark.shown = motion.marks(event.editing)
    mark.calm = !motion.lively
    LaunchedEffect(event, play) { mark.play(motion, event.millis) }
    Box(Modifier.fillMaxSize().background(AppTheme.colors.background).sky()) {
        when (event) {
            PreviewEvent.NEW_CODE -> NewCode(options, mark.changed)
            PreviewEvent.PARCEL_DELAY -> ParcelDelay(mark)
            PreviewEvent.SPLIT_SMS -> ChatSample(
                stringResource(R.string.look_s_aai), options, options.settings.look.chatWallpaper, Modifier.fillMaxSize(),
                draft = Draft(
                    stringResource(R.string.look_s_long) + if (mark.changed) " " + stringResource(R.string.look_s_longer) else "",
                    cost = stringResource(if (mark.changed) R.string.look_s_cost_two else R.string.look_s_cost_one),
                    costMark = if (mark.changed) Modifier.splitRule(mark, AppTheme.colors.accent) else Modifier,
                ),
            )
            PreviewEvent.OTHER_SIM -> {
                val sims = options.sims.takeIf { it.size > 1 } ?: List(2) { SimStyle(stringResource(DesignR.string.common_sim_slot, it + 1), Color(defaultSimColour(it))) }
                ChatSample(
                    stringResource(R.string.look_s_aai), options.copy(sims = sims), options.settings.look.chatWallpaper, Modifier.fillMaxSize(),
                    draft = Draft(if (mark.changed) stringResource(DesignR.string.common_on_my_way) else "", sim = sims[1], simMark = if (mark.changed) Modifier.simStroke(mark, sims[1].color) else Modifier),
                )
            }
        }
    }
}

/** A short mark beside something that changed. Read [of] and [alpha] only while drawing. */
@Stable
internal class Mark {
    private val go = Animatable(0f)

    /** The change itself has happened. */
    var changed by mutableStateOf(false)
        private set
    var shown = false
    var calm = false

    suspend fun play(motion: AppMotion, millis: Int) {
        go.snapTo(0f)
        if (motion.full) {
            changed = false
            delay(BEFORE)
        }
        changed = true
        go.animateTo(1f, motion.tween(if (calm) 100 else millis, easing = LinearEasing))
    }

    /** The size at 0, 30, 60 and 100% of the time. Calm has the last one from the start and only fades it in. */
    fun of(a: Float, b: Float, c: Float, d: Float): Float {
        val p = go.value
        return when {
            calm || p >= 1f -> d
            p < 0.3f -> a + (b - a) * p / 0.3f
            p < 0.6f -> b + (c - b) * (p - 0.3f) / 0.3f
            else -> c + (d - c) * (p - 0.6f) / 0.4f
        }
    }

    val alpha: Float get() = if (!shown) 0f else if (calm) go.value else 1f

    private companion object {
        /** So long the old state stands still first, in ms. */
        const val BEFORE = 700L
    }
}

/** Under "2 SMS": one line that breaks into two. */
private fun Modifier.splitRule(mark: Mark, color: Color) = drawBehind {
    val gap = mark.of(0f, 2f, 6f, 4f).dp.toPx()
    val part = (20.dp.toPx() - gap) / 2
    val start = if (layoutDirection == LayoutDirection.Rtl) 0f else size.width - 20.dp.toPx()
    val thick = 2.dp.toPx()
    for (x in floatArrayOf(start, start + part + gap)) drawRoundRect(color, Offset(x, size.height + thick), Size(part, thick), CornerRadius(thick), alpha = mark.alpha)
}

/** Along the foot of the SIM, towards Send. */
private fun Modifier.simStroke(mark: Mark, color: Color) = drawBehind {
    val long = mark.of(0f, 4f, 10f, 8f).dp.toPx()
    val thick = 2.dp.toPx()
    val x = if (layoutDirection == LayoutDirection.Rtl) size.width - long else 0f
    if (long > 0f) drawRoundRect(color, Offset(x, size.height + thick), Size(long, thick), CornerRadius(thick), alpha = mark.alpha)
}

@Composable
private fun NewCode(options: PreviewOptions, changed: Boolean) = Column(Modifier.fillMaxWidth().padding(horizontal = HomeEdge, vertical = 18.dp)) {
    CodeTicket(
        stringResource(R.string.look_s_code_for), options.listCode(if (changed) NewerCode else SampleCode), stringResource(R.string.look_s_code_meta), {},
        Modifier.padding(bottom = 12.dp), timeLeft = if (changed) 1f else 0.4f,
    )
    SampleRows(listOf(if (changed) Samples.Code.copy(fact = Fact.Code(NewerCode)) else Samples.Code, Samples.Spent), options) {}
}

private const val NewerCode = "705216"

@Composable
private fun ParcelDelay(mark: Mark) {
    val colors = AppTheme.colors
    val parcel = Samples.Parcel
    Column(Modifier.fillMaxWidth().padding(horizontal = HomeEdge, vertical = 18.dp).cardSurface().padding(16.dp), Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            parcel.icon?.let { IconTile(it, color = parcel.colour, size = 44.dp) }
            AppText(stringResource(parcel.name), Modifier.weight(1f), AppTheme.type.bodyStrong)
            Spacer(
                Modifier.size(9.dp, 12.dp).drawWithContent {
                    if (!mark.changed) return@drawWithContent
                    val high = mark.of(0f, 5f, 10f, 8f).dp.toPx()
                    val wide = 3.dp.toPx()
                    for (x in floatArrayOf(0f, size.width - wide)) drawRoundRect(colors.danger, Offset(x, (size.height - high) / 2), Size(wide, high), CornerRadius(wide / 2), alpha = mark.alpha)
                },
            )
            Tag(stringResource(if (mark.changed) DesignR.string.common_parcel_delayed else DesignR.string.common_today), if (mark.changed) colors.danger else parcel.colour)
        }
        StepLine(
            listOf(DesignR.string.common_parcel_ordered, DesignR.string.common_parcel_shipped, DesignR.string.common_parcel_out, DesignR.string.common_parcel_delivered).map { stringResource(it) }, 1, rider = parcel.icon,
        )
    }
}
