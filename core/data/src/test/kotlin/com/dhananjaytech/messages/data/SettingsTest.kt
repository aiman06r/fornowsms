package com.dhananjaytech.messages.data

import androidx.datastore.core.DataStore
import com.dhananjaytech.messages.data.repo.RealSettings
import com.dhananjaytech.messages.model.BlockKind
import com.dhananjaytech.messages.model.BlockRule
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryOrigin
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.settings.AppSettings
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.job
import org.junit.Test

class SettingsTest : DataTest() {
    @Test fun changesAreThereAfterARestart() = test {
        data.settings.update { it.copy(startDone = true, bin = it.bin.copy(keepDays = 7)) }
        restart()
        assertEquals(7, data.settings.loaded().bin.keepDays)
    }

    @Test fun aBrokenFileGivesDefaultsAndIsKept() = test {
        data.settings.update { it.copy(startDone = true) }
        for (bad in listOf("{\"version\":1,\"bin\":{\"keep", "", "\u0000\u0000\u0000")) {
            close()
            settingsFile.writeText(bad)
            start()
            assertEquals(AppSettings(), data.settings.loaded())
            assertEquals(bad, File(settingsFile.path + ".bad").readText())
            data.settings.update { it.copy(startDone = true) }
            assertTrue(data.settings.settings.value.startDone)
        }
    }

    /** A store that reads the file at the start, and tells what it read only when [tell] is done. */
    private class LateStore : DataStore<AppSettings> {
        @Volatile var saved = AppSettings()
        val hasRead = CompletableDeferred<Unit>(); val tell = CompletableDeferred<Unit>(); val told = CompletableDeferred<Unit>()
        override val data = flow {
            val read = saved
            if (hasRead.complete(Unit)) { tell.await(); emit(read); told.complete(Unit); awaitCancellation() } else emit(read)
        }
        override suspend fun updateData(transform: suspend (AppSettings) -> AppSettings) = transform(saved).also { saved = it }
    }

    /** A change right after the start: the first read of the file ends at the same time, and must not bring the old value back. */
    @Test fun aChangeDuringTheStartStays() = test {
        val thread = java.util.concurrent.Executors.newSingleThreadExecutor()
        val ready = java.util.concurrent.CountDownLatch(1)
        thread.execute { ready.await() }
        val scope = CoroutineScope(SupervisorJob() + thread.asCoroutineDispatcher())
        val own = RealSettings(File(context.filesDir, "own.json"), scope)
        // Nothing of it runs yet, so the store can still be changed for the one that is late.
        val store = LateStore()
        RealSettings::class.java.getDeclaredField("store").apply { isAccessible = true }.set(own, store)
        ready.countDown()
        store.hasRead.await()
        own.update { it.copy(startDone = true) }
        store.tell.complete(Unit)
        store.told.await()
        assertTrue(own.settings.value.startDone)
        scope.coroutineContext.job.cancelAndJoin()
        thread.shutdown()
    }

    @Test fun exportCarriesTabsRulesAndBlocks() = test {
        val school = Category(CategoryId("school"), "School", CategoryOrigin.OWN, 0, "education")
        phone.sms("VM-GVSCHL-S", "Holiday", NOW)
        data.syncer.sync()
        data.categories.save(school)
        data.categories.saveRule(SortRule("r", school.id, listOf(RuleCondition.BodyContains("holiday"))))
        data.spam.save(BlockRule("b", BlockKind.WORD, "casino"))
        data.settings.update { it.copy(bin = it.bin.copy(keepDays = 14)) }
        val file = data.settings.export()
        data.settings.reset()
        assertEquals(CategoryId.PERSONAL, inbox().single().category)
        assertTrue(data.spam.blockRules.first().isEmpty())
        assertTrue(data.settings.import(file))
        assertEquals(14, data.settings.settings.value.bin.keepDays)
        assertEquals(school.id, inbox().single().category)
        assertEquals("casino", data.spam.blockRules.first().single().value)
        assertFalse(data.settings.import("not a settings file"))
        assertEquals(14, data.settings.settings.value.bin.keepDays)
    }
}
