package com.dhananjaytech.messages.plan.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.phone.rememberOwnerCheck
import com.dhananjaytech.messages.design.phone.rememberOwnerKey
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.settings.LockScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/**
 * The locks are read in the background too, and at the moment they close. The app closes them before its first frame
 * after it comes back, so that frame is covered already.
 */
private val AtOnce = Dispatchers.Main.immediate

/**
 * [source] while Money is open, and [closed] while it is closed. :core:data gives empty lists behind a closed
 * lock; without this a page would say "nothing here" for a moment after the lock opens.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> AppGraph.whileMoneyOpen(closed: T, source: () -> Flow<T>): Flow<T> =
    combine(settings.settings, lock.unlocked(LockScope.MONEY)) { all, open -> open || !all.lock.locks(LockScope.MONEY) }
        .distinctUntilChanged().flatMapLatest { if (it) source() else flowOf(closed) }

/**
 * True while "Lock Money" is on and the user has not opened it. Then no amount may be composed, on any page. Another
 * lock (the whole app, chosen chats) neither opens nor closes this one.
 */
@Composable
internal fun moneyLocked(graph: AppGraph): Boolean {
    val settings by graph.settings.settings.collectAsState(AtOnce)
    val open by remember(graph) { graph.lock.unlocked(LockScope.MONEY) }.collectAsState(AtOnce)
    return settings.lock.locks(LockScope.MONEY) && !open
}

/** The chosen chats while they are locked. Then no word of theirs may stand on a reminder. */
@Composable
internal fun closedChats(graph: AppGraph): Set<ConversationId> {
    val settings by graph.settings.settings.collectAsState(AtOnce)
    val open by remember(graph) { graph.lock.unlocked(LockScope.CHOSEN_CHATS) }.collectAsState(AtOnce)
    return if (settings.lock.locks(LockScope.CHOSEN_CHATS) && !open) settings.lock.chats else emptySet()
}

/** Asks for the phone's check and opens Money, and only Money. */
@Composable
internal fun rememberMoneyKey(graph: AppGraph): () -> Unit = rememberOwnerKey(stringResource(DesignR.string.common_unlock_money)) { graph.lock.unlock(LockScope.MONEY) }

/** Asks for the fingerprint once by itself. After a "no" the button asks again. */
@Composable
internal fun LockedMoney(graph: AppGraph, modifier: Modifier = Modifier) {
    val unlock by rememberUpdatedState(rememberMoneyKey(graph))
    val check = rememberOwnerCheck()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var asked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // The phone shows its question only over an app that is in front.
        lifecycle.withResumed {
            // Without a screen lock on the phone nothing can be asked, and Money must not open by itself.
            if (!asked && check.ready) {
                asked = true
                unlock()
            }
        }
    }
    Column(
        modifier.fillMaxSize().padding(24.dp), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        AppIcon(LineIcons.Lock, size = 44.dp)
        AppButton(stringResource(DesignR.string.common_unlock_money), { unlock() }, icon = LineIcons.Finger)
    }
}
