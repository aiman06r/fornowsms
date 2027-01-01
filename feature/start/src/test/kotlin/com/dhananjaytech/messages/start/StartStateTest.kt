package com.dhananjaytech.messages.start

import androidx.compose.ui.graphics.toArgb
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.theme.AccentSwatch
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.Playfulness
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.BackupError
import com.dhananjaytech.messages.model.BackupRepository
import com.dhananjaytech.messages.model.BackupState
import com.dhananjaytech.messages.model.DriveCopy
import com.dhananjaytech.messages.model.ImportResult
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.model.RestorePreview
import com.dhananjaytech.messages.model.SimColours
import com.dhananjaytech.messages.model.settings.AppLanguage
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.ThemeMode
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The decisions of first start: which step comes when, and when the app opens. No drawing. */
@OptIn(ExperimentalCoroutinesApi::class)
class StartStateTest {
    private var opened = 0

    private fun TestScope.start(
        graph: FakeAppGraph = firstStartGraph(scope = backgroundScope),
        env: StartEnvironment = PlainEnvironment(),
        saved: List<String>? = null,
    ) = StartState(graph, env, backgroundScope, { opened++ }, saved)

    private fun StartState.effect(): StartEffect? = effects.tryReceive().getOrNull()

    @Test
    fun notNowOpensTheAppAtOnceAndAsksNothing() = runTest(UnconfinedTestDispatcher()) {
        val state = start()
        state.secondary()
        assertEquals(1, opened)
        assertNull(state.effect())
        assertFalse(state.leaving)
    }

    @Test
    fun setAsDefaultAsksAndroidForTheRole() = runTest(UnconfinedTestDispatcher()) {
        val state = start()
        state.primary()
        assertEquals(StartEffect.AskRole, state.effect())
        assertNull(state.step)
        assertEquals(0, opened)
    }

    @Test
    fun aDeclinedRoleKeepsPageThreeAndOpensNothing() = runTest(UnconfinedTestDispatcher()) {
        val state = start()
        state.primary()
        state.roleAnswered()
        assertNull(state.step)
        assertFalse(state.leaving)
        assertEquals(0, opened)
    }

    @Test
    fun aGivenRoleShowsTheMessagesBeingSortedThenOpensTheInbox() = runTest(UnconfinedTestDispatcher()) {
        val graph = firstStartGraph(scope = backgroundScope)
        val state = start(graph)
        state.primary()
        graph.system.current.value = AllSet
        state.roleAnswered()
        assertEquals(Step.IMPORT, state.step)
        state.primary()
        assertTrue(state.leaving)
        assertEquals(1, opened)
        state.complete()
        state.complete()
        assertEquals(1, opened)
    }

    @Test
    fun onlyTheMissingPermissionsAreAskedInOrderAndEachCanBeSkipped() = runTest(UnconfinedTestDispatcher()) {
        val graph = firstStartGraph(scope = backgroundScope)
        val state = start(graph)
        state.primary()
        graph.system.current.value = AllSet.copy(granted = setOf(AppPermission.SMS, AppPermission.PHONE_STATE, AppPermission.EXACT_ALARMS), batteryUnrestricted = false)
        state.roleAnswered()

        assertEquals(Step.CONTACTS, state.step)
        state.effect()
        state.primary()
        assertEquals(StartEffect.AskPermission(AppPermission.CONTACTS), state.effect())
        state.answered()

        assertEquals(Step.NOTIFICATIONS, state.step)
        state.secondary()

        assertEquals(Step.BATTERY, state.step)
        state.primary()
        assertEquals(StartEffect.Open(SystemPage.BATTERY), state.effect())
        graph.system.current.value = graph.system.current.value.copy(batteryUnrestricted = true)
        state.answered()

        assertEquals(Step.IMPORT, state.step)
    }

