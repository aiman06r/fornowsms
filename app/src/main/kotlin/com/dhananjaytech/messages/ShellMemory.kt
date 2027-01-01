package com.dhananjaytech.messages

import android.app.Activity
import android.app.LocaleManager
import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.LocaleList
import android.view.WindowManager
import com.dhananjaytech.messages.model.settings.AppIcon
import com.dhananjaytech.messages.model.settings.ThemeMode
import java.util.Locale

/**
 * The few things the shell must know before the settings are read: the background colour of the last run,
 * so the window never starts white, and what it last told Android about night mode and the launcher icon.
 */
internal object ShellMemory {
    private const val FILE = "shell"
    private const val BACKGROUND = "background"
    private const val NIGHT = "night"
    private const val ICON = "icon"
    private const val LANGUAGE = "language"

    private fun Context.memory() = getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Call before `super.onCreate`. */
    fun paintWindow(activity: Activity) {
        val colour = activity.memory().getInt(BACKGROUND, 0)
        if (colour != 0) activity.window.setBackgroundDrawable(ColorDrawable(colour))
    }

    fun background(activity: Activity, colour: Int) {
        activity.window.setBackgroundDrawable(ColorDrawable(colour))
        if (activity.memory().getInt(BACKGROUND, 0) != colour) activity.memory().edit().putInt(BACKGROUND, colour).apply()
    }

    /** From Android 12 the system's own start window follows the app's light or dark choice, not only the phone's. */
    fun nightMode(context: Context, mode: ThemeMode) {
        if (Build.VERSION.SDK_INT < 31 || context.memory().getString(NIGHT, ThemeMode.AUTO.name) == mode.name) return
        val night = when (mode) {
            ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
            ThemeMode.DARK, ThemeMode.BLACK -> UiModeManager.MODE_NIGHT_YES
            ThemeMode.AUTO -> UiModeManager.MODE_NIGHT_AUTO // = the phone's choice
        }
        context.getSystemService(UiModeManager::class.java).setApplicationNightMode(night)
        context.memory().edit().putString(NIGHT, mode.name).apply()
    }

    /** What [hideInRecents] last told Android. */
    var recentsHidden = false
        private set

    /**
     * With [hide] the recent-apps view shows an empty card. From Android 13 only that view is told, so the user can
     * still take a screenshot; before that the only way also blocks screenshots.
     */
    fun hideInRecents(activity: Activity, hide: Boolean) {
        if (Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(!hide)
        else activity.window.setFlags(if (hide) WindowManager.LayoutParams.FLAG_SECURE else 0, WindowManager.LayoutParams.FLAG_SECURE)
        recentsHidden = hide
    }

    /**
     * Each launcher icon is an alias of MainActivity in the manifest: `.icon.VIOLET` and so on. Exactly one is on.
     * Android may close the app when the icon changes, so this runs when the app leaves the screen, never while it is used.
     */
    fun launcherIcon(context: Context, icon: AppIcon) {
        if (context.memory().getString(ICON, AppIcon.VIOLET.name) == icon.name) return
        val packages = context.packageManager
        // Turn the new one on first, so there is never a moment without an icon.
        for (each in listOf(icon) + (AppIcon.entries - icon)) {
            packages.setComponentEnabledSetting(
                ComponentName(context, "com.dhananjaytech.messages.icon.${each.name}"),
                if (each == icon) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
        context.memory().edit().putString(ICON, icon.name).apply()
    }

    /**
     * [tag] null = the phone's language. From Android 13 the system keeps the choice and shows it in its own settings,
     * so it is only told when our setting changes. Before that the activity wraps its own context: see [localized].
     * The screen itself changes at once through `InLanguage`, so nothing restarts here.
     */
    fun language(activity: Activity, tag: String?) {
        if (activity.memory().getString(LANGUAGE, null) == tag) return
        activity.memory().edit().putString(LANGUAGE, tag).commit()
        if (Build.VERSION.SDK_INT >= 33) {
            activity.getSystemService(LocaleManager::class.java).applicationLocales =
                if (tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(indian(tag))
        }
    }

    /** For `attachBaseContext` on Android 8 to 12. */
    fun localized(base: Context): Context {
        val tag = if (Build.VERSION.SDK_INT >= 33) null else base.memory().getString(LANGUAGE, null)
        tag ?: return base
        return base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(indian(tag))) })
    }

    /** India's formats with the digits 0 to 9: Marathi and Bengali would write their own digits in amounts and codes. */
    private fun indian(tag: String) = "$tag-IN-u-nu-latn"
}
