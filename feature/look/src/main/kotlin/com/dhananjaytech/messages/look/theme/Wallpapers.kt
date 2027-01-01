package com.dhananjaytech.messages.look.theme

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.net.toUri
import com.dhananjaytech.messages.design.component.readPhoto
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The user's photos live in the app's own folder, so they stay when the gallery picture is deleted. */
internal object WallpaperFiles {
    private fun folder(context: Context) = File(context.filesDir, "wallpapers")

    /** Copies a picked photo, at most 2048 px, and gives the address for the settings. Null = it could not be read. */
    suspend fun keep(context: Context, picked: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val photo = readPhoto(context.contentResolver, picked, 2048) ?: return@runCatching null
            val file = File(folder(context).apply { mkdirs() }, "${System.currentTimeMillis()}.jpg")
            file.outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            Uri.fromFile(file).toString()
        }.getOrNull()
    }

    /** The colours of a kept photo. Null = it could not be read. */
    suspend fun colours(context: Context, uri: String): PhotoColours? = withContext(Dispatchers.IO) {
        runCatching {
            readPhoto(context.contentResolver, uri.toUri(), 96)?.let { small ->
                val pixels = IntArray(small.width * small.height)
                small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
                photoColours(pixels)
            }
        }.getOrNull()
    }

    /** Deletes copies that no setting uses any more. */
    suspend fun tidy(context: Context, settings: AppSettings) = withContext(Dispatchers.IO) {
        val used = ((settings.savedThemes.map { it.look } + settings.look).flatMap { listOf(it.chatWallpaper, it.homePhoto) } + settings.chats.values.map { it.look?.wallpaper })
            .filterIsInstance<ChatWallpaper.Photo>().map { it.uri.toUri().lastPathSegment }.toSet()
        // A day of grace, so Undo still finds its photo.
        val old = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        folder(context).listFiles()?.filter { it.name !in used && it.lastModified() < old }?.forEach { it.delete() }
        Unit
    }
}
