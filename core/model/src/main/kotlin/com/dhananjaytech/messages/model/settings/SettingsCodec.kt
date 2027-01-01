package com.dhananjaytech.messages.model.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Settings on disk: `{"version": 1, "settings": {...}}`. Only values that differ from the default are written. Unknown keys are ignored and missing keys take their
 * default, so adding a setting needs no migration. A migration is needed only to rename or reshape a key.
 */
object SettingsCodec {
    const val VERSION = 1

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        coerceInputValues = true // an enum value this app version does not know becomes the default
    }

    /** `migrations[n]` turns the "settings" object of version n into version n + 1. */
    private val migrations: Map<Int, (JsonObject) -> JsonObject> = emptyMap()

    @Serializable
    private data class SettingsFile(val version: Int, val settings: AppSettings = AppSettings())

    fun encode(settings: AppSettings): String = json.encodeToString(SettingsFile.serializer(), SettingsFile(VERSION, settings))

    /** Never throws: a broken or newer file gives null, and the caller keeps what it has. */
    fun decode(text: String): AppSettings? = runCatching {
        val root = json.parseToJsonElement(text).jsonObject
        var version = root["version"]?.jsonPrimitive?.int ?: 1
        if (version > VERSION) return null
        var settings: JsonElement = root["settings"] ?: JsonObject(emptyMap())
        while (version < VERSION) {
            settings = migrations.getValue(version)(settings.jsonObject)
            version++
        }
        val decoded = json.decodeFromJsonElement<AppSettings>(settings)
        decoded.copy(home = decoded.home.complete())
    }.getOrNull()

    /** A theme file holds only the look. */
    fun encodeLook(look: LookSettings): String = json.encodeToString(LookSettings.serializer(), look)

    fun decodeLook(text: String): LookSettings? = runCatching { json.decodeFromString(LookSettings.serializer(), text) }.getOrNull()
}
