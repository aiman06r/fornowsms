package com.dhananjaytech.messages.plan.common

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalResources
import com.dhananjaytech.messages.design.component.ToastState
import com.dhananjaytech.messages.design.phone.isPhoneFull
import com.dhananjaytech.messages.plan.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import com.dhananjaytech.messages.design.R as DesignR

/** Runs an action of the user. Null = it worked, else the text (a string resource) that says why nothing changed. */
suspend fun failure(block: suspend () -> Unit): Int? {
    var cause: Exception? = null
    if (attempt({ cause = it }, block)) return null
    return if (cause?.let(::isPhoneFull) == true) DesignR.string.design_phone_full else R.string.plan_not_saved
}

/** Runs what a tap changes. A problem never closes the app: the page says it once. */
class Problems(private val scope: CoroutineScope) {
    private val channel = Channel<Int>(Channel.CONFLATED)
    internal val texts = channel.receiveAsFlow()

    fun tell(@StringRes text: Int) { channel.trySend(text) }
    fun run(block: suspend () -> Unit) { scope.launch { failure(block)?.let(::tell) } }
}

@Composable
internal fun TellProblems(problems: Problems, toast: ToastState) {
    val resources = LocalResources.current
    LaunchedEffect(problems, toast, resources) { problems.texts.collect { toast.show(resources.getString(it)) } }
}
