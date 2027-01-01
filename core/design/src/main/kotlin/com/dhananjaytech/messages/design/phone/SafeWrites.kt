package com.dhananjaytech.messages.design.phone

import android.database.sqlite.SQLiteFullException
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import com.dhananjaytech.messages.design.R
import com.dhananjaytech.messages.design.component.ToastState
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** True for what the settings and the database throw when the phone has no space left. Uncaught, it closes the app. */
fun isPhoneFull(error: Throwable): Boolean = error is IOException || error is SQLiteFullException

/** Runs [block]. False = the phone was full and nothing was changed. Every other error goes on. */
suspend fun fitsOnPhone(block: suspend () -> Unit): Boolean = try {
    block()
    true
} catch (error: Exception) {
    if (!isPhoneFull(error)) throw error
    false
}

/**
 * Stores what a tap changes and survives a full phone. In a view model: `SafeWrites(viewModelScope)`, with
 * [TellWhenFull] in the screen. In a screen alone: [rememberSafeWrites].
 */
class SafeWrites(private val scope: CoroutineScope) {
    private val failed = Channel<Unit>(Channel.CONFLATED)

    /** One signal when a change did not fit; several at the same moment are one. */
    val full: Flow<Unit> = failed.receiveAsFlow()

    /**
     * Starts [block] at once and lets it finish, also when the user leaves the screen. Say "done" only at the end of
     * [block]; [onFull] takes back what is already shown. [tell] is false for what the app stores by itself.
     */
    fun write(tell: Boolean = true, onFull: () -> Unit = {}, block: suspend () -> Unit): Job =
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                if (!fitsOnPhone(block)) {
                    onFull()
                    if (tell) failed.trySend(Unit)
                }
            }
        }
}

/** Says "The phone is full, so nothing was changed", and not again while that is still on the screen. */
@Composable
fun TellWhenFull(writes: SafeWrites, toast: ToastState) {
    val text = stringResource(R.string.design_phone_full)
    LaunchedEffect(writes, toast, text) { writes.full.collect { if (toast.current?.text != text) toast.show(text) } }
}

/** [SafeWrites] for a screen without a view model. It tells the user through [toast]. */
@Composable
fun rememberSafeWrites(toast: ToastState): SafeWrites {
    val scope = rememberCoroutineScope()
    val writes = remember(scope) { SafeWrites(scope) }
    TellWhenFull(writes, toast)
    return writes
}
