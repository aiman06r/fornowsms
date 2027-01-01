package com.dhananjaytech.messages.telephony.notify

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import com.dhananjaytech.messages.telephony.TelephonyHost
import com.dhananjaytech.messages.telephony.backgroundScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keeps the process awake while [Notifier.holdBanner] has work: Android freezes it some seconds after a message came in. */
class BannerJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(job: JobParameters): Boolean {
        work = backgroundScope.launch {
            // First the pause: the sound of the message must not be cut off.
            do delay(PAUSE) while (runCatching { TelephonyHost.of(this@BannerJob).holdBanner() }.getOrDefault(false))
            jobFinished(job, false)
        }
        return true
    }

    /** Once more later: a code must not stay on the channel of the banners. */
    override fun onStopJob(job: JobParameters): Boolean { work?.cancel(); return true }

    companion object {
        /** Shorter than the 5 seconds of a banner. */
        private const val PAUSE = 3_000L
        /** Far from the numbers of WorkManager, which count up from 0. */
        private const val ID = Int.MAX_VALUE - 1

        fun start(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            fun plan(fast: Boolean) = JobInfo.Builder(ID, ComponentName(context, BannerJob::class.java)).apply { if (fast) setExpedited(true) else setOverrideDeadline(0) }.build()
            // Android may refuse a fast one when the app had many.
            if (Build.VERSION.SDK_INT < 31 || runCatching { scheduler.schedule(plan(fast = true)) }.getOrNull() != JobScheduler.RESULT_SUCCESS) runCatching { scheduler.schedule(plan(fast = false)) }
        }
    }
}