    @Test
    fun theBatteryStepStaysOnceWhenTheSettingDidNotChange() = runTest(UnconfinedTestDispatcher()) {
        val graph = firstStartGraph(AllSet.copy(batteryUnrestricted = false), backgroundScope)
        val state = start(graph, saved = onStep(Step.BATTERY))
        state.primary()
        assertEquals(StartEffect.Open(SystemPage.BATTERY), state.effect())
        state.answered()
        // Still restricted: the step stays, with "Try again" and "Skip".
        assertEquals(Step.BATTERY, state.step)
        assertTrue(state.opened)

        state.primary()
        assertEquals(StartEffect.Open(SystemPage.APP_INFO), state.effect())
        state.answered()
        // Only once: the second return goes on, whatever the setting says.
        assertEquals(Step.IMPORT, state.step)
    }

    @Test
    fun exactAlarmsAreNotAskedInFirstStart() = runTest(UnconfinedTestDispatcher()) {
        val graph = firstStartGraph(scope = backgroundScope)
        val state = start(graph)
        state.primary()
        graph.system.current.value = AllSet.copy(granted = AllSet.granted - AppPermission.EXACT_ALARMS)
        state.roleAnswered()
        assertEquals(Step.IMPORT, state.step)
        // A step name kept from an older version is read as "no step".
        assertNull(start(saved = listOf("ALARMS", Source.ORGANIZER.name, "0", "0", "1", "ALARMS")).step)
    }

    @Test
    fun anOldPhoneOpensNotificationSettingsInsteadOfADialog() = runTest(UnconfinedTestDispatcher()) {
        val state = start(env = PlainEnvironment(sdk = 30), saved = onStep(Step.NOTIFICATIONS))
        state.primary()
        assertEquals(StartEffect.Open(SystemPage.NOTIFICATIONS), state.effect())
    }

    @Test
    fun comingFromGoogleMessagesShowsTheRcsStepBeforeTheRole() = runTest(UnconfinedTestDispatcher()) {
        val state = start(env = PlainEnvironment(previous = PreviousApp.GOOGLE_MESSAGES))
        assertEquals(Source.GOOGLE, state.source)
        state.primary()
        assertEquals(Step.RCS, state.step)
        assertNull(state.effect())

        state.primary()
        assertEquals(StartEffect.Open(SystemPage.GOOGLE_MESSAGES), state.effect())
        state.answered()
        assertTrue(state.opened)

        state.primary()
        assertEquals(StartEffect.AskRole, state.effect())
    }

    @Test
    fun theRcsStepCanBeSkipped() = runTest(UnconfinedTestDispatcher()) {
        val state = start(env = PlainEnvironment(previous = PreviousApp.GOOGLE_MESSAGES))
        state.primary()
        state.secondary()
        assertEquals(StartEffect.AskRole, state.effect())
    }

    @Test
    fun anAppInstalledFromAFileGetsHelpWhenTheRoleIsBlocked() = runTest(UnconfinedTestDispatcher()) {
        val state = start(env = PlainEnvironment(restricted = true))
        state.primary()
        state.roleAnswered()
        assertEquals(Step.RESTRICTED, state.step)

        state.primary()
        assertEquals(StartEffect.AskRole, state.effect())
        assertEquals(StartEffect.Open(SystemPage.APP_INFO), state.effect())
        state.answered()
        state.primary()
        assertEquals(StartEffect.AskRole, state.effect())

        state.secondary()
        assertEquals(1, opened)
    }

    @Test
    fun alreadyTheDefaultAppWithNothingMissingGoesStraightToTheInbox() = runTest(UnconfinedTestDispatcher()) {
        val state = start(firstStartGraph(AllSet, backgroundScope))
        state.primary()
        assertNull(state.step)
        assertTrue(state.leaving)
    }

    @Test
    fun aRunningReadIsShownEvenWhenTheAppWasAlreadyTheDefault() = runTest(UnconfinedTestDispatcher()) {
        val graph = StagedGraph(firstStartGraph(AllSet, backgroundScope), IndexState(IndexPhase.FIRST_READ, 120, 900))
        val state = StartState(graph, PlainEnvironment(), backgroundScope, { opened++ })
        state.primary()
        assertEquals(Step.IMPORT, state.step)
    }

