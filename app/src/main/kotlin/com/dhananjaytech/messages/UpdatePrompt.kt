package com.dhananjaytech.messages

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.UndoKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The list is drawn and the user has begun, before Play is asked. */
internal const val UPDATE_WAIT = 2_000L

/** Tells on the Messages page about a newer version. [find] is called after the first frames; null = not from Google Play. */
@Composable
internal fun UpdatePrompt(find: () -> Updates?, graph: AppGraph) {
    val updates by produceState<Updates?>(null) { delay(UPDATE_WAIT); value = find() }
    updates?.let { Prompt(it, graph) }
}

@Composable
private fun Prompt(updates: Updates, graph: AppGraph) {
    val scope = rememberCoroutineScope()
    val ask = rememberLauncherForActivityResult(StartIntentSenderForResult()) { updates.answered(it.resultCode) }
    LifecycleResumeEffect(updates, graph) {
        val look = scope.launch {
            if (updates.due()) { graph.quiet().first { it }; updates.look() }
            // Play can take its time to answer, and the user goes on meanwhile.
            updates.step.first { it == UpdateStep.URGENT }
            graph.quiet().first { it }
            updates.update(ask)
        }
        onPauseOrDispose { look.cancel() }
    }
    val step by updates.step.collectAsStateWithLifecycle()
    if (step == UpdateStep.NONE || step == UpdateStep.URGENT) return
    val quiet by remember(graph) { graph.quiet() }.collectAsStateWithLifecycle(false)
    if (quiet) UpdateSheet(step, onLater = updates::later) { if (step == UpdateStep.READY) updates.restart() else updates.update(ask) }
}

@Composable
internal fun UpdateSheet(step: UpdateStep, onLater: () -> Unit, onUpdate: () -> Unit) {
    val ready = step == UpdateStep.READY
    var yes by remember { mutableStateOf(false) }
    AppSheet({ if (yes) onUpdate() else onLater() }, title = stringResource(if (ready) R.string.update_ready else R.string.update_there)) { closer ->
        AppButton(stringResource(if (ready) R.string.update_restart else R.string.update_now), { yes = true; closer.close {} }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        AppButton(stringResource(R.string.update_later), { closer.close {} }, Modifier.fillMaxWidth(), ButtonKind.Quiet)
    }
}

/** True while no message is on its way and no backup, restore or import runs: only then may the app ask, or restart. */
private fun AppGraph.quiet(): Flow<Boolean> = combine(
    undo.pending, backup.state, backup.openRestore, messages.isSending(),
) { undo, copy, restore, sending ->
    undo?.kind != UndoKind.SEND && copy.running == null && restore == null && !sending
}.distinctUntilChanged()
