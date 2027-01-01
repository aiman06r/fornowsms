package com.dhananjaytech.messages.design.component

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.core.net.toUri
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Any wallpaper of the settings, behind a chat. A photo that is gone draws nothing. */
@Composable
fun Modifier.chatBackdrop(wallpaper: ChatWallpaper): Modifier = when (wallpaper) {
    ChatWallpaper.None -> this
    is ChatWallpaper.Colour -> background(Color(wallpaper.colour))
    is ChatWallpaper.Pattern -> chatWallpaper(ChatPattern.of(wallpaper.key), wallpaper.strength)
    is ChatWallpaper.Photo -> {
        val photo by rememberPhoto(wallpaper.uri)
        val colors = AppTheme.colors
        drawBehind {
            val image = photo ?: return@drawBehind
            val scale = max(size.width / image.width, size.height / image.height)
            val fit = Size(image.width * scale, image.height * scale)
            clipRect {
                drawImage(
                    image, dstOffset = IntOffset(((size.width - fit.width) / 2).roundToInt(), ((size.height - fit.height) / 2).roundToInt()),
                    dstSize = IntSize(fit.width.roundToInt(), fit.height.roundToInt()),
                )
                // Into the page colour, so ink stays readable in light and in dark.
                drawRect(colors.background, alpha = wallpaper.dim.coerceIn(0f, 1f))
            }
        }
    }
}

/** The photo at this address, read once and not on the main thread, at most [longest] px. Null while it loads or when it is gone. */
@Composable
fun rememberPhoto(uri: String, longest: Int = 1280): State<ImageBitmap?> {
    val context = LocalContext.current
    return produceState(photos["$uri@$longest"]?.get(), uri, longest) { value = photo(context, uri, longest) }
}

/** The photos that somebody holds now. A page that comes has them in its first frame; nothing is kept only for that. */
private val photos = ConcurrentHashMap<String, WeakReference<ImageBitmap>>()

/** Reads the photo for [rememberPhoto]. Who knows that a page will come asks for it before, and holds it until the page is there. */
suspend fun photo(context: Context, uri: String, longest: Int = 1280): ImageBitmap? = photos["$uri@$longest"]?.get() ?: withContext(Dispatchers.IO) {
    runCatching { readPhoto(context.contentResolver, uri.toUri(), longest) }.getOrNull()?.asImageBitmap()?.also { photos["$uri@$longest"] = WeakReference(it) }
}

/** Reads a photo the right way up. Not for the main thread. */
fun readPhoto(resolver: ContentResolver, uri: Uri, longest: Int): Bitmap? {
    if (Build.VERSION.SDK_INT >= 28) {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val side = max(info.size.width, info.size.height)
            if (side > longest) {
                fun fit(length: Int) = (length.toLong() * longest / side).toInt().coerceAtLeast(1)
                decoder.setTargetSize(fit(info.size.width), fit(info.size.height))
            }
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val options = BitmapFactory.Options().apply {
        inSampleSize = generateSequence(1) { it * 2 }.first { max(bounds.outWidth, bounds.outHeight) / it <= longest }
    }
    val photo = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
    val turn = resolver.openInputStream(uri)?.use { turnOf(ExifInterface(it)) } ?: 0
    return if (turn == 0) photo else Bitmap.createBitmap(photo, 0, 0, photo.width, photo.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
}

private fun turnOf(exif: ExifInterface): Int = when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
    ExifInterface.ORIENTATION_ROTATE_90 -> 90
    ExifInterface.ORIENTATION_ROTATE_180 -> 180
    ExifInterface.ORIENTATION_ROTATE_270 -> 270
    else -> 0
}
