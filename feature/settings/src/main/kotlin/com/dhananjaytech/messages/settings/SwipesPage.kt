package com.dhananjaytech.messages.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.Avatar
import com.dhananjaytech.messages.design.component.MessageRow
import com.dhananjaytech.messages.design.component.RadioRow
import com.dhananjaytech.messages.design.component.SwipeAction as RowSwipe
import com.dhananjaytech.messages.design.component.SwipeDemo
import com.dhananjaytech.messages.design.component.SwipeRow
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.text.rememberTimes
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.settings.SwipeAction
import com.dhananjaytech.messages.model.settings.SwipeSettings

@Composable
internal fun SwipesPage(graph: AppGraph, back: () -> Unit, modifier: Modifier) {
    val page = rememberPageState(graph)
    val settings = graph.settingsNow()
    val now = settings.swipes
    var asking by remember { mutableStateOf<Boolean?>(null) } // true = the swipe to the right
    var chosen by remember { mutableStateOf<Chosen?>(null) }
    fun change(edit: (SwipeSettings) -> SwipeSettings) = page.change { it.copy(swipes = edit(it.swipes)) }

    SettingsPage(stringResource(R.string.settings_swipes), back, modifier, page.toast) {
        AppCard { TryRow(now, chosen) { SampleRow(graph, settings.language.use24Hour) } }
        AppCard {
            listOf(true, false).forEach { right ->
                val look = (if (right) now.toRight else now.toLeft).look()
                LinkRow(
                    look.icon.ref, stringResource(if (right) R.string.settings_swipe_right else R.string.settings_swipe_left),
                    { asking = right }, stringResource(look.name), look.color, first = right,
                )
            }
        }
    }
    asking?.let { right ->
        ActionSheet(right, if (right) now.toRight else now.toLeft, { pick -> change { if (right) it.copy(toRight = pick) else it.copy(toLeft = pick) }; chosen = Chosen(right) }) { asking = null }
    }
}

@Composable
private fun ActionSheet(right: Boolean, chosen: SwipeAction, onPick: (SwipeAction) -> Unit, onDismiss: () -> Unit) {
    AppSheet(onDismiss, title = stringResource(if (right) R.string.settings_swipe_right else R.string.settings_swipe_left)) { closer ->
        AppCard {
            (SwipeAction.entries - SwipeAction.NONE + SwipeAction.NONE).forEachIndexed { i, action ->
                val look = action.look()
                RadioRow(
                    stringResource(look.name), action == chosen, { onPick(action); closer.close { } },
                    leading = { RowTile(look.icon.ref, look.color) }, divider = i > 0,
                )
            }
        }
    }
}

/** An invented message: a real one could be a code or a payment behind a lock. */
@Composable
private fun SampleRow(graph: AppGraph, use24Hour: Boolean?) {
    val times = rememberTimes(graph.clock, use24Hour)
    val name = stringResource(R.string.settings_sample_name)
    MessageRow(
        name, AnnotatedString(stringResource(R.string.settings_sample_message)),
        times.time(graph.clock.now()), leading = { Avatar(name, size = AppTheme.sizes.avatar) }, onClick = {},
        unread = 1,
    )
}

/** The side that has just got a new action. A new object each time, so the same choice plays again. */
internal class Chosen(val right: Boolean)

/** A row to swipe that shows the chosen actions and changes nothing. After a choice it shows the new swipe once by itself. */
@Composable
internal fun TryRow(settings: SwipeSettings, chosen: Chosen? = null, onTry: (SwipeAction) -> Unit = {}, content: @Composable () -> Unit) {
    val demo = remember(chosen) { chosen?.let { SwipeDemo(it.right) } }
    @Composable
    fun row(action: SwipeAction) = action.takeIf { it != SwipeAction.NONE }?.look()?.let { look ->
        RowSwipe(stringResource(look.name), look.icon, look.color, look.removes) { onTry(action) }
    }
    Box(Modifier.clipToBounds(), propagateMinConstraints = true) {
        SwipeRow(row(settings.toRight), row(settings.toLeft), Modifier.testTag("try"), share = settings.distance, demo = demo, content = content)
    }
}
