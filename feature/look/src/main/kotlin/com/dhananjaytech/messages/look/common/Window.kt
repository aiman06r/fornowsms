package com.dhananjaytech.messages.look.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp

/** Landscape or a short split window: put things side by side. */
@Composable
internal fun lowWindow(): Boolean {
    val size = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) { size.height.toDp() < 520.dp && size.width > size.height }
}
