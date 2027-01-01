package com.dhananjaytech.messages.design.icon

import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.imageResource

/** 83 KB each, so at most 2 MB. Android holds them only until the next garbage collection. */
private val pictures = LruCache<CategoryIcon, ImageBitmap>(24)

/** The picture of a category, read from its file one time and not again for each row that comes onto the screen. */
@Composable
internal fun picture(category: CategoryIcon): Painter {
    val resources = LocalResources.current
    return remember(category) { BitmapPainter(pictures[category] ?: ImageBitmap.imageResource(resources, category.image).also { pictures.put(category, it) }) }
}
