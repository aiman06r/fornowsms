package com.dhananjaytech.messages.telephony.health

import android.Manifest
import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.CodeBlock
import com.dhananjaytech.messages.model.CodeBlocked
import com.dhananjaytech.messages.model.HealthCheck
import com.dhananjaytech.messages.model.HealthFix
import com.dhananjaytech.messages.model.HealthItem
import com.dhananjaytech.messages.model.HealthResult
import com.dhananjaytech.messages.model.SimRepository
import com.dhananjaytech.messages.model.SystemState
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.telephony.alarm.SystemAlarms
import com.dhananjaytech.messages.telephony.db.TelephonyDb
import com.dhananjaytech.messages.telephony.notify.ChannelKey
import com.dhananjaytech.messages.telephony.notify.Channels
import com.dhananjaytech.messages.telephony.notify.Notifier
import com.dhananjaytech.messages.telephony.role.DefaultApp
import com.dhananjaytech.messages.telephony.store.SmsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.UUID

/** The result of the self-test. True = this step really worked just now. */
data class SelfTest(
    /** A message can be written to our disk and read again. */
    val journal: Boolean,
    /** Android's SMS store answers. */
    val store: Boolean,
    /** Android shows our notification. */
    val notification: Boolean,
) {
    val passed get() = journal && store && notification
}

