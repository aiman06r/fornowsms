package com.dhananjaytech.messages.telephony.health

import android.os.Build

/** Makers whose own battery saving stops apps. `:feature:settings` knows and opens their settings pages. */
enum class PhoneMaker(private val names: Set<String>, val savesHard: Boolean, val hasAutostart: Boolean) {
    XIAOMI(setOf("xiaomi", "redmi", "poco", "blackshark"), true, true),
    OPPO(setOf("oppo", "realme", "oneplus"), true, true),
    VIVO(setOf("vivo", "iqoo"), true, true),
    HUAWEI(setOf("huawei", "honor"), true, true),
    TRANSSION(setOf("tecno", "infinix", "itel"), true, true),
    SAMSUNG(setOf("samsung"), true, false),
    OTHER(emptySet(), false, false);

    companion object {
        fun of(maker: String = Build.MANUFACTURER, brand: String = Build.BRAND): PhoneMaker =
            entries.firstOrNull { maker.lowercase() in it.names || brand.lowercase() in it.names } ?: OTHER
    }
}