    @Test
    fun backNeverGoesOnToTheNextQuestion() = runTest(UnconfinedTestDispatcher()) {
        val help = start(saved = onStep(Step.RESTRICTED))
        assertTrue(help.hasBackArrow)
        assertTrue(help.back())
        assertNull(help.step)

        val graph = firstStartGraph(AllSet.copy(granted = setOf(AppPermission.SMS)), backgroundScope)
        Step.entries.filter { it != Step.RCS && it != Step.RESTRICTED }.forEach { step ->
            val asked = start(graph, saved = onStep(step))
            // No arrow on a question of Android, and the phone's Back returns to page 3.
            assertFalse(asked.hasBackArrow)
            assertTrue(asked.back())
            assertNull(asked.step)
            assertFalse(asked.leaving)
        }
        // "Continue" on page 3 then asks the same question again: nothing was answered for the user.
        val contacts = start(graph, saved = onStep(Step.CONTACTS))
        contacts.back()
        contacts.primary()
        assertEquals(Step.CONTACTS, contacts.step)
        assertEquals(0, opened)

        val pages = start()
        assertFalse(pages.back())
    }

    @Test
    fun aPhoneWithNeitherAppIsNotToldItComesFromSmsOrganizer() = runTest(UnconfinedTestDispatcher()) {
        assertEquals(Source.OTHER, start(env = PlainEnvironment(previous = PreviousApp.NONE)).source)
        assertEquals(Source.OTHER, start(env = PlainEnvironment(previous = PreviousApp.OTHER)).source)
        assertEquals(Source.ORGANIZER, start(env = PlainEnvironment(previous = PreviousApp.SMS_ORGANIZER)).source)
    }

    @Test
    fun theTextSizeStepsThroughFourSizesAndStartsAgain() = runTest(UnconfinedTestDispatcher()) {
        val graph = firstStartGraph(scope = backgroundScope)
        val state = start(graph)
        val sizes = List(5) {
            state.nextTextSize()
            graph.settings.settings.value.look.textScale
        }
        assertEquals(listOf(1.15f, 1.3f, 0.9f, 1f, 1.15f), sizes)
    }

    @Test
    fun aFullPhoneKeepsNoChoiceButStillLetsTheUserIn() = runTest(UnconfinedTestDispatcher()) {
        val base = firstStartGraph(scope = backgroundScope)
        val state = StartState(FullPhone(base), PlainEnvironment(), backgroundScope, { opened++ })
        val sim = base.sims.sims.value.first()
        var told = 0
        backgroundScope.launch { state.writes.full.collect { told++ } }

        state.pickAccent(AccentSwatch.Teal.light.toArgb())
        state.pickMode(ThemeMode.BLACK)
        state.nextTextSize()
        state.pickLanguage(AppLanguage.TAMIL)
        state.renameSim(sim, "Home")
        state.nextSimColour(sim, SimColours[1])

        // Nothing was changed, the user was told, and nothing closed the app.
        assertEquals(AppSettings(), base.settings.settings.value)
        assertTrue(told > 0)
        state.secondary()
        assertEquals(1, opened)
    }

    @Test
    fun aFullPhoneStillReachesTheInboxAfterTheRole() = runTest(UnconfinedTestDispatcher()) {
        val base = firstStartGraph(scope = backgroundScope)
        val state = StartState(FullPhone(base), PlainEnvironment(), backgroundScope, { opened++ })
        state.primary()
        base.system.current.value = AllSet
        state.roleAnswered()
        assertEquals(Step.IMPORT, state.step)
        state.primary()
        state.complete()
        assertEquals(1, opened)
    }

