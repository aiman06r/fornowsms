package com.dhananjaytech.messages.chat.write

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.PeopleSheet
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.cardSurface
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Participant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private class Kind(val label: Int, val icon: ImageVector, val color: Color, val onClick: () -> Unit)

/**
 * Photo, camera, file, contact and a later time. The system's own pickers open; the app needs no storage permission.
 * [onWait]: files were chosen and are being read. [onAdd] follows each of them, with no file when none could be read.
 */
@Composable
internal fun AttachSheet(graph: AppGraph, onAdd: (List<Attachment>) -> Unit, onSchedule: (() -> Unit)?, onProblem: (Int) -> Unit, onDismiss: () -> Unit, onWait: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var contact by remember { mutableStateOf(false) }
    var shot by rememberSaveable { mutableStateOf<String?>(null) }
    fun add(uris: List<Uri>) {
        if (uris.isEmpty()) return
        onWait()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            // To its end, also when the page goes: a file in the cloud can take a while, and the user has chosen it.
            withContext(NonCancellable) {
                val files = withContext(Dispatchers.IO) { uris.mapNotNull { context.describe(it) } }
                onAdd(files)
                if (files.size < uris.size) onProblem(R.string.chat_file_problem)
            }
            onDismiss()
        }
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { add(it) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { add(it) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        if (taken) shot?.let { add(listOf(Uri.parse(it))) }
    }
    fun start(launch: () -> Unit) = try { launch() } catch (_: ActivityNotFoundException) { onProblem(R.string.chat_no_app) } catch (_: SecurityException) { onProblem(R.string.chat_no_app) }
    if (contact) {
        PeopleSheet(graph, stringResource(R.string.chat_attach_contact), { contact = false; onDismiss() }, onPerson = { person ->
            onWait()
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                withContext(NonCancellable) {
                    val card = withContext(Dispatchers.IO) { runCatching { context.contactCard(person) }.getOrNull() }
                    onAdd(listOfNotNull(card))
                    if (card == null) onProblem(R.string.chat_file_problem)
                }
                onDismiss()
            }
        })
        return
    }
    AppSheet(onDismiss, title = stringResource(R.string.chat_attach)) { closer ->
        val kinds = listOf(
            Kind(DesignR.string.common_photo, LineIcons.Image, TileTint.Pink) { start { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) } },
            Kind(R.string.chat_attach_camera, LineIcons.Camera, TileTint.Green) {
                start { val uri = context.cameraFile(); shot = uri.toString(); camera.launch(uri) }
            },
            Kind(DesignR.string.common_file, LineIcons.File, TileTint.Sky) { start { files.launch(arrayOf("*/*")) } },
            Kind(R.string.chat_attach_contact, LineIcons.User, TileTint.Teal) { contact = true },
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            kinds.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { AttachTile(it, Modifier.weight(1f)) }
                }
            }
            if (onSchedule != null) SettingRow(
                stringResource(R.string.chat_attach_schedule),
                modifier = Modifier.cardSurface(AppTheme.shapes.menu),
                leading = { IconTile(LineIcons.Clock.ref, color = TileTint.Violet) },
                onClick = { closer.close(onSchedule) },
            )
        }
    }
}

@Composable
private fun AttachTile(kind: Kind, modifier: Modifier) {
    val shape = AppTheme.shapes.menu
    Column(
        modifier.cardSurface(shape).clip(shape).tap(press = 0.97f, onClick = kind.onClick).fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = 6.dp, vertical = 9.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
    ) {
        IconTile(kind.icon.ref, color = kind.color)
        AppText(stringResource(kind.label), style = AppTheme.type.label)
    }
}

/** Name, size and type of a picked file, and the right to read it later: a draft may be sent tomorrow. */
private fun Context.describe(uri: Uri): Attachment? = runCatching {
    runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    var name: String? = null
    var size: Long? = null
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { row ->
        if (row.moveToFirst()) {
            name = row.getString(0)
            size = if (row.isNull(1)) null else row.getLong(1)
        }
    }
    Attachment(uri.toString(), contentResolver.getType(uri) ?: "application/octet-stream", name, size)
}.getOrNull()

private val Context.chatFiles: File get() = File(filesDir, "chat-files").apply { mkdirs() }

private fun Context.outbox(name: String): Uri = FileProvider.getUriForFile(this, "$packageName.chat.files", File(chatFiles, name))

private fun Context.cameraFile(): Uri = outbox("photo-${System.currentTimeMillis()}.jpg")

private fun Context.contactCard(person: Participant): Attachment {
    fun clean(text: String) = text.replace("\\", "\\\\").replace("\n", " ").replace(",", "\\,").replace(";", "\\;")
    val name = person.name ?: person.address
    val card = "BEGIN:VCARD\r\nVERSION:3.0\r\nN:;${clean(name)};;;\r\nFN:${clean(name)}\r\nTEL;TYPE=CELL:${clean(person.address)}\r\nEND:VCARD\r\n"
    val uri = outbox("contact-${System.currentTimeMillis()}.vcf")
    contentResolver.openOutputStream(uri)?.use { it.write(card.toByteArray()) } ?: error("No file")
    return Attachment(uri.toString(), "text/x-vcard", "$name.vcf", card.toByteArray().size.toLong())
}

/** The scheduled message takes its files with it when it goes. The forwarded draft needs its own. */
internal suspend fun Draft.copyOutboxFiles(shared: SharedFiles?): Draft? {
    val copies = ArrayList<Attachment>()
    val files = attachments.map { file ->
        if (Uri.parse(file.uri).authority?.endsWith(".telephony.files") != true) return@map file
        val kept = shared?.copy(file)?.await()
        if (kept == null) {
            shared?.drop(copies)
            return null
        }
        copies += kept
        kept
    }
    return copy(attachments = files)
}

/** Files that another app shared. Its right to read them ends with the page, so the app has a copy until the message is sent or thrown away. */
internal class SharedFiles(context: Context) {
    private val context = context.applicationContext

    /** Our copy of [file], with its address. Null = the file cannot be read, or is too large for any message. An app that never answers holds nobody: the copy can be cancelled. */
    fun copy(file: Attachment): Deferred<Attachment?> {
        val result = CompletableDeferred<Attachment?>()
        reading.launch {
            val copy = File(context.chatFiles, "$SHARED${UUID.randomUUID()}")
            val done = runCatching {
                context.contentResolver.openInputStream(Uri.parse(file.uri))!!.use { from ->
                    copy.outputStream().use { to ->
                        val part = ByteArray(65_536)
                        while (true) {
                            val count = from.read(part)
                            if (count < 0) break
                            to.write(part, 0, count)
                            check(copy.length() <= LARGEST && result.isActive)
                        }
                    }
                }
                file.copy(uri = context.outbox(copy.name).toString(), sizeBytes = copy.length())
            }.getOrNull()
            if (!result.complete(done) || done == null) copy.delete()
        }
        return result
    }

    /** Deletes our copies among [files]. The outbox has its own. */
    fun drop(files: List<Attachment>) = files.forEach { file ->
        val uri = Uri.parse(file.uri)
        val name = uri.lastPathSegment.orEmpty()
        if (uri.authority == "${context.packageName}.chat.files" && name.startsWith(SHARED)) File(context.chatFiles, name).delete()
    }

    private companion object {
        const val SHARED = "shared-"
        const val LARGEST = 64L * 1_048_576
        val reading = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
