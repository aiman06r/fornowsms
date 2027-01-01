package com.dhananjaytech.messages.telephony

import android.app.Activity
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Looper
import com.dhananjaytech.messages.design.phone.CodeCopy
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.telephony.Phone.Companion.ASHA
import com.dhananjaytech.messages.telephony.Phone.Companion.RAVI
import com.dhananjaytech.messages.telephony.db.TelephonyDb
import com.dhananjaytech.messages.telephony.mms.MmsFiles
import com.dhananjaytech.messages.telephony.mms.MmsInbound
import com.dhananjaytech.messages.telephony.mms.PduPart
import com.dhananjaytech.messages.telephony.mms.PduReader
import com.dhananjaytech.messages.telephony.mms.RetrieveConf
import com.dhananjaytech.messages.telephony.notify.ButtonPress
import com.dhananjaytech.messages.telephony.notify.CopyActivity
import com.dhananjaytech.messages.telephony.notify.Notifier
import com.dhananjaytech.messages.telephony.receive.Recovery
import com.dhananjaytech.messages.telephony.receive.RecoveryAlarm
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowTelephony
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class IncomingSafetyTest {
    private val phone = Phone()
    private val app get() = phone.app
    private val ports get() = phone.ports
    private val only get() = phone.shown.single().notification
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val clipboard = app.getSystemService(ClipboardManager::class.java)
    private val code = "Your code is 482916"
    private val mms = StoredRef(Store.MMS, 1)
    @After fun stop() = phone.stop()

    private fun message(text: String) = Centre.message(phone.time, parts = listOf(PduPart("text/plain", text.toByteArray())))

    private suspend fun download(bytes: ByteArray) {
        val job = phone.radio.downloads.last()
        app.contentResolver.openOutputStream(job.into)!!.use { it.write(bytes) }
        phone.telephony.mmsInbound.onDownloaded(job.entry, job.attempt, Activity.RESULT_OK)
    }

    @Test fun anUnknownSimOrReusedIdDoesNotDiscardAnotherPicture() = runBlocking {
        phone.announce(Centre.announcement())
        download(message("First"))
        phone.store.change("UPDATE mms SET sub_id=NULL")
        for (text in listOf("Other", "Again")) {
            phone.announce(Centre.announcement(text), 2)
            download(message(text))
        }
        assertEquals(listOf("First", "Other", "Again"), phone.store.rows("part", "ct='text/plain'").map { it["text"] })
    }

    @Test fun theAnnouncementDoesNotRevealAGroupsSubjectOrBelongToTheDirectChat() = runBlocking {
        val group = ports.group(ASHA, RAVI)
        ports.person(ASHA)
        ports.settingsState.value = ports.settingsState.value.let { it.copy(lock = it.lock.copy(scope = LockScope.CHOSEN_CHATS, chats = setOf(group.id))) }
        phone.announce(Centre.announcement(subject = "Surprise"))
        assertFalse("Surprise" in only.readable())
        manager.cancelAll()
        phone.telephony.conversationOnScreen = ports.person(ASHA).id
        phone.announce(Centre.announcement("Next", subject = "Surprise"))
        assertEquals(1, phone.shown.size)
    }

    @Test fun aGroupPictureCanNotifyAfterItsWaitingNoticeWasOpened() = runBlocking {
        phone.announce(Centre.announcement())
        manager.cancelAll()
        phone.telephony.conversationOnScreen = ports.person(ASHA).id
        val group = ports.group(ASHA, RAVI)
        ports.change = { group }
        download(Centre.message(phone.time, to = listOf("+919000000010", RAVI), parts = listOf(PduPart("text/plain", "Friends".toByteArray()))))
        assertEquals(listOf("Friends"), only.lines())
        assertEquals(group.id.value, only.extras.getString(Notifier.CONVERSATION))
        assertTrue(only.isSilent())
    }

    @Test fun twoPicturesInOneSecondKeepBothLines() = runBlocking {
        phone.announce(Centre.announcement())
        download(message("First"))
        phone.start()
        phone.announce(Centre.announcement("T2"))
        download(message("Second"))
        assertEquals(listOf("First", "Second"), only.lines())
        assertEquals(listOf("MMS:1", "MMS:2"), only.extras.getStringArray(Notifier.REFS)!!.toList())
    }

    @Test fun aNestedEnvelopeMissingAPartIsNotWhole() {
        // One complete outer part, containing two promised text parts but only one present.
        val bytes = Centre.head(phone.time, "M1", ASHA, listOf(RAVI)).octet(0x8C)
            .uintvar(1).uintvar(1).uintvar(5).octet(0x8C)
            .uintvar(2).uintvar(1).uintvar(1).octet(0x83).octet(65).bytes()
        val read = PduReader.read(bytes) as RetrieveConf
        assertEquals("A", read.parts.single().text)
        assertFalse(read.whole)
    }

    @Test fun onlyTheLayoutAfterAManualRetryStillNeedsADownload() = runBlocking {
        val whole = message("Picture")
        val layout = (whole.size - 1 downTo 1).map { whole.copyOf(it) }.first { (PduReader.read(it) as? RetrieveConf)?.whole == false }
        phone.announce(Centre.announcement())
        repeat(4) { download(layout); phone.time += 16 * 60_000; phone.telephony.resume() }
        val answers = phone.radio.answers.size
        assertTrue(phone.telephony.download(mms))
        download(layout)
        assertEquals("130", phone.store.rows("mms").single()["m_type"])
        assertTrue(phone.telephony.waitingMms.value.getValue(mms).failed)
        assertEquals(answers, phone.radio.answers.size)
        assertTrue(phone.telephony.download(mms))
        download(whole)
        assertTrue(phone.journal.open().isEmpty())
    }

    @Test fun aLocalFileSurvivesCleanupAndCanBeStoredAfterCarrierExpiry() = runBlocking {
        phone.announce(Centre.announcement())
        phone.store.before = { if (it == "insert mms/#/part") error("full") }
        download(message("Kept"))
        repeat(10) { phone.time += 11 * 60_000; phone.telephony.resume() }
        val pending = phone.telephony.waitingMms.value.getValue(mms)
        assertTrue(pending.local && pending.expiresAt == null)
        manager.cancelAll()
        phone.time += 40L * 86_400_000
        MmsFiles(app).clean(emptySet(), phone.time)
        phone.store.before = {}
        phone.start().resume()
        assertEquals("132", phone.store.rows("mms").single()["m_type"])
        assertEquals(1, phone.radio.downloads.size)
        assertTrue(phone.shown.isEmpty())
    }

    @Test fun slowSettingsNeverGivePermissionToDownload() = runBlocking {
        ports.settingsLate = true
        phone.announce(Centre.announcement())
        assertTrue(phone.radio.downloads.isEmpty())
        ports.settingsLate = false
        phone.start().resume()
        assertEquals(1, phone.radio.downloads.size)
    }

    @Test fun bothStoresRefuseAfterUnlockAndTheUserIsWarned() = runBlocking {
        TelephonyDb.of(app).writableDatabase.execSQL("CREATE TRIGGER full BEFORE INSERT ON incoming BEGIN SELECT RAISE(ABORT, 'full'); END")
        phone.store.refuses = true
        val push = Centre.announcement()
        val sms = MmsInbound.announcement(push, 1, phone.time, Phone.UNKNOWN)!!
        val picture = phone.launch { phone.telephony.mmsInbound.receiveWithoutJournal(sms, push, phone.time) }
        phone.telephony.inbound.receiveWithoutJournal(phone.sms("Hello"), phone.time + 1)
        picture.join(8_000)
        assertTrue(phone.shown.any { it.notification.title() == "This message could not be read" })
    }

    @Test fun aRecoveryScanCannotBlockANewJournalAppend() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val alarm = object : RecoveryAlarm {
            override fun arm(delayMs: Long, failures: Int) = Unit
            override fun disarm() = Unit
        }
        val recovery = Recovery(phone.journal, alarm) { entered.countDown(); release.await(6, TimeUnit.SECONDS); false }
        val scan = phone.launch { recovery.settle() }
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            phone.launch { recovery.keep { phone.journal.add(phone.sms("Hello")) } }
            eventually("journal write while recovery is waiting", 1_500) { phone.journal.open().size == 1 }
        } finally { release.countDown(); scan.join(2_000) }
    }

    @Test fun olderRecoveryKeepsTheNewerReplyWhenTheIndexIsSlow() = runBlocking {
        val older = phone.journal.add(phone.sms("First", sub = 1))
        phone.time += 1
        phone.deliver(phone.sms("Second", sub = 2))
        val time = only.`when`
        ports.sorting = { if (it.id == 1L) delay(1_000) }
        phone.start().inbound.receive(older)
        assertEquals(listOf("First", "Second"), only.lines())
        assertEquals(time, only.`when`)
        assertEquals(2, ButtonPress.read(only.intentOf("Reply"))?.sub)
    }

    @Test fun aLockAfterAPreviewlessAlertStopsBothCopyRoutesAndOldReplies() = runBlocking {
        ports.settingsState.value = ports.settingsState.value.let { it.copy(notifications = it.notifications.copy(preview = false)) }
        phone.deliver(phone.sms(code))
        val copy = only.intentOf("Copy")
        val reply = assertNotNull(ButtonPress.read(only.intentOf("Reply")))
        ports.settingsState.value = ports.settingsState.value.let { it.copy(lock = it.lock.copy(scope = LockScope.CHOSEN_CHATS, chats = setOf(ports.person(ASHA).id))) }
        phone.telephony.buttons.press(reply, "Yes")
        app.sendOrderedBroadcast(Intent(copy), null)
        shadowOf(Looper.getMainLooper()).idle()
        val window = Robolectric.buildActivity(CopyActivity::class.java, Intent(copy).setClass(app, CopyActivity::class.java)).create().start().resume()
        window.get().onWindowFocusChanged(true)
        eventually("copy actions are covered") { phone.shown.none { "Copy" in it.notification.buttons() } }
        assertFalse(clipboard.hasPrimaryClip())
        assertTrue(phone.radio.sent.isEmpty())
        assertEquals("0", phone.store.rows("sms").single()["read"])
    }

    @Test fun losingTheRoleWhileDeadClearsTheAlertAndRefusesItsActions() = runBlocking {
        phone.deliver(phone.sms("Hello"))
        val press = assertNotNull(ButtonPress.read(only.intentOf("Reply")))
        ShadowTelephony.ShadowSms.setDefaultSmsPackage("example.other")
        phone.start().resume()
        phone.telephony.buttons.press(press, "Yes")
        assertTrue(phone.shown.isEmpty())
        assertTrue(phone.radio.sent.isEmpty())
    }

    @Test fun coldStartAfterUnlockRestoresOnlyACodeStillInTheShade() = runBlocking {
        val guard = shadowOf(app.getSystemService(KeyguardManager::class.java))
        ports.settingsState.value = ports.settingsState.value.let { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_CODES)) }
        guard.setKeyguardLocked(true)
        phone.deliver(phone.sms(code))
        phone.deliver(phone.sms("Your code is 733104", RAVI))
        val gone = phone.shown.first { it.notification.title()?.contains(RAVI) == true }
        manager.cancel(gone.tag, gone.id)
        guard.setKeyguardLocked(false)
        phone.start().start()
        eventually("only the first code, silently") { only.title() == "482 916" && only.isSilent() }
    }

    @Test fun aClipboardMatchMustBeExactAndUnambiguous() = runBlocking {
        phone.telephony.start()
        phone.deliver(phone.sms("Your code is 4829"))
        phone.deliver(phone.sms(code))
        clipboard.setPrimaryClip(ClipData.newPlainText("", "482916"))
        eventually("long code gone") { phone.shown.none { it.notification.title() == "482 916" } }
        assertEquals("4829", only.title())
        phone.deliver(phone.sms("Your code is 4829", RAVI))
        clipboard.setPrimaryClip(ClipData.newPlainText("", "4829"))
        delay(400)
        assertEquals(2, phone.shown.size)
        val clip = ClipData.newPlainText("", "4829")
        CodeCopy.mark(clip, ports.messageId(StoredRef(Store.SMS, 3)))
        clipboard.setPrimaryClip(clip)
        eventually("only the selected code is gone") { phone.shown.single().tag == "message:SMS:1" }
    }

    @Test fun binningAnAlreadyReadStickyCodeNeedsNoProviderSignal() = runBlocking {
        ports.settingsState.value = ports.settingsState.value.let { it.copy(otp = it.otp.copy(sticky = true)) }
        phone.telephony.start()
        phone.deliver(phone.sms(code))
        val ref = StoredRef(Store.SMS, 1)
        val id = ports.messageId(ref)
        phone.store.change("UPDATE sms SET read=1")
        assertEquals("482 916", only.title())
        ports.indexed[id] = ports.indexed.getValue(id).copy(read = true, binnedAt = phone.time)
        ports.binned.emit(listOf(ref))
        eventually("in the bin") { phone.shown.isEmpty() }
    }
}