/** Finds what could stop a message or its notification on this phone. */
class Health internal constructor(
    private val context: Context,
    private val defaultApp: DefaultApp,
    private val channels: Channels,
    private val alarms: SystemAlarms,
    private val notifier: Notifier,
    private val sims: SimRepository,
    private val store: SmsStore,
    private val db: TelephonyDb,
    private val settings: suspend () -> AppSettings,
) {
    private val maker = PhoneMaker.of()

    fun state(): SystemState = SystemState(
        isDefaultSmsApp = defaultApp.isDefault(),
        granted = AppPermission.entries.filter(::has).toSet(),
        batteryUnrestricted = batteryUnrestricted(),
        rcsWarning = defaultApp.isGoogleMessages(),
    )

    /** Everything except the index, which the app adds. */
    suspend fun check(): List<HealthItem> = withContext(Dispatchers.IO) {
        listOfNotNull(
            item(HealthCheck.DEFAULT_APP, if (defaultApp.isDefault()) HealthResult.OK else HealthResult.PROBLEM, HealthFix.DEFAULT_APP),
            item(HealthCheck.SMS_PERMISSION, if (has(AppPermission.SMS) && store.readable()) HealthResult.OK else HealthResult.PROBLEM, HealthFix.APP_PERMISSIONS),
            item(HealthCheck.NOTIFICATIONS_ALLOWED, if (has(AppPermission.NOTIFICATIONS)) HealthResult.OK else HealthResult.PROBLEM, HealthFix.NOTIFICATION_SETTINGS),
            item(HealthCheck.NOTIFICATION_SOUND, sound(settings()), HealthFix.NOTIFICATION_SETTINGS),
            item(HealthCheck.BATTERY, battery(), HealthFix.BATTERY_SETTINGS),
            // No phone tells an app the state of this switch, so the user has to look.
            if (maker.hasAutostart) HealthItem(HealthCheck.AUTOSTART, HealthResult.UNKNOWN, HealthFix.AUTOSTART_SETTINGS) else null,
            item(HealthCheck.EXACT_ALARMS, if (alarms.canBeExact()) HealthResult.OK else HealthResult.WARNING, HealthFix.ALARM_SETTINGS),
            sim(),
        )
    }

    /** Why a code would not be seen on the lock screen or above another app. Only what Android lets an app read. */
    suspend fun codesBlocked(): List<CodeBlocked> = withContext(Dispatchers.IO) {
        if (!has(AppPermission.NOTIFICATIONS)) return@withContext listOf(CodeBlocked(CodeBlock.NOTIFICATIONS))
        val manager = context.getSystemService(NotificationManager::class.java)
        val secure = context.getSystemService(KeyguardManager::class.java).isDeviceSecure
        listOfNotNull(
            channels.hidingCodes()?.let { CodeBlocked(CodeBlock.CHANNEL, it) },
            CodeBlocked(CodeBlock.LOCK_SCREEN).takeIf {
                isZero { Settings.Secure.getInt(context.contentResolver, "lock_screen_show_notifications", 1) } ||
                    secure && isZero { Settings.Secure.getInt(context.contentResolver, "lock_screen_allow_private_notifications", 1) }
            },
            CodeBlocked(CodeBlock.BANNERS).takeIf { isZero { Settings.Global.getInt(context.contentResolver, "heads_up_notifications_enabled", 1) } },
            CodeBlocked(CodeBlock.DO_NOT_DISTURB).takeIf {
                manager.currentInterruptionFilter !in setOf(NotificationManager.INTERRUPTION_FILTER_ALL, NotificationManager.INTERRUPTION_FILTER_UNKNOWN)
            },
        )
    }

    /** These settings have no public name. A phone that keeps one from apps says nothing about it. */
    private fun isZero(read: () -> Int) = runCatching(read).getOrDefault(1) == 0

    /** Tries the way of a message without sending one. It shows a real notification for a minute. */
    suspend fun selfTest(): SelfTest = withContext(Dispatchers.IO) {
        val onDisk = runCatching {
            val text = UUID.randomUUID().toString()
            // Not in the table of the messages: killed here, it would come back as a message from "Test".
            db.setNote(SELF_TEST, text)
            try { db.note(SELF_TEST) == text } finally { db.dropNote(SELF_TEST) }
        }.getOrDefault(false)
        val channel = runCatching { notifier.test() }.getOrNull()
        delay(NOTIFICATION_WAIT)
        val shown = channel != null && !channels.isOff(channel) && has(AppPermission.NOTIFICATIONS) && notifier.isShown(Notifier.TEST)
        SelfTest(onDisk, store.readable(), shown)
    }

    private fun item(check: HealthCheck, result: HealthResult, fix: HealthFix) = HealthItem(check, result, fix.takeIf { result != HealthResult.OK })

    private fun has(permission: AppPermission): Boolean = when (permission) {
        AppPermission.SMS -> listOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS).all(::granted)
        AppPermission.CONTACTS -> granted(Manifest.permission.READ_CONTACTS)
        AppPermission.PHONE_STATE -> granted(Manifest.permission.READ_PHONE_STATE)
        AppPermission.NOTIFICATIONS -> NotificationManagerCompat.from(context).areNotificationsEnabled()
        AppPermission.EXACT_ALARMS -> alarms.canBeExact()
    }

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** A channel that should ring, but the user or the phone switched it off or made it silent. */
    private fun sound(all: AppSettings): HealthResult {
        val manager = context.getSystemService(NotificationManager::class.java)
        val loud = manager.notificationChannels.filter { it.id.startsWith("new") || ":sound" in it.id }
        if (channels.isOff(channels.id(ChannelKey.New, all.notifications.vibrate))) return HealthResult.PROBLEM
        if (loud.any { it.importance == NotificationManager.IMPORTANCE_NONE }) return HealthResult.PROBLEM
        val wantsSound = all.notifications.categories.values.any { it == NotifyMode.SOUND } || loud.isNotEmpty()
        return if (wantsSound && loud.any { it.importance < NotificationManager.IMPORTANCE_DEFAULT || it.sound == null }) HealthResult.WARNING else HealthResult.OK
    }

    /** Null = this maker's own battery saving cannot be asked. */
    private fun batteryUnrestricted(): Boolean? {
        if (isRestricted()) return false
        if (context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)) return true
        return if (maker.savesHard) false else null
    }

    private fun battery(): HealthResult = when {
        isRestricted() -> HealthResult.PROBLEM
        batteryUnrestricted() == false -> HealthResult.WARNING
        // Android's normal battery saving lets messages through to the default SMS app.
        else -> HealthResult.OK
    }

    private fun isRestricted(): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        if (context.getSystemService(ActivityManager::class.java).isBackgroundRestricted) return true
        return Build.VERSION.SDK_INT >= 30 &&
            context.getSystemService(UsageStatsManager::class.java)?.appStandbyBucket == UsageStatsManager.STANDBY_BUCKET_RESTRICTED
    }

    private fun sim(): HealthItem = when {
        sims.sims.value.isNotEmpty() -> HealthItem(HealthCheck.SIM, HealthResult.OK)
        !has(AppPermission.PHONE_STATE) -> HealthItem(HealthCheck.SIM, HealthResult.UNKNOWN, HealthFix.APP_PERMISSIONS)
        else -> HealthItem(HealthCheck.SIM, HealthResult.PROBLEM)
    }

    private companion object {
        const val NOTIFICATION_WAIT = 800L
        const val SELF_TEST = "self-test"
    }
}
