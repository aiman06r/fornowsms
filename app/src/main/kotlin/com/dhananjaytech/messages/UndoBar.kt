package com.dhananjaytech.messages

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.UndoKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One undo bar for every screen: it shows whatever `graph.undo.pending` holds, for as long as the undo is possible. */
@Composable
fun UndoBar(graph: AppGraph, modifier: Modifier = Modifier) {
    val pending by graph.undo.pending.collectAsStateWithLifecycle()
    val toast = rememberToastState()
    val scope = rememberCoroutineScope()
    val resources = LocalContext.current.resources
    LaunchedEffect(pending?.id) {
        // A screen that draws its own Undo (the "Paid" stamp) keeps this bar away.
        val undo = pending?.takeUnless { it.shownByScreen } ?: return@LaunchedEffect toast.hide()
        val left = (undo.expiresAt - graph.clock.now()).coerceIn(1_000, 10_000)
        val text = when (undo.kind) {
            UndoKind.ARCHIVE -> R.plurals.undo_archive
            UndoKind.DELETE, UndoKind.REMINDER_DELETE, UndoKind.CATEGORY_DELETE, UndoKind.RULE_DELETE, UndoKind.CLEAN_UP -> R.plurals.undo_delete
            UndoKind.SPAM -> R.plurals.undo_spam
            UndoKind.BLOCK -> R.plurals.undo_block
            UndoKind.MOVE -> R.plurals.undo_move
            UndoKind.MARK_READ -> R.plurals.undo_read
            UndoKind.PIN -> R.plurals.undo_pin
            UndoKind.MUTE -> R.plurals.undo_mute
            UndoKind.REMINDER_DONE -> R.plurals.undo_reminder_done
            UndoKind.IGNORE -> R.plurals.undo_ignored
            UndoKind.SEND -> R.plurals.undo_send
            UndoKind.OTHER -> R.plurals.undo_done
        }
        val count = undo.count.coerceAtLeast(1)
        toast.show(resources.getQuantityString(text, count, count), resources.getString(DesignR.string.common_undo), seconds = (left / 1000).toInt()) {
            scope.launch { graph.undo.undo(undo.id) }
        }
        delay(left)
        graph.undo.dismiss(undo.id)
    }
    ToastHost(toast, modifier)
}
