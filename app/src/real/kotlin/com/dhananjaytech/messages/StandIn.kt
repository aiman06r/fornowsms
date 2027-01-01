package com.dhananjaytech.messages

import android.content.Context
import com.dhananjaytech.messages.data.provider.SmsAccess
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.SystemRepository

/**
 * The build type "phone" only (`app/build.gradle.kts`): invented messages in the app's own files stand in for the
 * messages of the phone, so the speed of the app can be measured on a real phone without the SMS role and without any
 * access to that phone's messages or contacts. `standIn(app)` gives null in every other build: `src/noStandIn`.
 */
internal interface StandIn {
    /** `:core:data` asks this for Android's SMS store and for the contacts. */
    val context: Context
    val access: SmsAccess
    /** Role and permissions as on a phone where everything is allowed. */
    fun system(real: SystemRepository): SystemRepository
    /** After the settings are read. */
    suspend fun settled(settings: SettingsRepository)
}
