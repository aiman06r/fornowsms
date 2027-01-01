package com.dhananjaytech.messages.telephony.notify

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.LruCache
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.IconCompat
import com.dhananjaytech.messages.design.phone.mayOpenFile
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.MessagePart
import java.io.File

/** Photos for notifications. Android's notification area cannot read contacts or the SMS store, so it gets small copies. */
class Pictures(private val context: Context) {
    private class Kept(val icon: IconCompat, val at: Long)

    /** By address of the photo. Android keeps the address when the photo changes, so an entry lives only for some minutes. */
    private val faces = LruCache<String, Kept>(16)

    fun contact(chat: Conversation, address: String?): IconCompat? {
        val photo = (chat.participants.firstOrNull { it.address == address } ?: chat.participants.singleOrNull())?.photoUri ?: return null
        faces.get(photo)?.takeIf { SystemClock.elapsedRealtime() - it.at < FACE_LIFE }?.let { return it.icon }
        return runCatching {
            val picture = context.contentResolver.openInputStream(Uri.parse(photo))?.use { BitmapFactory.decodeStream(it) } ?: return null
            IconCompat.createWithBitmap(round(picture)).also { faces.put(photo, Kept(it, SystemClock.elapsedRealtime())) }
        }.getOrNull()
    }

    /** Type and address of a small copy, or null when it cannot be read. */
    fun shareable(part: MessagePart): Pair<String, Uri>? = runCatching {
        val folder = File(context.cacheDir, "shown").apply { mkdirs() }
        folder.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > DAY }?.forEach { it.delete() }
        val file = File(folder, part.uri.hashCode().toUInt().toString(16) + ".jpg")
        if (!file.exists()) {
            if (!context.mayOpenFile(part.uri)) return null
            val source = Uri.parse(part.uri)
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, size) }
            if (size.outWidth <= 0) return null
            if (!context.mayOpenFile(part.uri)) return null
            val options = BitmapFactory.Options().apply { inSampleSize = (maxOf(size.outWidth, size.outHeight) / LONG_SIDE).coerceAtLeast(1) }
            val picture = context.contentResolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
            // A kill in the middle must not leave half a picture under the final name.
            val half = File(folder, file.name + ".part")
            half.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            if (!half.renameTo(file)) return null
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.telephony.files", file)
        // Later versions give this right themselves.
        if (Build.VERSION.SDK_INT < 28) context.grantUriPermission("com.android.systemui", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        "image/jpeg" to uri
    }.getOrNull()

    private fun round(picture: Bitmap): Bitmap {
        val side = minOf(picture.width, picture.height)
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val square = Bitmap.createBitmap(picture, (picture.width - side) / 2, (picture.height - side) / 2, side, side)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(square, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        Canvas(out).drawCircle(side / 2f, side / 2f, side / 2f, paint)
        return out
    }

    private companion object {
        const val LONG_SIDE = 800
        const val DAY = 86_400_000L
        const val FACE_LIFE = 600_000L
    }
}
