package com.dhananjaytech.messages

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AppGraph

/*
 * Debug builds only: the switch between dummy data (FakeAppGraph) and the real app.
 *   adb -s emulator-5554 shell am start -n com.dhananjaytech.messages/.MainActivity --ez fake true
 *   adb -s emulator-5554 shell am start -n com.dhananjaytech.messages/.MainActivity --ez fake false
 * The choice is remembered. A normal build starts as the real app; a -Pmessages.uiOnly build has dummy data only.
 */
private const val PREFS = "debug"
private const val FAKE = "fake"

private fun Context.useFake() = !REAL_GRAPH || getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(FAKE, false)

internal suspend fun createGraph(app: Application): AppGraph = if (app.useFake()) FakeAppGraph() else realGraph(app)

/** Reads `--ez fake true|false` from the start intent. Call before the graph is used. True = the choice changed. */
internal fun applyDebugIntent(activity: Activity, intent: Intent): Boolean {
    if (!intent.hasExtra(FAKE)) return false
    val wanted = intent.getBooleanExtra(FAKE, true)
    if (wanted == activity.useFake()) return false
    activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(FAKE, wanted).commit()
    (activity.application as MessagesApplication).forgetGraph()
    return true
}
