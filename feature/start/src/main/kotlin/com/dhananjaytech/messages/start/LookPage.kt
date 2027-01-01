package com.dhananjaytech.messages.start

import androidx.annotation.ArrayRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.SimStyle
import com.dhananjaytech.messages.design.component.marked
import com.dhananjaytech.messages.design.component.TextAction
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.withText
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.ConfettiBurst
import com.dhananjaytech.messages.design.motion.RollingText
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.model.settings.AppSettings
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

/**
 * Page 3 and everything after it. The small phone stays on top the whole time: first it shows the look the user
 * picks, then what each permission is for, then the real messages being sorted, and at the end it grows into the inbox.
 */
@Composable
internal fun LookPage(graph: AppGraph, state: StartState, mini: MiniPose, settings: AppSettings, maker: Maker, offset: () -> Float) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val scope = rememberCoroutineScope()
    val system by graph.system.state.collectAsStateWithLifecycle()
    val index by graph.system.index.collectAsStateWithLifecycle()
    val phoneSims by graph.sims.sims.collectAsStateWithLifecycle()
    val sims = phoneSims.map { sim ->
        val own = settings.sims.looks[sim.id.value]
        SimView(sim, own?.label ?: sim.label ?: sim.carrier, own?.colour ?: sim.colour)
    }
    // Two SIMs of one company get 1 and 2, as in the inbox.
    val tags = sims.map { SimStyle(it.name, Color(it.colour), settings.sims.looks[it.sim.id.value]?.shortName ?: it.sim.shortName) }.marked()

    val step = state.step
    val importing = step == Step.IMPORT
    val reading = index.phase == IndexPhase.FIRST_READ || index.phase == IndexPhase.REBUILDING
    // Right after the role is given the reading has not begun yet: wait a moment before saying it is over.
    var wasReading by remember { mutableStateOf(false) }
    var waited by remember { mutableStateOf(false) }
    if (importing && reading && !wasReading) SideEffect { wasReading = true }
    LaunchedEffect(importing) {
        if (importing) {
            delay(1500)
            waited = true
        }
    }
    // A restore writes the messages of a backup: the same count and the same pockets, with its own numbers.
    val backup by graph.backup.state.collectAsStateWithLifecycle()
    val restoring = importing && state.restore == Restore.Running
    val sorted = importing && !reading && !restoring && (wasReading || waited)
    // A phone with almost no SMS is most likely a new one: the last step then offers the backup.
    val chats by remember(graph) { graph.conversations.count(ConversationFilter()) }.collectAsStateWithLifecycle(-1)
    val offersRestore = sorted && system.isDefaultSmsApp && chats in 0 until FewChats
    // Before the role, the sample shows a name. After it, the truth: a number until contacts are allowed.
    val named = step == null || step == Step.RCS || step == Step.RESTRICTED || AppPermission.CONTACTS in system.granted
    val banner = when (step) {
        Step.NOTIFICATIONS -> MiniBanner(LineIcons.Bell, stringResource(if (named) R.string.start_banner_notify else DesignR.string.common_new_message))
        Step.BATTERY -> MiniBanner(LineIcons.Bolt, stringResource(R.string.start_banner_battery))
        else -> null
    }

    StartPage(
        stage = { scrolls ->
            Box(
                Modifier.fillMaxSize().padding(horizontal = 14.dp).drawBehind {
                    val glow = colors.accent.copy(alpha = if (colors.isBlack) 0.20f else 0.40f)
                    // A circle, not the box: it fades to nothing past the edges instead of ending at them.
                    val reach = size.maxDimension * 0.62f
                    drawCircle(Brush.radialGradient(listOf(glow, Color.Transparent), center, reach), reach, center)
                },
                Alignment.Center,
            ) {
                MiniPhone(
                    mini, tags, named, banner,
                    Modifier.padding(top = 6.dp).fillMaxHeight().widthIn(max = 360.dp).fillMaxWidth(),
                    leans = !scrolls && motion.full,
                    hidden = state.leaving,
                    textScale = settings.look.textScale,
                    layer = {
                        if (motion.full) {
                            // The phone comes in with the finger: it rises, grows and straightens as the page arrives.
                            val away = offset()
                            val share = abs(away).coerceIn(0f, 1f)
                            translationY = 20.dp.toPx() * share
                            scaleX = 1f - 0.06f * share
                            scaleY = scaleX
                            rotationX = 8f * share
                            rotationY = (away * 14f).coerceIn(-14f, 14f)
                        }
                    },
                    board = if (importing) ({ ImportBoard(graph, Modifier.fillMaxSize()) }) else null,
                )
                ConfettiBurst(trigger = sorted && wasReading, Modifier.size(120.dp))
            }
        },
        footer = {
            val first = when (step) {
                null -> if (system.isDefaultSmsApp) R.string.start_continue else DesignR.string.common_set_default_app
                Step.RCS -> if (state.opened) DesignR.string.common_set_default_app else R.string.start_rcs_open
                Step.RESTRICTED -> if (state.opened) DesignR.string.common_try_again else R.string.start_restricted_open
                Step.CONTACTS -> R.string.start_contacts_allow
                Step.NOTIFICATIONS -> DesignR.string.common_allow_notifications
                Step.BATTERY -> if (state.opened) DesignR.string.common_try_again else DesignR.string.common_open_settings
                Step.IMPORT -> R.string.start_open_inbox
            }
            val second = when (step) {
                null, Step.RESTRICTED -> DesignR.string.common_not_now
                Step.RCS -> if (state.opened) R.string.start_rcs_open else R.string.start_continue
                Step.IMPORT -> if (offersRestore) DesignR.string.common_restore_a_backup else null
                else -> R.string.start_skip
            }
            AppButton(stringResource(first), state::primary, Modifier.fillMaxWidth())
            if (second != null) TextAction(stringResource(second), state::secondary, Modifier.fillMaxWidth().height(48.dp.withText(1.3f)), style = AppTheme.type.bodyStrong.capped(1.3f))
        },
        // On a short screen the phone gives way, so the SIM cards look out above the button.
        minStage = if (shortScreen()) 190.dp else 230.dp,
    ) {
        AnimatedContent(
            targetState = step,
            transitionSpec = {
                fadeIn(motion.fade()) togetherWith fadeOut(motion.fade(90)) using SizeTransform(clip = false) { _, _ -> motion.spring<IntSize>(Springs.Settle) }
            },
            label = "step",
        ) { shown ->
            Column(Modifier.fillMaxWidth()) {
                PageTitle(
                    stringResource(
                        when (shown) {
                            null -> R.string.start_title_look
                            Step.RCS -> R.string.start_rcs_title
                            Step.RESTRICTED -> R.string.start_restricted_title
                            Step.CONTACTS -> R.string.start_contacts_title
                            Step.NOTIFICATIONS -> R.string.start_notify_title
                            Step.BATTERY -> R.string.start_battery_title
                            Step.IMPORT -> when {
                                restoring -> R.string.start_restoring_title
                                sorted -> R.string.start_import_done
                                else -> DesignR.string.common_sorting_your_sms
                            }
                        },
                    ),
                )
                when (shown) {
                    null -> LookControls(
                        settings.look, sims,
                        onAccent = {
                            state.pickAccent(it)
                            scope.launch { mini.nudge(motion) }
                        },
                        onMode = {
                            state.pickMode(it)
                            scope.launch { mini.nudge(motion) }
                        },
                        onSimName = state::renameSim,
                        onSimColour = { state.nextSimColour(it.sim, it.colour) },
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                    Step.RCS -> {
                        Steps(R.array.start_rcs_steps)
                        Words(stringResource(R.string.start_rcs_text))
                    }
                    Step.RESTRICTED -> Steps(R.array.start_restricted_steps)
                    // What to change on the page that opens, in the words of this phone's maker.
                    Step.BATTERY -> Steps(maker.steps)
                    Step.IMPORT -> {
                        val restored = backup.running?.takeIf { restoring && it.restoring }
                        if (restored != null) ImportCount(IndexState(IndexPhase.FIRST_READ, restored.done, restored.total))
                        else if (reading) ImportCount(index)
                        val result by graph.backup.lastResult.collectAsStateWithLifecycle()
                        if (!restoring && (result?.incompletePictures ?: 0) > 0) Words(stringResource(R.string.start_restore_incomplete))
                    }
                    else -> Unit
                }
            }
        }
    }
}

