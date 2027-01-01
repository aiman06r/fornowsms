package com.dhananjaytech.messages.data

import android.app.Application
import androidx.work.ListenableWorker.Result
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import com.dhananjaytech.messages.data.work.CleanUpWorker
import com.dhananjaytech.messages.data.work.CodesWorker
import com.dhananjaytech.messages.data.work.DataOwner
import com.dhananjaytech.messages.data.work.ImportWorker
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.settings.CleanUpRule
import com.dhananjaytech.messages.model.settings.OtpAutoDelete
import org.junit.Test
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OwnerApp : Application(), DataOwner { override lateinit var data: DataLayer }

@Config(sdk = [34], application = OwnerApp::class)
class WorkersTest : DataTest() {
    private fun own() { (context as OwnerApp).data = data }

    @Test fun importWorkerFinishesAnImportThatWasKilled() = test {
        repeat(600) { phone.sms("+919876500001", "text $it", NOW - it * MIN) }
        var reads = 0
        phone.beforeRead = { if (++reads == 1) phone.answersNull = true }
        runCatching { data.syncer.sync() }
        phone.beforeRead = null
        phone.answersNull = false
        assertTrue(total() < 600)
        restart(); own()
        assertEquals(Result.success(), TestListenableWorkerBuilder<ImportWorker>(context).build().doWork())
        assertEquals(600, total())
    }

    @Test fun dailyWorkerCleansAndEmptiesTheBin() = test {
        own()
        phone.sms("VM-SHOPPY-P", "old sale", NOW - 40 * DAY)
        phone.sms("+919876500001", "bye", NOW - DAY)
        data.syncer.sync()
        data.conversations.apply(setOf(inbox(CategoryId.PERSONAL).single().id), ConversationAction.DELETE)
        data.settings.update { it.copy(cleanUp = it.cleanUp.copy(rules = listOf(CleanUpRule("c", CategoryId.OFFERS, 30)))) }
        later(31 * DAY)
        TestListenableWorkerBuilder<CleanUpWorker>(context).build().doWork()
        assertEquals(0, inbox().size)
        assertEquals(1, phone.count(), "the clean-up only went to the bin; the older bin entry is gone")
    }

    @Test fun codesWorkerDeletesOnlyWhatIsDueAndPlansTheRest() = test {
        own()
        phone.sms("VM-HDFCBK-S", "OTP 123456", NOW - 61 * MIN)
        phone.sms("VM-HDFCBK-S", "OTP 999999", NOW - 10 * MIN)
        data.syncer.sync()
        data.settings.update { it.copy(otp = it.otp.copy(autoDelete = OtpAutoDelete.ONE_HOUR)) }
        TestListenableWorkerBuilder<CodesWorker>(context).build().doWork()
        assertEquals(listOf("OTP 999999"), bodies(inbox().single()))
        assertEquals(1, WorkManager.getInstance(context).getWorkInfosForUniqueWork("codes").get().count { !it.state.isFinished })
    }
}
