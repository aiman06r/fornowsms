package com.dhananjaytech.messages

import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import kotlinx.coroutines.flow.StateFlow

/**
 * [OFFERED] = Google Play has a newer version. [URGENT] = the same, and Play's own full page opens without a question of this app.
 * [READY] = it is downloaded and needs a restart of the app.
 */
enum class UpdateStep { NONE, OFFERED, URGENT, READY }

/**
 * Newer versions on Google Play. `src/play` has the real one, with Google's library, which is not free software; a build
 * with -Pmessages.google=off has `src/noPlay` instead. Whatever fails, nothing is seen: [step] stays [UpdateStep.NONE].
 */
interface Updates {
    val step: StateFlow<UpdateStep>
    /** False while Play was asked a short time ago. */
    fun due(): Boolean
    /** Asks Play, whose answer comes later and only changes [step]. */
    fun look()
    /**
     * "Update": Play asks in its own window and then downloads, while the user goes on. For [UpdateStep.URGENT] it is Play's
     * full page. Only [UpdatePrompt] calls it, at a moment that interrupts nothing.
     */
    fun update(ask: ActivityResultLauncher<IntentSenderRequest>)
    /** The user closed Play's window. */
    fun answered(resultCode: Int)
    fun later()
    fun restart()
}
