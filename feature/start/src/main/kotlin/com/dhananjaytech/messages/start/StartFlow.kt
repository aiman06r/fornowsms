package com.dhananjaytech.messages.start

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.Curves
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.phone.TellWhenFull
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal const val PageCount = 3

/**
 * First start: three pages in a pager, then the real steps on the third page, then the small phone grows into the
 * inbox. [firstPage] and [saved] open it in the middle, for pictures and tests.
 */
@Composable
internal fun StartFlow(
    graph: AppGraph,
    env: StartEnvironment,
    done: () -> Unit,
    modifier: Modifier = Modifier,
    firstPage: Int = 0,
    saved: List<String>? = null,
) {
    val motion = AppTheme.motion
    val motionNow by rememberUpdatedState(motion)
    val scope = rememberCoroutineScope()
    val doneNow by rememberUpdatedState(done)
    val state = rememberSaveable(
        graph, env,
        saver = Saver<StartState, ArrayList<String>>(save = { ArrayList(it.save()) }, restore = { StartState(graph, env, scope, { doneNow() }, it) }),
    ) { StartState(graph, env, scope, { doneNow() }, saved) }

    // A rotation can restore the final step while the host is still saving the setting.
    LaunchedEffect(state) { if (state.leaving) state.complete() }

    // Each little show plays once, not again after a rotation.
    var introPlayed by rememberSaveable { mutableStateOf(firstPage != 0) }
    var seamPlayed by rememberSaveable { mutableStateOf(false) }
    val intro = rememberPocketsIntro(introPlayed)
    val seam = rememberSeam(seamPlayed)
    val mini = remember { MiniPose() }
    LaunchedEffect(Unit) { introPlayed = true }

    val pager = rememberPagerState(initialPage = if (saved?.firstOrNull().isNullOrEmpty()) firstPage else PageCount - 1) { PageCount }
    LaunchedEffect(pager.settledPage) { if (pager.settledPage == 1) seamPlayed = true }
    fun go(page: Int) {
        scope.launch {
            if (motionNow.full) pager.animateScrollToPage(page, animationSpec = motionNow.tween(AppMotion.Slow, easing = Curves.Morph))
            else pager.scrollToPage(page)
        }
    }

    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    val settings by graph.settings.settings.collectAsStateWithLifecycle()

    BackHandler(enabled = !state.leaving && (state.step != null || pager.currentPage > 0)) {
        if (!state.back()) go(pager.currentPage - 1)
    }
    if (LocalActivityResultRegistryOwner.current != null) SystemRequests(state, env.maker)

    // A full phone: the choice is not kept, the user is told once, and first start goes on.
    val toast = rememberToastState()
    TellWhenFull(state.writes, toast)
    // "Restore a backup" was tapped, a file was picked, or its restore failed: the sheet opens over the import step.
    LaunchedEffect(state.restore) { if (state.restore != null && state.restore != Restore.Running) sheet = SheetRestore }
    val onLook = state.step == null && pager.currentPage == PageCount - 1

    Page(
        modifier
            // Any touch ends a show that is still playing. The touch itself goes on to what is under it.
            .pointerInput(state, intro, seam) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (state.step == null) when (pager.settledPage) {
                        0 -> if (!intro.over) scope.launch { intro.skip() }
                        1 -> seam.hold()
                    }
                }
            },
    ) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            TopBar(
                pager = pager,
                // No arrow on a step that Android asked: there Back would look like "one question back".
                onBack = if (state.leaving || !state.hasBackArrow || (state.step == null && pager.currentPage == 0)) null
                else ({ if (!state.back()) go(pager.currentPage - 1) }),
                language = if (state.step == null && pager.currentPage == 0) languageName(settings.language.app) else null,
                onLanguage = { sheet = SheetLanguage },
                textSize = if (onLook) stringResource(DesignR.string.common_percent, (settings.look.textScale * 100).roundToInt()) else null,
                onTextSize = state::nextTextSize,
            )
            HorizontalPager(
                state = pager,
                modifier = Modifier.weight(1f),
                userScrollEnabled = state.step == null && !state.leaving,
                flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = motion.spring(Springs.Flick)),
                key = { it },
            ) { page ->
                when (page) {
                    0 -> PocketsPage(intro) { go(1) }
                    1 -> ComparePage(state, seam, active = pager.settledPage == 1, onSheet = { sheet = it }) { go(2) }
                    else -> LookPage(graph, state, mini, settings, env.maker, offset = { pager.offsetOf(2) })
                }
            }
        }
        StartSheets(graph, sheet, settings.language.app, state, onClose = { sheet = null })
        ToastHost(toast, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 132.dp))
    }
}

/** 0 when [page] is centred; -1 when it is one page to the right of the screen. */
internal fun PagerState.offsetOf(page: Int): Float = currentPage + currentPageOffsetFraction - page
