package com.dhananjaytech.messages.telephony.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import com.dhananjaytech.messages.telephony.TelephonyHost
import com.dhananjaytech.messages.telephony.inBackground
import com.dhananjaytech.messages.telephony.receive.BeforeUnlock
import com.dhananjaytech.messages.telephony.receive.RecoveryAlarm
import com.dhananjaytech.messages.telephony.send.OutboxAlarm

interface ReminderAlarm {
    /** [failures] as in [pauseAfter]. */
    fun set(at: Long, failures: Int = 0)
    fun cancel()
}

/**
 * How long to wait after [failures] attempts in a row that did not end well: our disk is full or broken, or the app dies in
 * the work. The alarm itself carries the number. Nothing else survives a kill when the disk does not work.
 */
internal fun pauseAfter(failures: Int): Long = PAUSES[failures.coerceIn(0, PAUSES.lastIndex)]
private val PAUSES = longArrayOf(60_000, 600_000, 3_600_000)

/** Android's alarms. They start the app when it was killed, and they also come while the phone sleeps. */
class SystemAlarms(private val context: Context, private val now: () -> Long = System::currentTimeMillis) {
    private val manager get() = context.getSystemService(AlarmManager::class.java)

    /** True on Android 11 and older, after the user allowed it, and for apps without battery limits. */
    fun canBeExact(): Boolean = Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()

    val recovery = object : RecoveryAlarm {
        override fun arm(delayMs: Long, failures: Int) = set(RECOVER, AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + delayMs, failures)
        override fun disarm() = manager.cancel(intent(RECOVER))
    }

    val outbox = object : OutboxAlarm {
        override fun set(at: Long, failures: Int, scheduled: Boolean) {
            // Also for a shorter job in between.
            if (scheduled || at - now() > BACKUP_AFTER) backup(OUTBOX_BACKUP, at, failures) else manager.cancel(intent(OUTBOX_BACKUP))
            inSteps(OUTBOX, at, failures)
        }
        override fun cancel() {
            manager.cancel(intent(OUTBOX))
            manager.cancel(intent(OUTBOX_BACKUP))
        }
    }

    val reminders = object : ReminderAlarm {
        override fun set(at: Long, failures: Int) {
            backup(REMINDERS_BACKUP, at, failures)
            inSteps(REMINDERS, at, failures)
        }
        override fun cancel() {
            manager.cancel(intent(REMINDERS))
            manager.cancel(intent(REMINDERS_BACKUP))
        }
    }

    /**
     * When the user takes the right to exact alarms away, Android ends the process and deletes them without a word. This second
     * one needs no right and stays. Armed first.
     */
    private fun backup(action: String, at: Long, failures: Int) {
        if (Build.VERSION.SDK_INT >= 31 && canBeExact()) manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at + BACKUP_AFTER, intent(action, failures))
        else manager.cancel(intent(action))
    }

    /**
     * Without the right to exact alarms Android may come later by 75% of the time that is left (at most one hour). So this one
     * comes early enough that its latest moment is [at]. Nothing is due then yet: the work sets the next one, by the same rule.
     * Rounded up: 1 ms before [at] Android would let the next one wait for 5 seconds.
     */
    private fun inSteps(action: String, at: Long, failures: Int) {
        val left = at - now()
        set(action, AlarmManager.RTC_WAKEUP, if (canBeExact() || left < LAST_STEP) at else now() + (left * 4 + 6) / 7, failures)
    }

    private fun set(action: String, type: Int, at: Long, failures: Int) {
        try {
            if (canBeExact()) return manager.setExactAndAllowWhileIdle(type, at, intent(action, failures))
        } catch (_: SecurityException) {
            // The right was taken away in this moment.
        }
        manager.setAndAllowWhileIdle(type, at, intent(action, failures))
    }

    private fun intent(action: String, failures: Int = 0): PendingIntent =
        PendingIntent.getBroadcast(context, 0, Intent(action, null, context, AlarmReceiver::class.java).putExtra(FAILURES, failures), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    companion object {
        const val RECOVER = "com.dhananjaytech.messages.telephony.RECOVER"
        const val OUTBOX = "com.dhananjaytech.messages.telephony.OUTBOX"
        const val OUTBOX_BACKUP = "com.dhananjaytech.messages.telephony.OUTBOX_BACKUP"
        const val REMINDERS = "com.dhananjaytech.messages.telephony.REMINDERS"
        const val REMINDERS_BACKUP = "com.dhananjaytech.messages.telephony.REMINDERS_BACKUP"
        const val FAILURES = "failures"
        /** So near, one alarm is enough: at most 22 seconds late. */
        private const val LAST_STEP = 30_000L
        private const val BACKUP_AFTER = 600_000L
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (BeforeUnlock.isLocked(context)) return
        // Android has taken the alarm away. If the app is killed in the work or cannot even start, this one comes, later each
        // time. The work itself sets the right one.
        val alarms = SystemAlarms(context)
        val failures = intent.getIntExtra(SystemAlarms.FAILURES, 0)
        val pause = pauseAfter(failures)
        when (intent.action) {
            SystemAlarms.RECOVER -> alarms.recovery.arm(pause, failures + 1)
            SystemAlarms.OUTBOX, SystemAlarms.OUTBOX_BACKUP -> alarms.outbox.set(System.currentTimeMillis() + pause, failures + 1)
            SystemAlarms.REMINDERS, SystemAlarms.REMINDERS_BACKUP -> alarms.reminders.set(System.currentTimeMillis() + pause, failures + 1)
        }
        inBackground {
            val telephony = TelephonyHost.of(context)
            when (intent.action) {
                SystemAlarms.RECOVER -> telephony.resume(failures)
                SystemAlarms.OUTBOX, SystemAlarms.OUTBOX_BACKUP -> telephony.outbox.tick(failures)
                SystemAlarms.REMINDERS, SystemAlarms.REMINDERS_BACKUP -> telephony.reminders.tick(failures)
            }
        }
    }
}

/**
 * Another app got the SMS role, or we did. Android's phone process sends this, and it may only reach a receiver that is
 * open to others. That is harmless: it only asks Android again who has the role.
 */
class RoleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != android.provider.Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED || BeforeUnlock.isLocked(context)) return
        inBackground { TelephonyHost.of(context).refresh() }
    }
}

/** Android forgets all alarms at a restart, and some at an update or a change of the clock. */
class SystemEventsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS || BeforeUnlock.isLocked(context)) return
        // The messages come first and can take all the time of a receiver. The outbox arms its alarm by itself.
        SystemAlarms(context).reminders.set(System.currentTimeMillis() + pauseAfter(0))
        inBackground { TelephonyHost.of(context).onSystemEvent() }
    }

    private companion object {
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
    }
}
