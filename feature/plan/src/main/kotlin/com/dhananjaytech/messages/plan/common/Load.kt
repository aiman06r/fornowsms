package com.dhananjaytech.messages.plan.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.plan.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/** What a page has: nothing yet, a problem, or its content. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data object Failed : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
}

/** Turns a flow that breaks into [Load.Failed]. Raise [retry] to start it again. */
@OptIn(ExperimentalCoroutinesApi::class)
fun <T> loadFlow(retry: MutableStateFlow<Int>, source: () -> Flow<T>): Flow<Load<T>> =
    retry.flatMapLatest { source().map<T, Load<T>> { Load.Ready(it) }.catch { emit(Load.Failed) } }

/** False = it failed. For an action of the user, [failure] also has the text that says so. */
suspend fun attempt(onError: (Exception) -> Unit = {}, block: suspend () -> Unit): Boolean = try {
    block()
    true
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    onError(e)
    false
}

@Composable
internal fun FailedState(onRetry: () -> Unit, modifier: Modifier = Modifier) =
    EmptyState(stringResource(R.string.plan_failed), LineIcons.Alert.ref, modifier, action = stringResource(DesignR.string.common_try_again), onAction = onRetry)
