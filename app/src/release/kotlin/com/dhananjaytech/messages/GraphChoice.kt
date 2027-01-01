package com.dhananjaytech.messages

import android.app.Activity
import android.app.Application
import android.content.Intent
import com.dhananjaytech.messages.model.AppGraph

/** A release build has no dummy data and no switch. */
internal suspend fun createGraph(app: Application): AppGraph = realGraph(app)

@Suppress("UNUSED_PARAMETER")
internal fun applyDebugIntent(activity: Activity, intent: Intent): Boolean = false
