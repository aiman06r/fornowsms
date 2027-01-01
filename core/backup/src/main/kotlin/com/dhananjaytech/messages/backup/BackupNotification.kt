package com.dhananjaytech.messages.backup

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import com.dhananjaytech.messages.model.BackupProgress

/** Silent, with progress and "Stop". Android 12 and later show it only when the work takes longer than ten seconds. */
internal class BackupNotification(private val context: Context) {
    /** [progress] null = the size of the work is not known yet. */
    fun info(progress: BackupProgress?, restoring: Boolean): ForegroundInfo {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.backup_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val total = progress?.total ?: 0
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.backup_ic_saving)
            .setContentTitle(context.getString(if (progress?.restoring ?: restoring) R.string.backup_restoring else R.string.backup_saving))
            .setProgress(total, progress?.done ?: 0, total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE) })
            .addAction(0, context.getString(R.string.backup_stop), PendingIntent.getBroadcast(context, 0, Intent(context, BackupStopReceiver::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(ID, notification)
    }

    private companion object {
        const val CHANNEL = "backup"
        const val ID = 0x5AFE
    }
}

/** "Stop" in the notification. Not WorkManager's own cancel, because that would also end the schedule. */
class BackupStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { (context.applicationContext as? BackupHost)?.backupEngine?.cancel() }
}
