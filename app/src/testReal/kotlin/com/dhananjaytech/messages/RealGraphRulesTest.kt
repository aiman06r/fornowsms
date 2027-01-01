package com.dhananjaytech.messages

import com.dhananjaytech.messages.fake.FakeSettings
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.HealthFix
import com.dhananjaytech.messages.model.HealthResult
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.model.SimChoice
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SimLook
import com.dhananjaytech.messages.model.SimRule
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.SimSettings
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.ChatOverrides
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Rules of the real graph that need no phone. */
class RealGraphRulesTest {
    @get:Rule val folder = TemporaryFolder()

    private val withSims = AppSettings(
        sims = SimSettings(replyWith = SimChoice(SimRule.FIXED, SimId(3)), looks = mapOf(3 to SimLook("Work", number = "+910000000009"))),
        chats = mapOf(ConversationId("tel:+910000000001") to ChatOverrides(simId = SimId(3))),
        startDone = true,
    )

    @Test
    fun healthWarnsUntilTheFirstReadHasEndedAndAfterAFailedComparison() {
        assertEquals(HealthResult.OK, indexHealth(IndexState(IndexPhase.IDLE)).result)
        assertEquals(HealthResult.OK, indexHealth(IndexState(IndexPhase.UPDATING, 3, 9)).result)

        val notRead = indexHealth(IndexState(IndexPhase.IDLE, complete = false))
        assertEquals(HealthResult.WARNING, notRead.result)
        assertEquals(HealthFix.REBUILD_INDEX, notRead.fix)
        val failed = indexHealth(IndexState(IndexPhase.IDLE, failed = true))
        assertEquals(HealthResult.WARNING, failed.result)
        assertEquals(HealthFix.REBUILD_INDEX, failed.fix)

        // While a read runs there is nothing to repair.
        val reading = indexHealth(IndexState(IndexPhase.FIRST_READ, 400, 20_000, complete = false))
        assertEquals(HealthResult.WARNING, reading.result)
        assertNull(reading.fix)
        assertNull(indexHealth(IndexState(IndexPhase.REBUILDING)).fix)
    }

    @Test
    fun settingsOfThisPhoneKeepTheirSims() = runBlocking {
        val settings = FakeSettings(withSims)
        PhoneMark(folder.root, settings).check() // first start: the phone and the settings get the same id
        val id = File(folder.root, "phone-id").readText()
        assertEquals(id, settings.settings.value.phoneId)
        assertEquals(withSims.sims, settings.settings.value.sims)

        PhoneMark(folder.root, settings).check() // the next start
        assertEquals(withSims.copy(phoneId = id), settings.settings.value)
    }

    @Test
    fun settingsThatCameFromAnotherPhoneLoseTheirSims() = runBlocking {
        val settings = FakeSettings(withSims.copy(phoneId = "the old phone"))
        PhoneMark(folder.root, settings).check()
        val now = settings.settings.value
        assertEquals(File(folder.root, "phone-id").readText(), now.phoneId)
        assertEquals(SimSettings(), now.sims)
        assertEquals(emptyMap<ConversationId, ChatOverrides>(), now.chats)
    }

    /** A full disk: the phone has no id yet. The SIMs of the other phone go all the same, and what the user then chooses stays. */
    @Test
    fun theSimsOfAnotherPhoneGoAlsoWhenTheIdCannotBeStored() = runBlocking {
        val settings = FakeSettings(withSims.copy(phoneId = "the old phone"))
        val place = File(folder.root, "is/not/there")
        val mark = PhoneMark(place, settings)
        mark.check()
        assertEquals(SimSettings(), settings.settings.value.sims)
        assertEquals(emptyMap<ConversationId, ChatOverrides>(), settings.settings.value.chats)

        settings.update { it.copy(sims = withSims.sims) } // the user chooses again
        mark.check() // the next SMS
        assertEquals(withSims.sims, settings.settings.value.sims)

        place.mkdirs() // there is room again
        PhoneMark(place, settings).check() // the next start
        assertEquals(withSims.sims, settings.settings.value.sims)
        assertEquals(File(place, "phone-id").readText(), settings.settings.value.phoneId)
    }

    @Test
    fun thisPhoneKeepsItsSimsWhenTheIdCannotBeStoredOrRead() = runBlocking {
        val notMarked = FakeSettings(withSims)
        PhoneMark(File(folder.root, "is/not/there"), notMarked).check()
        assertEquals(withSims, notMarked.settings.value)

        // The id is there, so this phone was marked before, but it cannot be read now.
        File(folder.root, "phone-id").mkdirs()
        val marked = FakeSettings(withSims.copy(phoneId = "this phone"))
        PhoneMark(folder.root, marked).check()
        assertEquals(withSims.copy(phoneId = "this phone"), marked.settings.value)
    }

    /** The id gets its place while the app runs, and settings that are restored in the meantime keep their SIMs. */
    @Test
    fun anIdThatCouldNotBeStoredIsTriedAgainWhileTheAppRuns() = runBlocking {
        val settings = FakeSettings(AppSettings(startDone = true))
        val place = File(folder.root, "is/not/there")
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch { PhoneMark(place, settings).keep() }
        settings.update { withSims.copy(phoneId = "the other phone") } // restored: the SIMs of this phone are chosen in it
        assertEquals(withSims.sims, settings.settings.value.sims)
        place.mkdirs()
        settings.update { it.copy(startDone = false) }
        assertEquals(File(place, "phone-id").readText(), settings.settings.value.phoneId)
        assertEquals(withSims.sims, settings.settings.value.sims)
        scope.cancel()
    }

    /** A settings file that cannot be written (a full disk) or read: the start goes on, and the next start tries again. */
    @Test
    fun settingsThatCannotBeWrittenDoNotStopTheStart() = runBlocking {
        val inner = FakeSettings(withSims)
        var broken = true
        val settings = object : SettingsRepository by inner {
            override suspend fun update(change: (AppSettings) -> AppSettings) = if (broken) throw IOException("No space left on device") else inner.update(change)
        }
        val mark = PhoneMark(folder.root, settings)
        mark.check()
        assertEquals(withSims, inner.settings.value)

        broken = false
        mark.check()
        assertEquals(File(folder.root, "phone-id").readText(), inner.settings.value.phoneId)
        assertEquals(withSims.sims, inner.settings.value.sims)
    }

    @Test
    fun settingsRestoredWhileTheAppRunsAreNotCleanedAtTheNextStart() = runBlocking {
        val settings = FakeSettings(AppSettings(startDone = true))
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch { PhoneMark(folder.root, settings).keep() }
        val id = settings.settings.value.phoneId
        // A backup of another phone is restored; what restored it already chose the SIMs of this phone.
        settings.update { withSims.copy(phoneId = "the other phone") }
        assertEquals(id, settings.settings.value.phoneId)
        scope.cancel()

        PhoneMark(folder.root, settings).check() // the next start
        assertEquals(withSims.sims, settings.settings.value.sims)
    }
}
