package com.dhananjaytech.messages

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.model.DeepLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Another app shares a file to us. Only a `content:` address of another app may become an attachment. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SharedFileTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val ours get() = context.packageName

    @Test
    fun aFileAddressIsRefused() {
        assertFalse(Uri.parse("file:///data/data/$ours/files/settings.json").isFromAnotherApp(context))
        assertFalse(Uri.parse("file:///sdcard/Download/photo.jpg").isFromAnotherApp(context))
        assertFalse(Uri.parse("/data/data/$ours/databases/messages.db").isFromAnotherApp(context))
        assertFalse(Uri.parse("android.resource://$ours/raw/x").isFromAnotherApp(context))
    }

    @Test
    fun ourOwnProvidersAreRefused() {
        assertFalse(Uri.parse("content://$ours/x").isFromAnotherApp(context))
        assertFalse(Uri.parse("content://$ours.files/files/settings.json").isFromAnotherApp(context))
        assertFalse(Uri.parse("content://10@$ours.files/files/settings.json").isFromAnotherApp(context))
        assertFalse(Uri.parse("content:///no-provider").isFromAnotherApp(context))
    }

    @Test
    fun aContentAddressOfAnotherAppIsTaken() {
        assertTrue(Uri.parse("content://media/external/images/media/12").isFromAnotherApp(context))
        assertTrue(Uri.parse("content://10@media/external/images/media/12").isFromAnotherApp(context))
        assertTrue(Uri.parse("content://com.android.providers.downloads.documents/document/5").isFromAnotherApp(context))
    }

    /** We may read these and the sender may not: a received picture, the list of chats, a contact's data. */
    @Test
    fun whatOnlyAnSmsAppMayReadIsRefused() {
        assertFalse(Uri.parse("content://mms/part/5").isFromAnotherApp(context))
        assertFalse(Uri.parse("content://sms/inbox").isFromAnotherApp(context))
        assertFalse(Uri.parse("content://mms-sms/conversations").isFromAnotherApp(context))
        assertFalse(Uri.parse("content://0@mms/part/5").isFromAnotherApp(context))
        assertFalse(Uri.parse("content://com.android.contacts/data/12").isFromAnotherApp(context))
        assertFalse(Uri.parse("content://com.android.contacts/contacts/7/photo").isFromAnotherApp(context))
        // "Share contact" of the Contacts app.
        assertTrue(Uri.parse("content://com.android.contacts/contacts/as_vcard/0r1-2A").isFromAnotherApp(context))
    }

    @Test
    fun aShareKeepsOnlyTheFilesOfOtherApps() {
        val good = Uri.parse("content://media/external/images/media/12")
        val one = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///data/data/$ours/files/settings.json")).putExtra(Intent.EXTRA_TEXT, "look")
        val link = one.toDeepLink(context) as DeepLink.Compose
        assertEquals("look", link.body)
        assertTrue(link.attachments.isEmpty())

        val many = Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(good, Uri.parse("file:///data/data/$ours/databases/messages.db"), Uri.parse("content://$ours.files/x")))
        assertEquals(listOf(good.toString()), (many.toDeepLink(context) as DeepLink.Compose).attachments.map { it.uri })
    }

    @Test fun anSmsLinkKeepsItsWholeText() {
        fun link(uri: String) = Intent(Intent.ACTION_SENDTO, Uri.parse(uri)).toDeepLink(context) as DeepLink.Compose
        assertEquals("Tea & poha", link("smsto:9000001234?body=Tea%20%26%20poha").body)
        assertEquals("a=b, 1+1 = 100%", link("sms:9000001234?x=1&body=a%3Db%2C%201%2B1%20%3D%20100%25").body)
        assertEquals(listOf("+919000001234", "9000001235"), link("sms:%2B919000001234,9000001235?body=Hi").to)
        assertEquals("\u0928\u092E\u0938\u094D\u0924\u0947", link("sms:9000001234?body=%E0%A4%A8%E0%A4%AE%E0%A4%B8%E0%A5%8D%E0%A4%A4%E0%A5%87").body)
    }
}
