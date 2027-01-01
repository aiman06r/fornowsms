package com.dhananjaytech.messages.chat.talk

import android.content.Context
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.Picture
import com.dhananjaytech.messages.chat.common.openFile
import com.dhananjaytech.messages.chat.common.rememberPicture
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.Avatar
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.phone.mayOpenFile
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.MessagePart
import com.dhananjaytech.messages.model.MmsWaiting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val MessagePart.isImage: Boolean get() = mime.startsWith("image/")
internal val MessagePart.isVideo: Boolean get() = mime.startsWith("video/")

internal val MessagePart.isCard: Boolean get() = mime.contains("vcard", ignoreCase = true)

/** Opens a file in the app that fits it; a contact card goes to the phone's contacts. */
internal fun Context.openPart(part: MessagePart): Boolean = openFile(part.uri, if (part.isCard) "text/x-vcard" else part.mime)

/** The line "FN:Dev Patil" of a contact card. Null when it cannot be read. */
private fun Context.nameOnCard(uri: String): String? = runCatching {
    if (!mayOpenFile(uri)) return null
    contentResolver.openInputStream(Uri.parse(uri))?.bufferedReader()?.useLines { lines ->
        lines.take(40).firstOrNull { it.startsWith("FN", ignoreCase = true) && ':' in it && "QUOTED-PRINTABLE" !in it }?.substringAfter(':')?.trim()?.ifEmpty { null }
    }
}.getOrNull()

/** Parts a person can see. The layout file and the text of an MMS are not among them. */
internal fun List<MessagePart>.visible(): List<MessagePart> = filter { !it.mime.contains("smil") && !it.mime.startsWith("text/plain") }

/** The pictures, videos and files of an MMS. One picture keeps its shape; several make a [grid] or stand one under the other. */
@Composable
internal fun Parts(parts: List<MessagePart>, ink: Color, onOpen: (MessagePart) -> Unit, modifier: Modifier = Modifier, grid: Boolean = true, /** One picture that fills its bubble; the bubble gives it the corners. */ alone: Boolean = false) {
    val media = parts.filter { it.isImage || it.isVideo }
    val files = parts - media.toSet()
    Column(modifier, Arrangement.spacedBy(4.dp)) {
        if (media.size == 1 || !grid) {
            media.forEach { one ->
                val width = one.width
                val height = one.height
                val shape = if (width != null && height != null && width > 0 && height > 0) (width.toFloat() / height).coerceIn(0.6f, 1.9f) else 1.2f
                MediaTile(one, { onOpen(one) }, Modifier.widthIn(max = if (shape < 1f) 210.dp else 270.dp).fillMaxWidth().aspectRatio(shape), if (alone) RectangleShape else tile)
            }
        } else {
            media.chunked(2).forEach { row ->
                Row(Modifier.widthIn(max = 270.dp), Arrangement.spacedBy(4.dp)) {
                    row.forEach { part -> MediaTile(part, { onOpen(part) }, Modifier.weight(1f).aspectRatio(if (row.size == 1) 2f else 1f)) }
                }
            }
        }
        files.forEach { if (it.isCard) CardLine(it, ink) { onOpen(it) } else FileLine(it, ink) { onOpen(it) } }
    }
}

private val tile = RoundedCornerShape(14.dp)

