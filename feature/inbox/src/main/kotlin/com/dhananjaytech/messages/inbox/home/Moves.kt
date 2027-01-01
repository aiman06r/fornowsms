package com.dhananjaytech.messages.inbox.home

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.inbox.row.ListItem
import com.dhananjaytech.messages.inbox.row.RowUi
import com.dhananjaytech.messages.model.MessageId

/* Small movements of single rows of Home. Each one plays once and only when something has happened. */

/** Notices a message that has just come in on top of a list that stands at its start. History that loads is not new. */
internal class Doorbell {
    private var last: Pair<MessageId, Long>? = null
    private var rang = 0L

    /** The id of the message when it has just landed, otherwise null. Of several within a second only the first rings. */
    fun ring(top: RowUi?, now: Long, listens: Boolean, uptime: Long = android.os.SystemClock.uptimeMillis()): MessageId? {
        val id = top?.messageId ?: return null
        val before = last
        last = id to top.at
        if (!listens || before == null || before.first == id || top.at <= before.second || now - top.at > FRESH || uptime - rang < 1_000) return null
        rang = uptime
        return id
    }

    private companion object {
        const val FRESH = 60_000L
    }
}

/** One event belongs to the page, even if the lazy row is disposed and composed again. */
@Stable
internal class Arrival {
    var previous: List<ListItem> = emptyList()
    fun inserted(row: RowUi?) = row != null && previous.none { it is ListItem.Row && it.row.id == row.id }

    var current by mutableStateOf<MessageId?>(null)
        private set
    val fall = Animatable(1f)

    suspend fun land(id: MessageId, motion: AppMotion, onLand: () -> Unit) {
        current = id
        try {
            fall.snapTo(0f)
            fall.animateTo(1f, motion.tween(180))
            onLand()
        } finally {
            current = null
        }
    }
}

@Composable
internal fun Modifier.landing(arrival: Arrival, id: MessageId?): Modifier {
    val plays by remember(arrival, id) { derivedStateOf { id != null && id == arrival.current } }
    if (!plays) return this
    return zIndex(1f).graphicsLayer {
        val p = arrival.fall.value
        translationY = -12.dp.toPx() * (1f - p)
        alpha = 0.7f + 0.3f * p
    }
}
