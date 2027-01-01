package com.dhananjaytech.messages

import android.content.Context

/** A build with -Pmessages.google=off does not know Google Play. */
@Suppress("UNUSED_PARAMETER")
internal fun playUpdates(context: Context): Updates? = null
