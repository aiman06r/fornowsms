package com.dhananjaytech.messages.look.preview

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.settings.ChatWallpaper

internal enum class SampleStage(@param:StringRes val label: Int) { INBOX(R.string.look_stage_inbox), CHAT(R.string.look_stage_chat), CODE(DesignR.string.common_code) }

/** Which sample the preview shows. Controls can bring their own sample; the one from before comes back after them. */
@Stable
internal class StageState(stage: MutableState<SampleStage>, opened: MutableIntState, before: MutableState<SampleStage?>) {
    var stage by stage
        private set

    /** The place of the opened message in the samples, or -1. */
    var opened by opened
    private var before by before

    /** The user's own choice stays. */
    fun pick(next: SampleStage) {
        opened = -1
        before = null
        stage = next
    }

    /** [wanted] by the controls that are open now; null = they have none of their own. */
    fun controls(wanted: SampleStage?) {
        if (wanted == null) {
            val back = before ?: return
            pick(back)
        } else {
            if (before == null) before = stage
            show(wanted)
        }
    }

    fun show(next: SampleStage) {
        if (stage != next) opened = -1
        stage = next
    }
}

@Composable
internal fun rememberStageState(first: SampleStage?): StageState {
    val stage = rememberSaveable { mutableStateOf(first ?: SampleStage.INBOX) }
    val opened = rememberSaveable { mutableIntStateOf(-1) }
    val before = rememberSaveable { mutableStateOf(if (first == null) null else SampleStage.INBOX) }
    return remember { StageState(stage, opened, before) }
}

/** The live preview of the whole app: a list, a chat and a code. A tapped message opens inside it. A new [send] sends one in the chat. */
@Composable
internal fun LookPreview(
    spec: DesignSpec, paint: PreviewPaint, wallpaper: ChatWallpaper, categories: List<Category>, options: PreviewOptions, now: StageState,
    modifier: Modifier = Modifier, switch: Boolean = true, send: Int = 0, compact: Boolean = false, onExpand: () -> Unit = {},
) {
    val stage = now.stage
    val opened = now.opened
    val sample = Samples.inbox.getOrNull(opened).takeUnless { compact }
    val open = { it: Sample ->
        if (compact) onExpand()
        now.opened = Samples.inbox.indexOf(it)
    }
    LaunchedEffect(send) {
        if (send > 0) {
            now.opened = -1
            now.show(SampleStage.CHAT)
        }
    }
    CloseSampleOnBack(sample != null) { now.opened = -1 }
    val places = rememberSaveableStateHolder()
    Column(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        PreviewFrame(spec, paint, Modifier.weight(1f).fillMaxWidth()) {
            Arrive(stage to opened, Modifier.fillMaxSize()) {
                places.SaveableStateProvider("$stage$opened$compact") {
                    when {
                        sample != null -> OpenedSample(sample, options, wallpaper, { now.opened = -1 }, Modifier.fillMaxSize())
                        stage == SampleStage.INBOX -> InboxSample(categories, options, open, Modifier.fillMaxSize(), compact)
                        stage == SampleStage.CHAT -> ChatSample(stringResource(R.string.look_s_aai), options, wallpaper, Modifier.fillMaxSize(), send = send, compact = compact)
                        else -> CodeSample(options, open, Modifier.fillMaxSize())
                    }
                }
            }
        }
        if (switch) StageSwitch(stage, now::pick)
    }
}

/** Dark, so it reads as part of the page and not of the app in the preview. */
@Composable
private fun StageSwitch(stage: SampleStage, onPick: (SampleStage) -> Unit) {
    val colors = AppTheme.colors
    val haptics = AppTheme.haptics
    val place = animateFloatAsState(stage.ordinal.toFloat(), AppTheme.motion.spring(Springs.Indicator), label = "stage")
    Row(
        Modifier.widthIn(max = if (AppTheme.bigText) 420.dp else 276.dp).fillMaxWidth().selectableGroup().drawBehind {
            val wide = size.width / SampleStage.entries.size
            val at = if (layoutDirection == LayoutDirection.Rtl) SampleStage.entries.size - 1 - place.value else place.value
            val high = size.height - 8.dp.toPx()
            drawRoundRect(colors.ink, Offset(at * wide, 4.dp.toPx()), Size(wide, high), CornerRadius(high / 2))
        },
    ) {
        for (one in SampleStage.entries) {
            val on = one == stage
            val ink = animateColorAsState(if (on) colors.background else colors.inkSoft, AppTheme.motion.fade(140), label = "ink")
            Box(
                Modifier.weight(1f).tap(role = Role.Tab, haptic = false, ink = false) { if (!on) haptics.tick(); onPick(one) }
                    .semantics { selected = on }.heightIn(min = 48.dp).padding(horizontal = 6.dp),
                Alignment.Center,
            ) { AppText(stringResource(one.label), style = AppTheme.type.label, color = ink.value, maxLines = 1) }
        }
    }
}
