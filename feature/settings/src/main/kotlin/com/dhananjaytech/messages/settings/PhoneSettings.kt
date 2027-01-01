package com.dhananjaytech.messages.settings

import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.storage.StorageManager
import android.provider.Settings
import android.provider.Telephony
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.model.CodeBlock
import com.dhananjaytech.messages.model.CodeBlocked
import com.dhananjaytech.messages.model.HealthFix

/**
 * Phone makers that stop apps in the background in their own way.
 * [screens] are their autostart pages, newest first; none is documented, so each is only tried.
 */
internal enum class PhoneMaker(private val brands: Set<String>, val steps: Int, vararg screens: Pair<String, String>) {
    XIAOMI(
        setOf("xiaomi", "redmi", "poco"), DesignR.array.common_steps_xiaomi,
        "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
    ),
    SAMSUNG(
        setOf("samsung"), DesignR.array.common_steps_samsung,
        "com.samsung.android.lool" to "com.samsung.android.sm.battery.ui.BatteryActivity",
        "com.samsung.android.lool" to "com.samsung.android.sm.ui.battery.BatteryActivity",
    ),
    VIVO(
        setOf("vivo", "iqoo"), DesignR.array.common_steps_vivo,
        "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
        "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
    ),
    OPPO(
        setOf("oppo", "realme", "oneplus"), DesignR.array.common_steps_oppo,
        "com.oplus.battery" to "com.oplus.startupapp.view.StartupAppListActivity",
        "com.oplus.safecenter" to "com.oplus.safecenter.startupapp.view.StartupAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
        "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
        "com.oneplus.security" to "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity",
    ),
    HUAWEI(
        setOf("huawei", "honor"), DesignR.array.common_steps_huawei,
        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
    ),
    TRANSSION(
        setOf("tecno", "infinix", "itel"), DesignR.array.common_steps_transsion,
        "com.transsion.phonemaster" to "com.cyin.himgr.autostart.AutoStartActivity",
    ),
    OTHER(emptySet(), DesignR.array.common_steps_other);

    val pages: List<Intent> = screens.map { (app, page) -> Intent().setComponent(ComponentName(app, page)) }

    companion object {
        fun of(maker: String, brand: String = maker): PhoneMaker =
            entries.firstOrNull { maker.lowercase() in it.brands || brand.lowercase() in it.brands } ?: OTHER

        val current: PhoneMaker get() = of(Build.MANUFACTURER.orEmpty(), Build.BRAND.orEmpty())
    }
}

/** Opens the first of [intents] that this phone has. */
internal fun Context.openFirst(intents: List<Intent>): Boolean = intents.any { intent ->
    try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        // The maker's page exists but other apps may not open it.
        false
    }
}

private fun Context.appPage() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))

/** This app's page in Android's settings, with its permissions. */
internal fun Context.openPermissions() = openFirst(listOf(appPage()))

/** The phone's own page where the user can free space. */
internal fun Context.openStorage() = openFirst(listOf(Intent(StorageManager.ACTION_MANAGE_STORAGE), Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)))

internal fun Context.openSimSettings() = openFirst(listOf(Intent(Settings.ACTION_WIRELESS_SETTINGS), Intent(Settings.ACTION_SETTINGS)))

internal fun Context.notificationPage() = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)

/** The system pages for a failed check, best first. DEFAULT_APP and REBUILD_INDEX need no page. */
internal fun Context.pagesFor(fix: HealthFix, maker: PhoneMaker = PhoneMaker.current): List<Intent> = when (fix) {
    HealthFix.APP_PERMISSIONS -> listOf(appPage())
    HealthFix.NOTIFICATION_SETTINGS -> listOf(notificationPage(), appPage())
    HealthFix.BATTERY_SETTINGS -> listOf(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appPage())
    HealthFix.AUTOSTART_SETTINGS -> maker.pages + appPage()
    HealthFix.ALARM_SETTINGS -> buildList {
        if (Build.VERSION.SDK_INT >= 31) add(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", packageName, null)))
        add(appPage())
    }
    HealthFix.DEFAULT_APP, HealthFix.REBUILD_INDEX -> emptyList()
}

/** The system pages where a code is let through again, best first. Android has no names for the pages of the lock screen. */
internal fun Context.pagesFor(blocked: CodeBlocked): List<Intent> = when (blocked.by) {
    CodeBlock.NOTIFICATIONS -> emptyList()
    // For all apps, so not on the page of this one.
    CodeBlock.BANNERS -> listOf(Intent("android.settings.NOTIFICATION_SETTINGS"))
    CodeBlock.CHANNEL -> listOf(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, blocked.channel))
    CodeBlock.LOCK_SCREEN -> listOf("LOCK_SCREEN_NOTIFICATIONS_SETTINGS", "LOCK_SCREEN_SETTINGS", "NOTIFICATION_SETTINGS").map { Intent("android.settings.$it") }
    CodeBlock.DO_NOT_DISTURB -> listOf(Intent("android.settings.ZEN_MODE_SETTINGS"), Intent(Settings.ACTION_SOUND_SETTINGS))
} + pagesFor(HealthFix.NOTIFICATION_SETTINGS)

/** Android's own question "Set Messages as your default SMS app?". Null when this device has no SMS role. */
internal fun Context.defaultAppRequest(): Intent? {
    if (Build.VERSION.SDK_INT >= 29) {
        val roles = getSystemService(RoleManager::class.java) ?: return null
        return if (roles.isRoleAvailable(RoleManager.ROLE_SMS)) roles.createRequestRoleIntent(RoleManager.ROLE_SMS) else null
    }
    @Suppress("DEPRECATION")
    return Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, packageName)
}
