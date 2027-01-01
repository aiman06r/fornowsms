package com.dhananjaytech.messages.look.theme

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import com.dhananjaytech.messages.model.settings.LookPreset
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.SettingsCodec
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject

/** Lends a theme file to the app the user picks in the share sheet. */
class LookFiles : FileProvider(R.xml.look_files)

/** A theme as text. The user's photos stay on the phone. */
internal fun themeText(look: LookSettings): String {
    val shared = look.copy(homePhoto = null, chatWallpaper = look.chatWallpaper.takeUnless { it is ChatWallpaper.Photo } ?: ChatWallpaper.None)
    return buildJsonObject {
        put("type", JsonPrimitive(ThemeType))
        put("look", SettingsCodec.json.parseToJsonElement(SettingsCodec.encodeLook(shared)))
    }.toString()
}

/**
 * The look of a theme file on top of [now], or null when the text is not a theme. What the user needs to read and feel
 * the app stays (text size and weight, money colours, motion, haptics, dark hours), and so does the app icon.
 */
internal fun themeFrom(text: String, now: LookSettings): LookSettings? {
    val root = runCatching { SettingsCodec.json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
    if (root["type"] != JsonPrimitive(ThemeType)) return null
    val look = SettingsCodec.decodeLook(root["look"]?.toString() ?: return null) ?: return null
    return look.copy(
        textScale = now.textScale, motion = now.motion, haptics = now.haptics, appIcon = now.appIcon,
        fontWeight = now.fontWeight, lineSpacing = now.lineSpacing, moneyColours = now.moneyColours, nightFrom = now.nightFrom, nightTo = now.nightTo,
        homePhoto = now.homePhoto,
        chatWallpaper = look.chatWallpaper.takeUnless { it is ChatWallpaper.Photo } ?: ChatWallpaper.None,
        cardCorner = look.cardCorner.coerceIn(0, 30), previewLines = look.previewLines.coerceIn(1, 3),
        glow = look.glow.orZero().coerceIn(0f, 2f), glass = look.glass.orZero().coerceIn(0f, 1f),
        preset = if (look.activePreset() == null) LookPreset.CUSTOM else look.preset,
    )
}

private fun Float.orZero() = if (isNaN()) 0f else this

private const val ThemeType = "messages-theme"

/** Writes the theme and opens the share sheet. False when no file could be written. */
internal suspend fun shareTheme(context: Context, look: LookSettings, title: String): Boolean {
    val uri = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(File(context.cacheDir, "theme").apply { mkdirs() }, "messages-theme.json")
            file.writeText(themeText(look))
            FileProvider.getUriForFile(context, "${context.packageName}.look.files", file)
        }.getOrNull()
    } ?: return false
    val send = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(title, uri)
    return runCatching { context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
}

/** A picked file as text; null when it cannot be read or is far too big for settings. */
internal suspend fun readText(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val bytes = ByteArray(MaxFile + 1)
            var size = 0
            while (size < bytes.size) {
                val more = input.read(bytes, size, bytes.size - size)
                if (more < 0) break
                size += more
            }
            if (size > MaxFile) null else String(bytes, 0, size)
        }
    }.getOrNull()
}

private const val MaxFile = 1024 * 1024