@Composable
private fun MediaTile(part: MessagePart, onOpen: () -> Unit, modifier: Modifier, shape: Shape = tile) {
    val colors = AppTheme.colors
    var attempt by remember { mutableIntStateOf(0) }
    val picture = rememberPicture(part.uri, 270.dp, video = part.isVideo, attempt = attempt)
    val motion = AppTheme.motion
    // A picture that is there at once does not fade.
    val waited = remember(part.uri) { picture is Picture.Loading }
    val missing = picture is Picture.Missing
    val broken = missing || picture is Picture.Broken
    val label = stringResource(if (missing) R.string.chat_picture_missing else if (broken) R.string.chat_picture_broken else if (part.isVideo) DesignR.string.common_video else DesignR.string.common_photo)
    Box(
        modifier.clip(shape).drawBehind { drawRect(colors.trackStrong) }
            .tap(label = stringResource(if (broken && part.isImage) DesignR.string.common_try_again else R.string.chat_open)) { if (broken && part.isImage) attempt++ else onOpen() }
            .semantics { contentDescription = label },
        Alignment.Center,
    ) {
        if (picture is Picture.Ready) {
            val shown = remember { Animatable(if (waited && !motion.off) 0f else 1f) }
            LaunchedEffect(shown) { shown.animateTo(1f, motion.fade(140)) }
            Image(picture.image, null, Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }, contentScale = ContentScale.Crop)
        }
        if (part.isVideo) {
            Box(Modifier.size(48.dp).drawBehind { drawCircle(Color.Black.copy(alpha = 0.55f)) }, Alignment.Center) { AppIcon(LineIcons.Play, size = 24.dp, tint = Color.White) }
        } else if (broken) {
            Column(Modifier.padding(10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                AppIcon(if (missing) LineIcons.Image else LineIcons.Reset, tint = colors.ink)
                AppText(label, style = AppTheme.type.section, maxLines = 3, align = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

/** A picture message that is still at the network. One tap fetches it. */
@Composable
internal fun WaitingPicture(waiting: MmsWaiting, ink: Color, now: Long, onDownload: () -> Unit) {
    val context = LocalContext.current
    val time = LocalTimeText.current
    val until = waiting.expiresAt
    val gone = until != null && until <= now
    val ready = !gone && !waiting.downloading
    val state = when {
        gone -> stringResource(R.string.chat_mms_expired)
        waiting.downloading -> stringResource(R.string.chat_downloading)
        waiting.failed -> stringResource(R.string.chat_not_downloaded)
        else -> listOfNotNull(waiting.sizeBytes?.let { Formatter.formatShortFileSize(context, it) }, until?.let { stringResource(R.string.chat_until, time.day(it, now)) }).joinToString(" · ").ifEmpty { stringResource(R.string.chat_download) }
    }
    val label = stringResource(if (waiting.failed) DesignR.string.common_try_again else R.string.chat_download)
    Row(
        Modifier.widthIn(max = 270.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).drawBehind { drawRect(ink.copy(alpha = 0.10f)) }
            .then(if (ready) Modifier.tap(label = label, onClick = onDownload) else Modifier).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        AppIcon(LineIcons.Image, tint = ink)
        Column(Modifier.weight(1f)) {
            AppText(stringResource(R.string.chat_picture_message), style = AppTheme.type.value, color = ink, maxLines = 2)
            AppText(state, style = AppTheme.type.meta, color = ink, maxLines = 4)
        }
        if (ready) AppIcon(if (waiting.failed) LineIcons.Reset else LineIcons.Dn1, tint = ink)
    }
}

/** A contact that somebody sent. One tap adds the person to the phone's contacts. */
@Composable
private fun CardLine(part: MessagePart, ink: Color, onOpen: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val filed = part.name?.removeSuffix(".vcf")?.takeIf { it.isNotBlank() && !it.startsWith("contact", ignoreCase = true) }
    // The name on the card is the person; the name of the file is often only a number.
    val name by produceState(filed, part.uri) { withContext(Dispatchers.IO) { context.nameOnCard(part.uri) }?.let { value = it } }
    val shown = name ?: stringResource(DesignR.string.common_contact_card)
    Row(
        Modifier.widthIn(max = 270.dp).fillMaxWidth().clip(tile).drawBehind { drawRect(ink.copy(alpha = 0.10f)) }
            .tap(label = stringResource(R.string.chat_add_contact), onClick = onOpen).heightIn(min = 56.dp).padding(horizontal = 10.dp, vertical = 8.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Avatar(shown, size = 36.dp)
        AppText(shown, Modifier.weight(1f), AppTheme.type.bodyStrong, ink, maxLines = 2)
        AppIcon(LineIcons.Plus, size = 20.dp, tint = ink)
    }
}

@Composable
private fun FileLine(part: MessagePart, ink: Color, onOpen: () -> Unit) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(14.dp)
    val icon = if (part.mime.startsWith("audio/")) LineIcons.Play else LineIcons.File
    val fallback = stringResource(if (part.mime.startsWith("audio/")) DesignR.string.common_audio else DesignR.string.common_file)
    Row(
        Modifier.widthIn(max = 270.dp).fillMaxWidth().clip(shape).drawBehind { drawRect(ink.copy(alpha = 0.10f)) }.tap(onClick = onOpen).heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        AppIcon(icon, tint = ink)
        Column(Modifier.weight(1f)) {
            AppText(part.name ?: fallback, style = AppTheme.type.value, color = ink, maxLines = 2)
            part.sizeBytes?.let { AppText(Formatter.formatShortFileSize(context, it), style = AppTheme.type.meta, color = ink, maxLines = 1) }
        }
    }
}
