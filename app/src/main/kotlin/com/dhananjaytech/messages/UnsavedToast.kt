package com.dhananjaytech.messages

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Unsaved

/** Says once, above every page and the start pages, that the phone had no room for a changed setting. */
@Composable
internal fun UnsavedToast(graph: AppGraph, modifier: Modifier = Modifier) {
    val toast = rememberToastState()
    val forNow = stringResource(R.string.settings_not_stored)
    val notChanged = stringResource(DesignR.string.design_phone_full)
    LaunchedEffect(graph, forNow, notChanged) {
        graph.settings.unsaved.collect { toast.show(if (it == Unsaved.FOR_NOW) forNow else notChanged) }
    }
    // Above the buttons of the start pages and above the bar with the tabs.
    ToastHost(toast, modifier.safeDrawingPadding().padding(bottom = 132.dp))
}
