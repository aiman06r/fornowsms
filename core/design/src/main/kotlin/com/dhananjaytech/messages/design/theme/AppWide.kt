package com.dhananjaytech.messages.design.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf

/**
 * Two values that `:app` sets once for the whole app, so that every module means the same by them.
 */

/**
 * Is it night for the look "Auto"? The phone's dark mode, or the user's own dark hours (`LookSettings.isNight`).
 * Null outside the app (a test, a preview in the IDE): read it through [appNight].
 */
val LocalNight = compositionLocalOf<Boolean?> { null }

/**
 * The `night` for `LookSettings.toSpec(night)`. A preview or a single chat that makes its own `DesignSpec` passes this,
 * so "Auto", "Dark hours" and "Black at night" give the same result as in the app itself.
 */
val appNight: Boolean
    @Composable @ReadOnlyComposable get() = LocalNight.current ?: isSystemInDarkTheme()

/**
 * True when a code on the page must not be seen while the screen is shared or recorded (`LockSettings.hideCodesWhenSharing`).
 * A view that shows a code adds `Modifier.sensitiveContent(LocalCodesHiddenWhenShared.current)`; Android 15 and later
 * then show a black window to the viewers while that view is on the screen. Older versions ignore it.
 */
val LocalCodesHiddenWhenShared = compositionLocalOf { false }
