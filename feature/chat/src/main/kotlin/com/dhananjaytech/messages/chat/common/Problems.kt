package com.dhananjaytech.messages.chat.common

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.design.component.ToastState
import com.dhananjaytech.messages.design.phone.isPhoneFull
import com.dhananjaytech.messages.model.CountryNeededException
import com.dhananjaytech.messages.model.TimePassedException
import com.dhananjaytech.messages.model.TooLargeToSendException
import kotlinx.coroutines.CancellationException
import com.dhananjaytech.messages.design.R as DesignR

/** What to say when a change failed. On a full phone every change fails, and the user must know why. */
@StringRes
internal fun Exception.words(@StringRes other: Int = R.string.chat_did_not_work): Int = when {
    isPhoneFull(this) -> DesignR.string.design_phone_full
    this is TooLargeToSendException -> R.string.chat_error_too_large
    this is CountryNeededException -> R.string.chat_country_needed
    this is TimePassedException -> R.string.chat_time_passed
    else -> other
}

/** Says what went wrong, once. */
@Composable
internal fun TellProblem(problem: Int?, toast: ToastState, onTold: () -> Unit) {
    val text = problem?.let { stringResource(it) }
    LaunchedEffect(text) {
        if (text != null) toast.show(text)
        onTold()
    }
}

/**
 * Runs [block], which stores something the app keeps by itself, such as a draft or "read". The user changed nothing, so
 * they are not told when it fails: the caller tries again later. False = it was not stored.
 */
internal suspend fun quietly(block: suspend () -> Unit): Boolean = try {
    block()
    true
} catch (stopped: CancellationException) {
    throw stopped
} catch (_: Exception) {
    false
}
