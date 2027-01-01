package com.dhananjaytech.messages.plan.common

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import com.dhananjaytech.messages.design.theme.AppTheme

/** Keeps a page of the bottom bar clear of the clock, a notch and what the app draws; the lists take care of the foot. */
@Composable
internal fun Modifier.clearOfBars(app: PaddingValues): Modifier {
    val side = LocalLayoutDirection.current
    val drawn = WindowInsets(app.calculateStartPadding(side), app.calculateTopPadding(), app.calculateEndPadding(side))
    return windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal).union(drawn))
}

/** A phone on its side has no height to spare. Large text needs its room all the same. */
@Composable
@ReadOnlyComposable
internal fun isLow(): Boolean = LocalConfiguration.current.screenHeightDp < 480 && !AppTheme.bigText
