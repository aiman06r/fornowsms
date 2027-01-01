package com.dhananjaytech.messages.look.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.ToastState
import com.dhananjaytech.messages.design.phone.SafeWrites
import com.dhananjaytech.messages.design.phone.rememberSafeWrites
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.ScreenOptions
import kotlinx.coroutines.yield

/**
 * Reads and changes the settings for one screen. A tap saves at once. A slider calls [hold] while the finger moves,
 * so only the preview follows, and [release] at the end, so the file is written once. When the phone is full the old
 * value comes back and the page says so.
 */
@Stable
internal class Editor(
    private val repository: SettingsRepository,
    /** For the other things that a tap stores, such as a tab. */
    val writes: SafeWrites,
    val clock: AppClock,
    private val saved: State<AppSettings>,
) {
    private var draft by mutableStateOf<AppSettings?>(null)
    private var pending: ((AppSettings) -> AppSettings)? = null
    private var writing = 0

    val value: AppSettings get() = draft ?: saved.value

    /** [done] runs only after the change is stored. */
    fun change(done: () -> Unit = {}, edit: (AppSettings) -> AppSettings) {
        pending = null
        val next = edit(value)
        if (draft == null && next == saved.value) return
        // Shown at once; the saved value takes over when the last write is done.
        draft = next
        writing++
        writes.write {
            try {
                repository.update(edit)
            } finally {
                writing--
                val stored = repository.settings.value
                if (idle) draft = stored.takeIf { it != saved.value }
            }
            // The message whose Undo made this change closes first; [done] may show the next one.
            yield()
            done()
        }
    }

    private val idle get() = writing == 0 && pending == null

    fun hold(edit: (AppSettings) -> AppSettings) {
        pending = edit
        draft = edit(value)
    }

    fun release() {
        pending?.let { change(edit = it) }
    }

    fun look(done: () -> Unit = {}, edit: (LookSettings) -> LookSettings) = change(done) { it.copy(look = edit(it.look)) }
    fun holdLook(edit: (LookSettings) -> LookSettings) = hold { it.copy(look = edit(it.look)) }
    fun screens(edit: (ScreenOptions) -> ScreenOptions) = change { it.copy(screens = edit(it.screens)) }

    internal fun arrived() {
        if (idle) draft = null
    }
}

@Composable
internal fun rememberEditor(graph: AppGraph, toast: ToastState): Editor {
    val saved = graph.settings.settings.collectAsStateWithLifecycle()
    val writes = rememberSafeWrites(toast)
    val editor = remember(graph, writes) { Editor(graph.settings, writes, graph.clock, saved) }
    LaunchedEffect(saved.value) { editor.arrived() }
    return editor
}

/**
 * Changes of the whole look, such as a preset. Each one tells its name with "Undo"; an undo offers the one before it,
 * so several tries go back step by step.
 */
@Stable
internal class LookSteps(private val editor: Editor, private val toast: ToastState, private val undo: String) {
    private class Step(val name: String, val before: LookSettings, val after: LookSettings)

    private val steps = ArrayDeque<Step>()
    private var offered: Step? = null

    fun dismissIfEdited() {
        val step = offered ?: return
        if (editor.value.look == step.after) return
        offered = null
        steps.clear()
        toast.hide()
    }

    fun go(name: String, edit: (LookSettings) -> LookSettings) {
        val before = editor.value.look
        val after = edit(before)
        if (after == before) return
        // Changed by hand since the last step: an undo must not go behind that.
        if (steps.lastOrNull()?.after != before) steps.clear()
        offered = null
        editor.look({
            if (steps.size == MaxSteps) steps.removeFirst()
            steps.addLast(Step(name, before, after))
            offer()
        }) { after }
    }

    private fun offer() {
        val step = steps.lastOrNull() ?: return
        if (editor.value.look != step.after) return
        offered = step
        toast.show(step.name, undo) {
            if (offered === step && editor.value.look == step.after) {
                offered = null
                editor.look({ steps.removeLast(); offer() }) { step.before }
            }
        }
    }
}

private const val MaxSteps = 20

@Composable
internal fun rememberLookSteps(editor: Editor, toast: ToastState): LookSteps {
    val undo = stringResource(DesignR.string.common_undo)
    val steps = remember(editor, toast, undo) { LookSteps(editor, toast, undo) }
    LaunchedEffect(editor.value.look) { steps.dismissIfEdited() }
    return steps
}
