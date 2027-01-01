package com.dhananjaytech.messages.data.repo

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.PowerManager
import androidx.core.content.ContextCompat

/** Tells the locks when the app leaves the screen, comes back, and when the screen goes off. [cameBack] is for others who wait for the user. */
class LockWatch(private val app: Application, private val lock: RealLock, private val cameBack: () -> Unit) : BroadcastReceiver(), Application.ActivityLifecycleCallbacks {
    private var started = 0

    fun start() {
        app.registerActivityLifecycleCallbacks(this)
        ContextCompat.registerReceiver(app, this, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onReceive(context: Context, intent: Intent) { if (intent.action == Intent.ACTION_SCREEN_OFF) lock.lockNow() }

    override fun onActivityStarted(activity: Activity) { if (started++ == 0) { lock.back(); cameBack() } }

    override fun onActivityStopped(activity: Activity) {
        // The first page can be older than this watch, so the number may be one too small.
        started = maxOf(0, started - 1)
        // A turned phone makes a new page at once.
        if (started > 0 || activity.isChangingConfigurations) return
        lock.left()
        // The screen went off, and the broadcast comes later.
        if (app.getSystemService(PowerManager::class.java)?.isInteractive == false) lock.lockNow()
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
