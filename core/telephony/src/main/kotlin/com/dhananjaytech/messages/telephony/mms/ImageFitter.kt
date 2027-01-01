package com.dhananjaytech.messages.telephony.mms

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.CancellationSignal
import com.dhananjaytech.messages.design.phone.mayOpenFile
import com.dhananjaytech.messages.model.Attachment
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/** The carrier's limits for one picture message. */
data class MmsLimits(val maxBytes: Int = 300 * 1024, val maxWidth: Int = 640, val maxHeight: Int = 480, val maxRecipients: Int = 20) {
    /** Carriers give the size of old phones. A larger picture is fine as long as the bytes fit. */
    val longSide: Int get() = maxOf(maxWidth, maxHeight, if (maxBytes >= 900 * 1024) 2048 else 1280)
}

class TooLargeException : Exception("does not fit into one picture message")

/** The app that keeps the attachments, such as a cloud, did not give them in time. */
class TooSlowException : Exception("the attachments did not come in time")

/** Makes photos small enough for the carrier. The place and the camera of a picture and the place of a video are not sent. */
class ImageFitter(private val context: Context) {
    /** For all attachments of one message together. */
    internal var patience = 60_000L

    /** With the signal, a cloud app that is still fetching the file hears that nobody waits any more. */
    internal var opens: (Uri, CancellationSignal) -> InputStream? = { uri, stop -> context.contentResolver.openAssetFileDescriptor(uri, "r", stop)?.createInputStream() }

    /**
     * [fit], but nobody waits longer than [patience]. Reading cannot be interrupted, so it has a thread of its own: after the
     * limit its file is closed, and what it still brings goes nowhere.
     */
    suspend fun fitInTime(attachments: List<Attachment>, textBytes: Int, limits: MmsLimits): List<PduPart> {
        if (attachments.isEmpty()) return fit(attachments, textBytes, limits)
        val stop = CancellationSignal()
        val work = CoroutineScope(Dispatchers.IO).async { runCatching { fit(attachments, textBytes, limits, stop) } }
        try {
            return (withTimeoutOrNull(patience) { work.await() } ?: throw TooSlowException()).getOrThrow()
        } finally {
            if (!work.isCompleted) stop.cancel()
        }
    }

    /** [textBytes] = size of the text that goes along. */
    fun fit(attachments: List<Attachment>, textBytes: Int, limits: MmsLimits, stop: CancellationSignal = CancellationSignal()): List<PduPart> {
        val budget = limits.maxBytes - textBytes - OVERHEAD - attachments.size * PER_PART
        val sources = attachments.map { Source(it, read(it, limits.maxBytes, stop)) }
        // Videos, sound and contact cards keep their size.
        sources.forEach { source -> if (source.fixed) source.bytes?.let(VideoCleaner::clean) }
        var left = budget - sources.filter { it.fixed }.sumOf { it.size }
        if (left < 0) throw TooLargeException()
        val done = HashMap<Source, Photo>()
        // Small pictures first: what they do not need is left for the big ones.
        val photos = sources.filter { !it.fixed }.sortedBy { it.size }
        photos.forEachIndexed { i, source ->
            val share = left / (photos.size - i)
            val data = shrink(source, share, limits.longSide, stop) ?: throw TooLargeException()
            left -= data.bytes.size
            done[source] = data
        }
        return sources.mapIndexed { i, source ->
            val photo = done[source]
            val mime = photo?.mime ?: source.attachment.mime
            val name = "part$i." + extension(mime)
            PduPart(mime, photo?.bytes ?: source.bytes!!, name = source.attachment.name?.takeIf { photo == null } ?: name, contentId = "part$i", contentLocation = name)
        }
    }

    private class Photo(val bytes: ByteArray, val mime: String)

    private class Source(val attachment: Attachment, val bytes: ByteArray?) {
        val mime = attachment.mime.lowercase()
        val fixed = !mime.startsWith("image/")
        val size get() = bytes?.size ?: Int.MAX_VALUE
        /** Moving pictures and drawings with clear areas stay what they are when they fit. */
        val keepsFormat = mime == "image/gif" || mime == "image/png"
    }

