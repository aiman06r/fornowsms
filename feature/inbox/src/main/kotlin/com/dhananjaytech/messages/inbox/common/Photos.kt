package com.dhananjaytech.messages.inbox.common

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Small contact photos in memory, so a row that scrolls back has its face in the first frame. */
private val photos = LruCache<String, ImageBitmap>(120)

/** The contact photo at [uri], or null until it is read. Decoded small and in the background. */
@Composable
internal fun rememberPhoto(uri: String?): ImageBitmap? {
    if (uri == null) return null
    val context = LocalContext.current.applicationContext
    val photo by produceState(photos.get(uri), uri) {
        if (value == null) value = withContext(Dispatchers.IO) { runCatching { context.decode(uri) }.getOrNull() }?.also { photos.put(uri, it) }
    }
    return photo
}

private fun Context.decode(uri: String): ImageBitmap? {
    val source = Uri.parse(uri)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    contentResolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val options = BitmapFactory.Options().apply { inSampleSize = (minOf(bounds.outWidth, bounds.outHeight) / 144).coerceAtLeast(1) }
    return contentResolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, options) }?.asImageBitmap()
}
