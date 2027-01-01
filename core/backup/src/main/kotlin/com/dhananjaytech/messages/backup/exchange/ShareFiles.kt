package com.dhananjaytech.messages.backup.exchange

import com.dhananjaytech.messages.backup.appdata.AppContent
import com.dhananjaytech.messages.backup.format.backupJson
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import com.dhananjaytech.messages.model.settings.LookPreset
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.SettingsCodec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The look of the app, safe to give to anybody: no chat, name, number or photo is in it. */
object ThemeFile {
    const val MIME = "application/json"
    private const val FORMAT = "messages-theme"
    private const val VERSION = 1
    const val MAX_SIZE = 64 * 1024

    fun encode(look: LookSettings): String = JsonObject(
        mapOf(
            "format" to JsonPrimitive(FORMAT),
            "version" to JsonPrimitive(VERSION),
            "look" to backupJson.parseToJsonElement(SettingsCodec.encodeLook(look.withoutPhoto())),
        ),
    ).toString()

    /** Null when it is not a theme file. The values are brought into the range that the app can draw. */
    fun decode(text: String): LookSettings? {
        if (text.length > MAX_SIZE) return null
        val root = runCatching { backupJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        val version = runCatching { root["version"]?.jsonPrimitive?.content?.toInt() }.getOrNull()
        val format = runCatching { root["format"]?.jsonPrimitive?.content }.getOrNull()
        if (format != FORMAT || version == null || version !in 1..VERSION) return null
        val look = root["look"]?.toString()?.let(SettingsCodec::decodeLook) ?: return null
        fun Float.inside(from: Float, to: Float, normal: Float) = if (isFinite()) coerceIn(from, to) else normal
        return look.withoutPhoto().copy(
            preset = LookPreset.CUSTOM,
            textScale = look.textScale.inside(0.85f, 2f, 1f),
            glass = look.glass.inside(0f, 1f, 0.7f),
            previewLines = look.previewLines.coerceIn(1, 3),
            motion = look.motion.copy(speed = look.motion.speed.inside(0.25f, 4f, 1f)),
        )
    }

    private fun LookSettings.withoutPhoto() = if (chatWallpaper is ChatWallpaper.Photo) copy(chatWallpaper = ChatWallpaper.None) else this
}

/** All settings with tabs, rules and the block list, for another phone. It can hold numbers and names: private. */
@Serializable
internal data class SettingsFile(val format: String, val version: Int, val parts: Map<String, JsonElement>) {
    companion object {
        private const val FORMAT = "messages-settings"
        const val MAX_SIZE = 16 * 1024 * 1024

        fun encode(parts: Map<String, String>): String =
            backupJson.encodeToString(serializer(), SettingsFile(FORMAT, 1, parts.mapValues { backupJson.parseToJsonElement(it.value) }))

        fun decode(text: String): Map<String, String>? {
            val root = runCatching { backupJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
            if ("format" !in root) return decodeOld(root, text)
            return runCatching { backupJson.decodeFromJsonElement(serializer(), root) }.getOrNull()
                ?.takeIf { it.format == FORMAT && it.version == 1 }?.parts?.mapValues { it.value.toString() }
        }

        /**
         * The file that Developer options wrote up to version 0.3.1: the settings as this app stores them, with the tabs,
         * rules and the block list under "organiser". Without "settings" nothing was changed in that app.
         */
        private fun decodeOld(root: JsonObject, text: String): Map<String, String>? {
            if ("version" !in root || ("settings" !in root && (root.keys - "version" - "organiser").isNotEmpty())) return null
            val organiser = root["organiser"] as? JsonObject
            return mapOf(AppContent.SETTINGS to text) +
                listOf(AppContent.CATEGORIES, AppContent.RULES, AppContent.BLOCKS).mapNotNull { name -> organiser?.get(name)?.let { name to it.toString() } }
        }
    }
}