    @Test
    fun aBackupFileIsCheckedThenRestoredAndTheStepGoesOn() = runTest(UnconfinedTestDispatcher()) {
        val graph = firstStartGraph(AllSet, backgroundScope)
        val state = start(graph, saved = onStep(Step.IMPORT))
        // "Restore a backup" opens the sheet that says where the backups are. Only "Choose a file" opens the file window.
        state.secondary()
        assertEquals(Restore.Choose, state.restore)
        assertNull(state.effect())
        state.pickBackup()
        assertEquals(StartEffect.PickBackup, state.effect())

        // The file window was closed without a file: the sheet stays as it is.
        state.backupPicked(null)
        assertEquals(Restore.Choose, state.restore)

        state.backupPicked("content://backups/phone.backup")
        assertEquals(12, (state.restore as Restore.Ready).preview.new)

        state.startRestore()
        assertEquals(Restore.Running, state.restore)
        // "Choose another file" cannot give up a restore that is running.
        state.closeRestore()
        assertEquals(Restore.Running, state.restore)
        testScheduler.advanceTimeBy(5_000)
        assertNull(state.restore)
        assertEquals(12, graph.backup.lastResult.value?.added)
        assertEquals(Step.IMPORT, state.step)
    }

    @Test
    fun aBackupWithAPasswordAsksForItAndABadFileSaysSo() = runTest(UnconfinedTestDispatcher()) {
        val base = firstStartGraph(AllSet, backgroundScope)
        val told = MutableStateFlow(BackupState(jobError = BackupError.PASSWORD_NEEDED))
        val graph = object : AppGraph by base {
            override val backup: BackupRepository = object : BackupRepository by base.backup {
                override val state: StateFlow<BackupState> = told
                override suspend fun prepareRestore(uri: String?, secret: String?): RestorePreview? =
                    if (secret == "plum") base.backup.prepareRestore(uri, secret) else null
            }
        }
        val state = StartState(graph, PlainEnvironment(), backgroundScope, { opened++ }, onStep(Step.IMPORT))
        state.backupPicked("content://backups/phone.backup")
        assertEquals(Restore.Locked(wrong = false), state.restore)

        told.value = BackupState(jobError = BackupError.WRONG_PASSWORD)
        state.unlockBackup("pear")
        assertEquals(Restore.Locked(wrong = true), state.restore)

        state.unlockBackup("plum")
        assertTrue(state.restore is Restore.Ready)

        // Closed without "Restore": the file is given up.
        state.closeRestore()
        assertNull(state.restore)

        told.value = BackupState(jobError = BackupError.BAD_FILE)
        state.backupPicked("content://downloads/holiday.jpg")
        assertEquals(Restore.Failed(BackupError.BAD_FILE), state.restore)
    }

    /** A new phone: nobody is signed in, the copy has the password of the old phone, and nothing else is switched on. */
    @Test
    fun aBackupFromGoogleDriveNeedsTheAccountAndThePassword() = runTest(UnconfinedTestDispatcher()) {
        val base = firstStartGraph(AllSet, backgroundScope)
        val told = MutableStateFlow(BackupState())
        val read = mutableListOf<Pair<String?, String?>>()
        var windows = 0
        var copies: List<DriveCopy>? = listOf(DriveCopy("a", "Pixel 9", 5, 4_600_000, locked = true, thisPhone = false))
        val graph = object : AppGraph by base {
            override val backup: BackupRepository = object : BackupRepository by base.backup {
                override val state: StateFlow<BackupState> = told
                override fun signInToDrive(email: String?) { windows++; told.value = BackupState() }
                override suspend fun setDriveAccount(account: String?) { told.update { it.copy(driveAccount = account) } }
                override suspend fun driveCopies() = copies
                override suspend fun prepareRestore(uri: String?, secret: String?): RestorePreview? {
                    read += uri to secret
                    if (secret != "plum") told.update { it.copy(jobError = if (secret == null) BackupError.PASSWORD_NEEDED else BackupError.WRONG_PASSWORD) }
                    return if (secret == "plum") base.backup.prepareRestore(uri, secret) else null
                }
            }
        }
        val before = graph.settings.settings.value
        val state = StartState(graph, PlainEnvironment(), backgroundScope, { opened++ }, onStep(Step.IMPORT))
        state.secondary()
        state.pickFromDrive()
        assertEquals<Any?>(Restore.Choose to 1, state.restore to windows, "the sheet stays while Google's window is open")
        // "No" in that window.
        told.value = BackupState(jobError = BackupError.SIGN_IN_NEEDED)
        assertEquals(Restore.Failed(BackupError.SIGN_IN_NEEDED), state.restore)
        state.pickFromDrive()
        told.value = BackupState(driveAccount = "asha@example.com")
        assertEquals(Restore.Copies(copies), state.restore)

        state.copyPicked(copies!!.single())
        assertEquals(Restore.Locked(wrong = false), state.restore)
        assertTrue(state.fromDrive)
        state.unlockBackup("pear")
        assertEquals(Restore.Locked(wrong = true), state.restore)
        state.unlockBackup("plum")
        assertTrue(state.restore is Restore.Ready)
        assertEquals(listOf<Pair<String?, String?>>("drive:a" to null, "drive:a" to "pear", "drive:a" to "plum"), read)
        assertEquals(before, graph.settings.settings.value)

        // Google took the right away: the next tap asks again.
        copies = null
        told.update { it.copy(jobError = BackupError.SIGN_IN_NEEDED) }
        state.pickFromDrive()
        assertEquals(Restore.Failed(BackupError.SIGN_IN_NEEDED), state.restore)
        state.pickFromDrive()
        assertEquals(3, windows)
        // A file that is chosen meanwhile wins over Google's window.
        state.backupPicked("content://backups/phone.backup")
        told.value = BackupState(driveAccount = "asha@example.com", jobError = BackupError.PASSWORD_NEEDED)
        assertEquals(Restore.Locked(wrong = false), state.restore)
        assertFalse(state.fromDrive)
    }

