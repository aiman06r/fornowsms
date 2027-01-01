package com.dhananjaytech.messages.chat.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.phone.rememberOwnerKey
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.isMoney
import com.dhananjaytech.messages.model.settings.LockScope

/** A payment, a bill or a balance: what the Money lock covers in a chat. The same rule as in the inbox. */
internal val Message.isPayment: Boolean get() = insight?.isMoney == true

internal fun AppGraph.closed(part: LockScope) = settings.settings.value.lock.locks(part) && !lock.unlocked(part).value

internal fun AppGraph.moneyClosed(): Boolean = closed(LockScope.MONEY)

/** The first lock that still hides [chat], or null. Money hides only a [payment]. */
internal fun AppGraph.closedBy(chat: ConversationId, payment: Boolean = false): LockScope? = when {
    closed(LockScope.WHOLE_APP) -> LockScope.WHOLE_APP
    chat in settings.settings.value.lock.chats && closed(LockScope.CHOSEN_CHATS) -> LockScope.CHOSEN_CHATS
    payment && closed(LockScope.MONEY) -> LockScope.MONEY
    else -> null
}

/**
 * An answer of the locks that is asked again when a lock or the settings change. Not collectAsStateWithLifecycle: a lock
 * often closes while the app is away, and the first frame after that must know it.
 */
@Composable
private fun <T> rememberLocks(graph: AppGraph, answer: () -> T): () -> T {
    val settings = graph.settings.settings.collectAsState()
    val parts = LockScope.entries.map { part -> remember(graph) { graph.lock.unlocked(part) }.collectAsState() }
    // Reading the states makes a change known; the answer itself always comes from the lock as it is now.
    return {
        settings.value
        parts.forEach { it.value }
        answer()
    }
}

/** True while the payments in a chat are covered. */
@Composable
internal fun rememberMoneyClosed(graph: AppGraph): Boolean = rememberLocks(graph, graph::moneyClosed)()

/** A frame that is drawn again before a payment has left shows nothing of it. */
internal fun Modifier.payment(graph: AppGraph): Modifier = drawWithContent { if (!graph.moneyClosed()) drawContent() }

/**
 * [content] is made only when no lock hides [chat], or this [payment] in it. Everything that shows a message stands inside
 * it, also sheets and pictures: when a lock closes they all go in the same frame.
 */
@Composable
internal fun LockGate(graph: AppGraph, chat: ConversationId, locked: @Composable (LockScope) -> Unit, payment: Boolean = false, content: @Composable () -> Unit) =
    LockGate(graph, { graph.closedBy(chat, payment) }, locked, content)

/** The same for any place. [by] = the first lock that hides it now. */
@Composable
internal fun LockGate(graph: AppGraph, by: () -> LockScope?, locked: @Composable (LockScope) -> Unit, content: @Composable () -> Unit) {
    val closed = rememberLocks(graph, by)
    val part = closed()
    if (part != null) {
        locked(part)
        return
    }
    // Even a frame that is drawn again before the content has left shows nothing.
    Box(Modifier.drawWithContent { if (closed() == null) drawContent() }, propagateMinConstraints = true) { content() }
}

@Composable
private fun LockScope.words() = stringResource(if (this == LockScope.MONEY) DesignR.string.common_money_is_locked else R.string.chat_locked)

/** Asks for the phone's own check and opens one lock. It stands outside the gates, so that the answer still arrives when a lock closes. */
@Composable
internal fun rememberKey(graph: AppGraph): (LockScope) -> Unit {
    val keys = LockScope.entries.associateWith { part -> rememberOwnerKey(part.words()) { graph.lock.unlock(part) } }
    return { keys.getValue(it)() }
}

/** Nothing of the chat, not even its name. */
@Composable
internal fun LockedPage(part: LockScope, onUnlock: (LockScope) -> Unit, onBack: () -> Unit) {
    Box(Modifier.fillMaxSize().statusBarsPadding()) {
        RoundButton(LineIcons.Back, stringResource(DesignR.string.common_back), onBack, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        EmptyState(part.words(), LineIcons.Lock.ref, Modifier.align(Alignment.Center), action = stringResource(DesignR.string.common_unlock), onAction = { onUnlock(part) })
    }
}
