package com.dhananjaytech.messages.chat.common

import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.Avatar
import com.dhananjaytech.messages.design.component.personColor
import com.dhananjaytech.messages.design.phone.mayOpenFile
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.Participant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

/** A picture that is being read from the phone. */
internal sealed interface Picture {
    data object Loading : Picture
    data object Broken : Picture

    /** The part is there without its file: a backup that was made without pictures. A later restore can fill it. */
    data object Missing : Picture
    data class Ready(val image: ImageBitmap) : Picture
}

private val cache = object : LruCache<String, ImageBitmap>((Runtime.getRuntime().maxMemory() / 12).toInt()) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

/** The picture at [uri], made small enough for [longest]. Null for no picture. [attempt] changes to try again. */
@Composable
internal fun rememberPicture(uri: String?, longest: Dp, video: Boolean = false, attempt: Int = 0): Picture? {
    if (uri == null) return null
    val context = LocalContext.current.applicationContext
    val pixels = with(LocalDensity.current) { longest.roundToPx() }
    val key = "$uri@$pixels"
    var changes by remember(key) { mutableIntStateOf(0) }
    var picture by remember(key) { mutableStateOf<Picture>(cache.get(key)?.let { Picture.Ready(it) } ?: Picture.Loading) }
    LaunchedEffect(key, attempt, changes) {
        if (picture is Picture.Ready) return@LaunchedEffect
        picture = withContext(Dispatchers.IO) {
            if (!context.mayOpenFile(uri)) return@withContext Picture.Broken
            try {
                val image = (if (video) frame(context, uri, pixels) else decode(context, uri, pixels))?.asImageBitmap()
                if (image != null) Picture.Ready(image).also { cache.put(key, image) } else noPicture(context, uri)
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (_: Exception) {
                noPicture(context, uri)
            } catch (_: OutOfMemoryError) {
                Picture.Broken
            }
        }
    }
    if (picture is Picture.Missing) {
        DisposableEffect(key) {
            val watch = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) { changes++ }
            }
            context.contentResolver.registerContentObserver(Uri.parse(uri), false, watch)
            onDispose { context.contentResolver.unregisterContentObserver(watch) }
        }
    }
    return picture
}

/** The size of a person's photo in the header of a chat. */
internal val HeaderPhoto = 36.dp

/** Reads the photo of the header before the chat is there. */
internal suspend fun readPhotoOf(chat: Conversation, context: Context, pixels: Int) {
    val uri = chat.participants.singleOrNull()?.photoUri ?: return
    val key = "$uri@$pixels"
    if (cache.get(key) == null) withContext(Dispatchers.IO) { runCatching { decode(context, uri, pixels)?.asImageBitmap()?.let { cache.put(key, it) } } }
}

private fun noPicture(context: Context, uri: String): Picture {
    val empty = context.mayOpenFile(uri) && runCatching { context.contentResolver.openInputStream(Uri.parse(uri))?.use { it.read() < 0 } }.getOrNull() == true
    return if (empty) Picture.Missing else Picture.Broken
}

private fun decode(context: Context, uri: String, longest: Int): Bitmap? {
    val source = Uri.parse(uri)
    if (Build.VERSION.SDK_INT >= 28) {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, source)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(sample(info.size.width, info.size.height, longest))
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0) return null
    check(context.mayOpenFile(uri))
    val options = BitmapFactory.Options().apply { inSampleSize = sample(bounds.outWidth, bounds.outHeight, longest) }
    return context.contentResolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, options) }
}

private fun sample(width: Int, height: Int, longest: Int): Int {
    var by = 1
    while (max(width, height) / (by * 2) >= longest) by *= 2
    return by
}

private fun frame(context: Context, uri: String, longest: Int): Bitmap? {
    val source = Uri.parse(uri)
    if (Build.VERSION.SDK_INT >= 29) {
        runCatching { return context.contentResolver.loadThumbnail(source, Size(longest, longest), null) }
    }
    check(context.mayOpenFile(uri))
    val reader = MediaMetadataRetriever()
    return try {
        reader.setDataSource(context, source)
        reader.frameAtTime
    } finally {
        reader.release()
    }
}

@Composable
internal fun PersonAvatar(person: Participant, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val photo = rememberPicture(person.photoUri, size) as? Picture.Ready
    val name = person.name ?: person.address
    Avatar(name, modifier, size, photo?.image)
}

@Composable
internal fun ChatAvatar(chat: Conversation, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val photo = rememberPicture(chat.participants.singleOrNull()?.photoUri, size) as? Picture.Ready
    Avatar(chat.title, modifier, size, photo?.image, group = chat.kind == ConversationKind.GROUP, color = personColor(chat.title))
}
