package com.dhananjaytech.messages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.theme.AppTheme
import java.util.Locale

/**
 * For `DeveloperSettings.debugOverlay`: the name of the screen and the time between the last two frames.
 * It asks for a frame all the time, so the phone draws without a pause while it is on.
 */
@Composable
internal fun DebugOverlay(route: String?, modifier: Modifier = Modifier) {
    var frameMs by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) withFrameNanos { now ->
            if (last != 0L) frameMs = (now - last) / 1_000_000f
            last = now
        }
    }
    AppText(
        screenName(route) + "  " + String.format(Locale.ROOT, "%.1f ms", frameMs),
        modifier.statusBarsPadding().padding(4.dp).background(AppTheme.colors.ink.copy(alpha = 0.72f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp).clearAndSetSemantics { },
        style = AppTheme.type.meta, color = AppTheme.colors.background, maxLines = 1,
    )
}

/** "com.dhananjaytech.messages.ChatRoute/{conversationId}?focus…" becomes "ChatRoute". */
internal fun screenName(route: String?): String = route.orEmpty().substringBefore('/').substringBefore('?').substringAfterLast('.').ifEmpty { "-" }