/** With fewer chats than this the last step offers "Restore a backup". */
private const val FewChats = 10

/** Stands in the count text where the large number goes. */
private const val Large = "\u0001"

@Composable
private fun Words(text: String, modifier: Modifier = Modifier.padding(bottom = 10.dp)) =
    AppText(text, modifier.padding(horizontal = 24.dp), style = AppTheme.type.bubble)

@Composable
private fun Steps(@ArrayRes lines: Int) {
    val app = stringResource(DesignR.string.app_name)
    NumberedSteps(stringArrayResource(lines).map { it.format(app) }, Modifier.padding(horizontal = 24.dp).padding(bottom = 10.dp))
}

/** The count that rises while the old messages are read. The user never has to wait for it. */
@Composable
private fun ImportCount(index: IndexState) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val format = remember { countFormat() }
    val done = format.format(index.done)
    val total = format.format(index.total)
    // One text with both numbers, so each language can put them in its own order; the first one is drawn large and rolls.
    val around = stringResource(R.string.start_import_count, Large, total).split(Large)
    val spoken = stringResource(R.string.start_import_spoken, done, total)
    val share = if (index.total > 0) (index.done.toFloat() / index.total).coerceIn(0f, 1f) else 0f
    val bar by animateFloatAsState(share, motion.spring(Springs.Settle), label = "read")
    Column(
        Modifier.padding(horizontal = 24.dp).padding(bottom = 12.dp).fillMaxWidth().clearAndSetSemantics {
            contentDescription = spoken
            progressBarRangeInfo = ProgressBarRangeInfo(share, 0f..1f)
        },
        Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            val small: @Composable (String) -> Unit = { words ->
                if (index.total > 0 && words.isNotBlank()) {
                    AppText(words.trim(), Modifier.padding(bottom = 5.dp), style = AppTheme.type.bodyStrong.capped(1.3f), color = colors.inkSoft, maxLines = 1)
                }
            }
            small(around.first())
            RollingText(done, index.done.toDouble(), style = AppTheme.type.hero.capped(1.2f))
            small(around.getOrElse(1) { "" })
        }
        Box(
            Modifier.fillMaxWidth().height(6.dp).drawBehind {
                val r = CornerRadius(size.height / 2f)
                drawRoundRect(colors.track, cornerRadius = r)
                val w = size.width * bar
                val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - w else 0f
                if (w > 0f) drawRoundRect(colors.accent, Offset(x, 0f), Size(w, size.height), r)
            },
        )
    }
}

/**
 * The six pockets with the real number in each. Each time a number grows, a slip drops in and the pocket catches it;
 * while numbers rise fast, one slip follows the other.
 */
@Composable
private fun ImportBoard(graph: AppGraph, modifier: Modifier = Modifier) {
    val motion = AppTheme.motion
    val format = remember { countFormat() }
    val physics = remember { PocketPhysics(ImportPockets.size, settled = true) }
    // Messages, as the large number above counts them.
    val counts by remember(graph) { graph.categories.messageCounts() }.collectAsStateWithLifecycle(emptyMap())
    val latest by rememberUpdatedState(counts)
    LaunchedEffect(physics, motion.level) {
        ImportPockets.forEachIndexed { pocket, (category, _) ->
            launch {
                var last = -1
                snapshotFlow { latest[category] ?: 0 }.conflate().collect { now ->
                    val grew = last in 0 until now
                    last = now
                    if (grew) physics.catch(pocket, motion)
                }
            }
        }
    }
    PocketBoard(ImportPockets.map { it.second }, ImportPockets.map { (category, _) -> format.format(counts[category] ?: 0) }, physics, modifier)
}
