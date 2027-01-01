package com.dhananjaytech.messages.chat.talk

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.Picture
import com.dhananjaytech.messages.chat.common.rememberPicture
import com.dhananjaytech.messages.chat.common.shareFile
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.phone.mayOpenFile
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.MessagePart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One picture on the whole screen: pinch or double tap to look closer, save or share it. */
@Composable
internal fun PictureViewer(part: MessagePart, onProblem: (Int) -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val motion = AppTheme.motion
        val picture = rememberPicture(part.uri, 1600.dp)
        var zoom by remember { mutableFloatStateOf(1f) }
        var shift by remember { mutableStateOf(Offset.Zero) }
        val enter = remember { Animatable(if (motion.off) 1f else 0f) }
        LaunchedEffect(Unit) { enter.animateTo(1f, motion.fade()) }
        val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(part.mime)) { target ->
            if (target != null) scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    context.mayOpenFile(part.uri) && runCatching {
                        context.contentResolver.openInputStream(Uri.parse(part.uri))!!.use { from -> context.contentResolver.openOutputStream(target)!!.use { from.copyTo(it) } }
                    }.isSuccess
                }
                if (!saved) onProblem(R.string.chat_file_problem)
            }
        }
        var room by remember { mutableStateOf(IntSize.Zero) }
        val image = (picture as? Picture.Ready)?.image?.let { IntSize(it.width, it.height) } ?: IntSize.Zero
        LaunchedEffect(room, image) { shift = pictureShift(shift, room, image, zoom) }
        // The spot under the fingers stays under them, and the picture never leaves the screen.
        fun move(at: Offset, change: Float, pan: Offset) {
            val before = zoom
            zoom = (before * change).coerceIn(1f, 6f)
            val spot = if (at.isSpecified) at - Offset(room.width / 2f, room.height / 2f) else Offset.Zero
            val next = shift + pan + (spot - shift) * (1f - zoom / before)
            shift = pictureShift(next, room, image, zoom)
        }
        val transform = rememberTransformableState { at, change, pan, _ -> move(at, change, pan) }
        val label = stringResource(DesignR.string.common_photo)
        Box(
            Modifier.fillMaxSize().onSizeChanged { room = it }.graphicsLayer { alpha = enter.value }.drawBehind { drawRect(Color.Black) }
                .pointerInput(image) {
                    detectTapGestures(onDoubleTap = { move(it, if (zoom > 1f) 1f / zoom else 2.5f, Offset.Zero) })
                }
                .transformable(transform),
            Alignment.Center,
        ) {
            when (picture) {
                is Picture.Ready -> Image(
                    picture.image, label, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = shift.x
                        translationY = shift.y
                    },
                )
                Picture.Missing -> AppText(stringResource(R.string.chat_picture_missing), color = Color.White)
                Picture.Broken -> AppText(stringResource(R.string.chat_picture_broken), color = Color.White)
                else -> Unit
            }
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().safeDrawingPadding().padding(8.dp)) {
                ViewerButton(LineIcons.Close, stringResource(DesignR.string.common_close), onDismiss)
                Spacer(Modifier.weight(1f))
                ViewerButton(LineIcons.SaveToPhone, stringResource(DesignR.string.common_save)) {
                    runCatching { save.launch(part.name ?: "photo.${part.mime.substringAfter('/')}") }.onFailure { onProblem(R.string.chat_no_app) }
                }
                ViewerButton(LineIcons.Share, stringResource(R.string.chat_share)) { if (!context.shareFile(part.uri, part.mime)) onProblem(R.string.chat_no_app) }
            }
        }
    }
}

internal fun pictureShift(next: Offset, room: IntSize, image: IntSize, zoom: Float): Offset {
    if (image.width <= 0 || image.height <= 0) return Offset.Zero
    val fit = minOf(room.width.toFloat() / image.width, room.height.toFloat() / image.height)
    fun clamp(value: Float, size: Int, viewport: Int): Float {
        val edge = (size * fit * zoom - viewport) / 2
        return if (edge <= 0f) 0f else value.coerceIn(-edge, edge)
    }
    return Offset(clamp(next.x, image.width, room.width), clamp(next.y, image.height, room.height))
}

@Composable
private fun ViewerButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.padding(4.dp).size(48.dp).clip(CircleShape).drawBehind { drawCircle(Color.Black.copy(alpha = 0.5f)) }.tap(onClick = onClick).semantics { contentDescription = label },
        Alignment.Center,
    ) { AppIcon(icon, tint = Color.White) }
}
