package com.dhananjaytech.messages

import android.app.Application
import com.dhananjaytech.messages.model.ConversationId

/** A build with -Pmessages.uiOnly has no real module, so the Application has nothing to offer them. */
abstract class HostApplication : Application() {
    fun firstRowsDrawn() = Unit
    fun userActs() = Unit

    @Suppress("UNUSED_PARAMETER")
    fun chatOnScreen(id: ConversationId?) = Unit

    @Suppress("UNUSED_PARAMETER")
    fun chatFollowed(id: ConversationId?) = Unit
}
