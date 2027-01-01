package com.dhananjaytech.messages

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.core.content.edit
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Google Play's update library. Play itself speaks with the internet; this app only asks Play on the phone.
 *
 * Normally Play downloads while the user goes on, and a restart of the app installs. Only a release with the priority 4 or
 * 5 ([URGENT], set for the release in Google Play) opens Play's own full page without a question before. Call everything on the main thread.
 */
internal class PlayUpdates(
    private val play: AppUpdateManager,
    private val memory: SharedPreferences,
    private val now: () -> Long = System::currentTimeMillis,
) : Updates {
    override val step = MutableStateFlow(UpdateStep.NONE)
    private var offered: AppUpdateInfo? = null
    private var urgent: AppUpdateInfo? = null
    private var listening = false
    private val heard = InstallStateUpdatedListener { state ->
        when (state.installStatus()) {
            InstallStatus.DOWNLOADED -> { listen(false); step.value = UpdateStep.READY }
            InstallStatus.FAILED, InstallStatus.CANCELED, InstallStatus.INSTALLED -> { listen(false); accepted(false) }
        }
    }

    /** At once while an update that the user accepted is on its way: it may be downloaded since the app was closed. */
    override fun due(): Boolean = memory.getBoolean(ACCEPTED, false) || !within(ASKED, ASK_EVERY)

    override fun look() {
        memory.edit { putLong(ASKED, now()) }
        quietly { play.appUpdateInfo.addOnSuccessListener { quietly { decide(it) } } }
    }

    private fun decide(info: AppUpdateInfo) {
        urgent = null
        val there = info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE
        val begun = info.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS
        when {
            (there || begun) && info.updatePriority() >= URGENT && info.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE) -> { urgent = info; step.value = UpdateStep.URGENT }
            info.installStatus() == InstallStatus.DOWNLOADED -> step.value = UpdateStep.READY
            begun || info.installStatus() in ON_ITS_WAY -> listen(true)
            there && info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE) && !refused(info.availableVersionCode()) -> { offered = info; step.value = UpdateStep.OFFERED }
            else -> { step.value = UpdateStep.NONE; accepted(false) }
        }
    }

    override fun update(ask: ActivityResultLauncher<IntentSenderRequest>) {
        step.value = UpdateStep.NONE
        val full = urgent
        urgent = null
        if (full != null) start(full, AppUpdateType.IMMEDIATE, ask) else offered?.let { start(it, AppUpdateType.FLEXIBLE, ask) }
    }

    private fun start(info: AppUpdateInfo, type: Int, ask: ActivityResultLauncher<IntentSenderRequest>) {
        accepted(true) // Until [answered] says no: an urgent update can end this process before.
        if (type == AppUpdateType.FLEXIBLE) listen(true)
        quietly(failed = ::stop) { if (!play.startUpdateFlowForResult(info, ask, AppUpdateOptions.defaultOptions(type))) stop() }
    }

    override fun answered(resultCode: Int) {
        if (resultCode == Activity.RESULT_OK) return
        stop()
        // The user said no in Play's window. Not for an urgent one, which has no [offered], nor for an error of Play.
        if (resultCode == Activity.RESULT_CANCELED) refuse()
    }

    /** For the offer: no question about this version for some days. For the restart: until the next look. */
    override fun later() {
        if (step.value == UpdateStep.OFFERED) refuse()
        step.value = UpdateStep.NONE
        accepted(false)
    }

    override fun restart() {
        step.value = UpdateStep.NONE
        quietly { play.completeUpdate() }
    }

    private fun stop() { listen(false); accepted(false) }

    private fun refuse() {
        val info = offered ?: return
        offered = null
        memory.edit { putInt(REFUSED, info.availableVersionCode()); putLong(REFUSED_AT, now()) }
    }

    private fun refused(version: Int) = memory.getInt(REFUSED, 0) == version && within(REFUSED_AT, REFUSED_FOR)

    private fun accepted(yes: Boolean) { if (memory.getBoolean(ACCEPTED, false) != yes) memory.edit { putBoolean(ACCEPTED, yes) } }

    private fun listen(on: Boolean) {
        if (on == listening) return
        listening = on
        quietly { if (on) play.registerListener(heard) else play.unregisterListener(heard) }
    }

    /** A clock that was set back counts as "long ago". */
    private fun within(key: String, time: Long) = now() - memory.getLong(key, 0) in 0 until time

    /** Without Play, without a network or with a broken Play nothing may be seen, and the app goes on. */
    private inline fun quietly(failed: () -> Unit = {}, action: () -> Unit) = try { action() } catch (_: Exception) { failed() }

    private companion object {
        const val ASKED = "asked"
        const val ACCEPTED = "accepted"
        const val REFUSED = "refused"
        const val REFUSED_AT = "refusedAt"
        const val ASK_EVERY = 6 * 60 * 60_000L
        const val REFUSED_FOR = 5 * 24 * 60 * 60_000L
        const val URGENT = 4
        val ON_ITS_WAY = setOf(InstallStatus.PENDING, InstallStatus.DOWNLOADING, InstallStatus.INSTALLING)
    }
}

/** Null when the app did not come from Google Play: then Play knows no update for it. */
internal fun playUpdates(context: Context): Updates? = try {
    val packages = context.packageManager
    @Suppress("DEPRECATION")
    val from = if (Build.VERSION.SDK_INT >= 30) packages.getInstallSourceInfo(context.packageName).installingPackageName else packages.getInstallerPackageName(context.packageName)
    if (from == "com.android.vending") PlayUpdates(AppUpdateManagerFactory.create(context), context.getSharedPreferences("updates", Context.MODE_PRIVATE)) else null
} catch (_: Exception) {
    null
}
