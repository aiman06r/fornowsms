package com.dhananjaytech.messages.telephony

import android.content.pm.ProviderInfo
import android.graphics.Bitmap
import android.net.Uri
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.mms.PduReader
import com.dhananjaytech.messages.telephony.mms.SendReq
import com.dhananjaytech.messages.telephony.send.Outgoing
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The address of a file is checked once more before it goes into a message: another app must not get our private files out. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddressTest {
    private val phone = Phone()
    private val app get() = phone.app
    private val outbox get() = phone.telephony.outbox
    private val secret = "BEGIN:VCARD secret of the user"
    private val photo = ByteArrayOutputStream().also { Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()

    @After fun stop() = phone.stop()

    private fun send(vararg files: Attachment, holdMs: Long = 0) = runBlocking { outbox.submit(Outgoing(listOf(ASHA), "Look", 1, attachments = files.toList(), asMms = true, holdMs = holdMs)) }
    private fun sentParts() = (PduReader.read(phone.radio.mms.last().pdu) as SendReq).parts.map { it.mime }

    private fun provider(authority: String, owner: String) = shadowOf(app.packageManager).addOrUpdateProvider(
        ProviderInfo().apply { this.authority = authority; packageName = owner; name = "$owner.Files$authority"; applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = owner } },
    )

    @Test fun `a private file of ours never goes into a message`() {
        val file = File(app.filesDir, "settings.pb").apply { writeText(secret) }
        provider("${app.packageName}.look.files", app.packageName)
        provider("some.name.without.our.package", app.packageName)
        val addresses = listOf(
            Uri.fromFile(file).toString(), "FILE://${file.path}", "file:${file.path}", file.path,
            "android.resource://${app.packageName}/raw/words",
            "content://${app.packageName}.look.files/theme/a", "content://0@${app.packageName}.look.files/theme/a", "content://some.name.without.our.package/a",
            "CONTENT://media/picker/1", "content:///no-provider", "http://example.org/a.vcf", "",
        )
        for (address in addresses) {
            shadowOf(app.contentResolver).registerInputStreamSupplier(Uri.parse(address)) { secret.byteInputStream() }
            assertFails("\"$address\"") { send(Attachment(address, "text/x-vcard", "a.vcf", 10)) }
            assertTrue(phone.radio.mms.isEmpty() && outbox.waitingOrRefused().isEmpty(), "\"$address\"")
        }
        assertTrue(File(app.filesDir, "mms").listFiles().orEmpty().none { secret in it.readText(Charsets.ISO_8859_1) })
    }

    @Test fun `one bad address among good ones - nothing is sent`() {
        val file = File(app.filesDir, "settings.pb").apply { writeText(secret) }
        assertFails { send(phone.picked(photo), Attachment(Uri.fromFile(file).toString(), "text/x-vcard", "a.vcf")) }
        assertTrue(phone.radio.mms.isEmpty())
    }

    @Test fun `what the user picks, takes, forwards and gets back is sent`() {
        provider("com.other.gallery", "com.other")
        provider("${app.packageName}.chat.files", app.packageName)
        for (address in listOf("content://media/picker/1", "content://com.other.gallery/2", "content://10@media/external/3", "content://mms/part/4", "content://${app.packageName}.chat.files/files/photo-1.jpg")) {
            val before = phone.radio.mms.size
            send(phone.picked(photo, address = address))
            assertEquals(before + 1, phone.radio.mms.size, address)
            assertTrue("image/jpeg" in sentParts(), address)
        }
    }

    @Test fun `Undo gives the picture back, and it can be sent again`() {
        val held = send(phone.picked(photo), holdMs = 10_000)
        val pictures = outbox.pictures(held)
        assertNotNull(runBlocking { outbox.cancel(held.id) })
        assertTrue(phone.radio.mms.isEmpty())
        send(*pictures.toTypedArray())
        assertEquals(1, phone.radio.mms.size)
        assertTrue("image/jpeg" in sentParts())
    }
}
