package com.dhananjaytech.messages.start

import android.app.AppOpsManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.provider.Telephony
import androidx.annotation.ArrayRes
import com.dhananjaytech.messages.design.R as DesignR

/** The SMS app that was the default when first start opened. */
internal enum class PreviousApp { NONE, GOOGLE_MESSAGES, SMS_ORGANIZER, OTHER }

/** A screen outside the app that a step opens. */
internal enum class SystemPage { GOOGLE_MESSAGES, APP_INFO, NOTIFICATIONS, BATTERY }

/**
 * Phone makers that stop apps in the background in their own way. [steps] are the lines the battery step shows;
 * [screens] are the makers' own pages, newest first. None is documented, so each is only tried.
 * The same list and the same words as the check page of Settings.
 */
internal enum class Maker(private val brands: Set<String>, @param:ArrayRes val steps: Int, vararg val screens: Pair<String, String>) {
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

    companion object {
        fun of(maker: String, brand: String = maker): Maker =
            entries.firstOrNull { maker.lowercase() in it.brands || brand.lowercase() in it.brands } ?: OTHER
    }
}

/** What first start must know about the phone and cannot get from the repositories. A test passes its own. */
internal interface StartEnvironment {
    val sdk: Int
    val previous: PreviousApp
    val maker: Maker

    /** Android blocks the SMS role for an app installed from a file until the user allows restricted settings. */
    fun restrictedSettingsBlock(): Boolean
}

internal class AndroidStartEnvironment(context: Context) : StartEnvironment {
    private val app = context.applicationContext ?: context
    override val sdk: Int = Build.VERSION.SDK_INT
    override val maker: Maker = Maker.of(Build.MANUFACTURER.orEmpty(), Build.BRAND.orEmpty())

    // Read once, before the role changes hands.
    override val previous: PreviousApp = when (runCatching { Telephony.Sms.getDefaultSmsPackage(app) }.getOrNull()) {
        null, app.packageName -> if (installed(ORGANIZER)) PreviousApp.SMS_ORGANIZER else PreviousApp.NONE
        GOOGLE -> PreviousApp.GOOGLE_MESSAGES
        ORGANIZER -> PreviousApp.SMS_ORGANIZER
        else -> if (installed(ORGANIZER)) PreviousApp.SMS_ORGANIZER else PreviousApp.OTHER
    }

    private fun installed(name: String): Boolean = runCatching { app.packageManager.getPackageInfo(name, 0) }.isSuccess

    override fun restrictedSettingsBlock(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        val fromFile = runCatching {
            when (app.packageManager.getInstallSourceInfo(app.packageName).packageSource) {
                PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE, PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE -> true
                else -> false
            }
        }.getOrDefault(false)
        if (!fromFile) return false
        // The op is "allowed" once the user has tapped "Allow restricted settings" in App info.
        return runCatching {
            val ops = app.getSystemService(AppOpsManager::class.java)
            ops.unsafeCheckOpNoThrow(RESTRICTED_OP, Process.myUid(), app.packageName) != AppOpsManager.MODE_ALLOWED
        }.getOrDefault(true)
    }

    private companion object {
        const val GOOGLE = "com.google.android.apps.messaging"
        const val ORGANIZER = "com.microsoft.android.smsorganizer"
        const val RESTRICTED_OP = "android:access_restricted_settings"
    }
}

/** The intents of first start. Each list is tried in order; the first screen that exists opens. */
internal class StartIntents(private val context: Context, private val maker: Maker) {
    private val name: String = context.packageName
    private val self: Uri = Uri.fromParts("package", name, null)

    fun role(): Intent {
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = context.getSystemService(RoleManager::class.java)
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_SMS)) return roles.createRequestRoleIntent(RoleManager.ROLE_SMS)
        }
        return Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, name)
    }

    fun page(page: SystemPage): List<Intent> = when (page) {
        SystemPage.GOOGLE_MESSAGES -> listOfNotNull(
            context.packageManager.getLaunchIntentForPackage("com.google.android.apps.messaging"),
        )
        SystemPage.APP_INFO -> listOf(appInfo())
        SystemPage.NOTIFICATIONS -> listOf(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, name),
            appInfo(),
        )
        // The maker's own page where one is known, else App info, which the steps on the page name. Never a list of all apps.
        SystemPage.BATTERY -> maker.screens.map { (app, page) -> Intent().setClassName(app, page).putExtra("package_name", name) } + appInfo()
    }

    private fun appInfo() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, self)
}

/** For tests and pictures: a phone that needs no special help. */
internal class PlainEnvironment(
    override val previous: PreviousApp = PreviousApp.SMS_ORGANIZER,
    override val sdk: Int = 36,
    private val restricted: Boolean = false,
    override val maker: Maker = Maker.OTHER,
) : StartEnvironment {
    override fun restrictedSettingsBlock(): Boolean = restricted
}
