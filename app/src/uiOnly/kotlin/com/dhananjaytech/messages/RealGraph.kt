package com.dhananjaytech.messages

import android.app.Application
import com.dhananjaytech.messages.model.AppGraph

/** False in a build made with -Pmessages.uiOnly. */
internal const val REAL_GRAPH = false

/** Stands in for src/real/.../RealGraph.kt in a build made with -Pmessages.uiOnly, which has dummy data only. */
internal suspend fun realGraph(app: Application): AppGraph =
    error("This build was made with -Pmessages.uiOnly and has dummy data only. Start it with --ez fake true.")