    @Test
    fun theSwitchForLookAndSettingsReachesTheBackup() = runTest(UnconfinedTestDispatcher()) {
        val base = firstStartGraph(AllSet, backgroundScope)
        val asked = mutableListOf<Boolean?>()
        var dropped = 0
        val graph = object : AppGraph by base {
            override val backup: BackupRepository = object : BackupRepository by base.backup {
                override suspend fun startRestore(withSettings: Boolean?) {
                    asked += withSettings
                }
                override suspend fun dropRestore() {
                    dropped++
                }
            }
        }
        val state = StartState(graph, PlainEnvironment(), backgroundScope, { opened++ }, onStep(Step.IMPORT))
        // The sheet was closed before a file was chosen: there is no checked file to give up.
        state.secondary()
        state.closeRestore()
        assertNull(state.restore)
        assertEquals(0, dropped)

        state.backupPicked("content://backups/phone.backup")
        state.startRestore(withSettings = false)
        state.backupPicked("content://backups/phone.backup")
        state.startRestore()
        assertEquals(listOf<Boolean?>(false, true), asked)
    }

    /** Only the words about the error are closed. Settings then offers "Continue" for the rest. */
    @Test
    fun closingAFailedRestoreKeepsItForLater() = runTest(UnconfinedTestDispatcher()) {
        val base = firstStartGraph(AllSet, backgroundScope)
        val told = MutableStateFlow(BackupState())
        val begun = MutableStateFlow<ImportResult?>(null)
        var dropped = 0
        val graph = object : AppGraph by base {
            override val backup: BackupRepository = object : BackupRepository by base.backup {
                override val state: StateFlow<BackupState> = told
                override val openRestore: StateFlow<ImportResult?> = begun
                override suspend fun startRestore(withSettings: Boolean?) {
                    begun.value = ImportResult(added = 3, alreadyThere = 0, failed = 0, total = 12)
                    told.value = BackupState(jobError = BackupError.NO_SPACE)
                }
                override suspend fun dropRestore() { dropped++ }
            }
        }
        val state = StartState(graph, PlainEnvironment(), backgroundScope, { opened++ }, onStep(Step.IMPORT))
        state.backupPicked("content://backups/phone.backup")
        state.startRestore()
        assertEquals(Restore.Failed(BackupError.NO_SPACE), state.restore)
        state.closeRestore()
        assertNull(state.restore)
        assertEquals(0, dropped)

        // A file that was only looked at is still given up.
        begun.value = null
        told.value = BackupState()
        state.backupPicked("content://backups/phone.backup")
        state.closeRestore()
        assertEquals(1, dropped)
    }

