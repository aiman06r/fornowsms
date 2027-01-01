package com.dhananjaytech.messages.data.index

import android.content.Context
import android.telephony.TelephonyManager

/** The country of a phone number that is written without "+": from the SIM, else the network, else the last one known, else the phone's language settings. */
class Region(private val context: Context) {
    // Kept, because without it a chat would split in two while the SIM is out.
    private val saved by lazy { context.getSharedPreferences("region", Context.MODE_PRIVATE) }

    private class Asked(val code: String, val at: Long)
    @Volatile private var asked: Asked? = null

    /** A long read asks for each message, and each time Android's phone service would have to answer. */
    fun now(): String {
        val last = asked
        val time = System.nanoTime()
        return if (last != null && time - last.at < GOOD) last.code else look().also { asked = Asked(it, time) }
    }

    private fun look(): String {
        val phone = context.getSystemService(TelephonyManager::class.java)
        val found = code(phone?.simCountryIso) ?: code(phone?.networkCountryIso)
        val last = saved.getString(KEY, null)
        if (found == null) return last ?: code(context.resources.configuration.locales[0].country) ?: UNKNOWN
        if (found != last) saved.edit().putString(KEY, found).apply()
        return found
    }

    private fun code(text: String?) = text?.uppercase()?.takeIf { it.length == 2 }

    private companion object { const val GOOD = 2_000_000_000L; const val KEY = "country"; const val UNKNOWN = "ZZ" }
}
