package com.dhananjaytech.messages.start

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.dhananjaytech.messages.model.AppGraph

/**
 * Public entry point of :feature:start: the three first-start pages. "Set as default SMS app" is on the last page.
 * The screen asks Android for the SMS role and the permissions itself, then calls [done]. The app saves `startDone`.
 *
 * [done] is also called for "Not now": the app then opens in its limited state, without the role.
 */
@Composable
fun StartScreen(graph: AppGraph, done: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val environment = remember(context) { AndroidStartEnvironment(context) }
    StartFlow(graph, environment, done, modifier)
}