    @Test
    fun aRestoreThatFindsThePhoneFullSaysSoAndClosesNothing() = runTest(UnconfinedTestDispatcher()) {
        val base = firstStartGraph(AllSet, backgroundScope)
        val graph = object : AppGraph by base {
            override val backup: BackupRepository = object : BackupRepository by base.backup {
                override suspend fun startRestore(withSettings: Boolean?) = throw IOException("No space left on device")
            }
        }
        val state = StartState(graph, PlainEnvironment(), backgroundScope, { opened++ }, onStep(Step.IMPORT))
        state.backupPicked("content://backups/phone.backup")
        state.startRestore()
        assertEquals(Restore.Failed(BackupError.NO_SPACE), state.restore)
        state.primary()
        state.complete()
        assertEquals(1, opened)
    }

    @Test
    fun aRotationKeepsTheStep() = runTest(UnconfinedTestDispatcher()) {
        val state = start(env = PlainEnvironment(previous = PreviousApp.GOOGLE_MESSAGES))
        state.primary()
        val again = start(env = PlainEnvironment(previous = PreviousApp.GOOGLE_MESSAGES), saved = state.save())
        assertEquals(Step.RCS, again.step)
        assertEquals(Source.GOOGLE, again.source)
    }

    @Test
    fun everyChoiceIsSavedAtOnce() = runTest(UnconfinedTestDispatcher()) {
        val graph = firstStartGraph(scope = backgroundScope)
        val state = start(graph)
        val sim = graph.sims.sims.value.first()

        state.pickAccent(AccentSwatch.Teal.light.toArgb())
        state.pickMode(ThemeMode.BLACK)
        state.pickLanguage(AppLanguage.TAMIL)
        state.renameSim(sim, "  Home number long ")
        state.nextSimColour(sim, SimColours[1])

        val saved = graph.settings.settings.value
        assertEquals(AccentSwatch.Teal.light.toArgb(), saved.look.accent)
        assertEquals(ThemeMode.BLACK, saved.look.mode)
        assertEquals(AppLanguage.TAMIL, saved.language.app)
        assertEquals("Home numbe", saved.sims.looks.getValue(sim.id.value).label)
        assertEquals(SimColours[2], saved.sims.looks.getValue(sim.id.value).colour)
        assertFalse(saved.startDone)
    }

    @Test
    fun everyPocketGetsItsFactFromTheLastMessageThatLandsInIt() {
        WelcomePockets.indices.forEach { pocket ->
            val into = Slips.filter { it.pocket == pocket }
            assertEquals(1, into.count { it.fact })
            assertTrue(into.single { it.fact } === into.maxBy { it.start })
        }
        // The amount on Transactions is the debit's, and the due date on Bills is the power bill's.
        assertEquals(R.string.start_raw_bank, Slips.single { it.fact && it.pocket == 0 }.text)
        assertEquals(R.string.start_raw_power, Slips.single { it.fact && it.pocket == 1 }.text)
        assertTrue(DebitSlip === Slips.single { it.fact && it.pocket == 0 })
    }

    @Test
    fun theDotBeforeTheAmountFollowsTheMotionSetting() {
        val normal = AppMotion(MotionLevel.Full, 1f)
        val calm = AppMotion(MotionLevel.Full, 1f, Playfulness.Calm)
        // Normal: the flying message brings it, so it is there the moment the message lands.
        assertEquals(0f, markShown(DebitLands - 1f, normal))
        assertEquals(1f, markShown(DebitLands, normal))
        // Calm: it fades in over 100 ms.
        assertEquals(0f, markShown(DebitLands, calm))
        assertEquals(0.5f, markShown(DebitLands + 50f, calm))
        assertEquals(1f, markShown(IntroEnd, calm))
        // Reduced and Off: no decoration.
        assertEquals(0f, markShown(IntroEnd, AppMotion(MotionLevel.Reduced, 1f)))
        assertEquals(0f, markShown(IntroEnd, AppMotion(MotionLevel.Off, 1f)))
    }
}