    /** A photo may be far larger than the limit, so it is not read whole. Anything else over the limit cannot be sent. */
    private fun read(attachment: Attachment, max: Int, stop: CancellationSignal): ByteArray? {
        val photo = attachment.mime.startsWith("image/", ignoreCase = true)
        open(attachment, stop).use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) return out.toByteArray()
                out.write(buffer, 0, count)
                if (out.size() > max) { if (photo) return null else throw TooLargeException() }
            }
        }
    }

    private fun open(attachment: Attachment, stop: CancellationSignal): InputStream {
        stop.throwIfCanceled()
        val uri = Uri.parse(attachment.uri)
        if (!mayOpen(uri) || !context.mayOpenFile(attachment.uri)) throw IOException("not an attachment")
        val input = opens(uri, stop) ?: throw IOException("attachment cannot be opened")
        // Closes it at once when the time was over before it opened.
        stop.setOnCancelListener { runCatching { input.close() } }
        return input
    }

    /**
     * We open it with the rights of this app, so another app could name one of our private files. Only `content:`, and of
     * our own files only those that were made for a message: the camera's photo, a contact card, the pictures of a draft.
     */
    private fun mayOpen(uri: Uri): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return false
        // "0@name" is the same provider, named with the number of the phone's user.
        val provider = uri.authority?.substringAfterLast('@').orEmpty()
        if (provider.isEmpty()) return false
        if (provider in OWN.map { context.packageName + it }) return true
        return context.packageManager.resolveContentProvider(provider, 0)?.packageName != context.packageName
    }

    private fun shrink(source: Source, share: Int, longSide: Int, stop: CancellationSignal): Photo? {
        if (source.keepsFormat && source.size <= share) PictureCleaner.clean(source.bytes!!, source.mime)?.let { return Photo(it, source.mime) }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(source.attachment, stop).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) throw IOException("picture cannot be read")
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (inSampleSize * 2) >= longSide) inSampleSize *= 2
        }
        var picture = open(source.attachment, stop).use { BitmapFactory.decodeStream(it, null, options) } ?: throw IOException("picture cannot be read")
        picture = picture.prepared(turn(source.attachment, stop), longSide)
        while (true) {
            for (quality in QUALITIES) {
                val data = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
                if (data.size <= share) return Photo(data, "image/jpeg")
            }
            if (maxOf(picture.width, picture.height) <= SMALLEST) return null
            picture = Bitmap.createScaledBitmap(picture, (picture.width * 0.75f).toInt().coerceAtLeast(1), (picture.height * 0.75f).toInt().coerceAtLeast(1), true)
        }
    }

    /** Turned upright, not larger than [longSide], on white where it was clear. */
    private fun Bitmap.prepared(degrees: Int, longSide: Int): Bitmap {
        val scale = minOf(1f, longSide.toFloat() / maxOf(width, height))
        val matrix = Matrix().apply { postScale(scale, scale); postRotate(degrees.toFloat()) }
        val turned = if (scale < 1f || degrees != 0) Bitmap.createBitmap(this, 0, 0, width, height, matrix, true) else this
        if (!turned.hasAlpha()) return turned
        return Bitmap.createBitmap(turned.width, turned.height, Bitmap.Config.ARGB_8888).also {
            Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(turned, 0f, 0f, null) }
        }
    }

    private fun turn(attachment: Attachment, stop: CancellationSignal): Int = runCatching {
        when (open(attachment, stop).use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }) {
            ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSPOSE -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSVERSE -> 270
            else -> 0
        }
    }.getOrDefault(0)

    private fun extension(mime: String) = when (mime) {
        "image/jpeg" -> "jpg"
        "text/x-vcard" -> "vcf"
        "video/3gpp" -> "3gp"
        "audio/mpeg" -> "mp3"
        else -> mime.substringAfter('/').filter { it.isLetterOrDigit() }.take(5).ifEmpty { "bin" }
    }

    private companion object {
        /** `ChatFiles` of :feature:chat and our [TelephonyFiles]. */
        val OWN = listOf(".chat.files", ".telephony.files")
        val QUALITIES = intArrayOf(88, 75, 62, 50)
        const val SMALLEST = 240
        /** Headers and the layout file. */
        const val OVERHEAD = 2_048
        const val PER_PART = 256
    }
}
