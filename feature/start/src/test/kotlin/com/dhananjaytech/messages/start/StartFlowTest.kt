package com.dhananjaytech.messages.start

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import com.dhananjaytech.messages.model.RestorePreview
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.theme.AccentSwatch
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.BackupRepository
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.model.SimColours
import com.dhananjaytech.messages.model.SystemState
import com.dhananjaytech.messages.model.settings.AppLanguage
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.ThemeMode
import com.dhananjaytech.messages.testing.PHONE
import com.dhananjaytech.messages.testing.SHOTS_DIR
import com.dhananjaytech.messages.testing.assertSizes
import com.github.takahirom.roborazzi.captureRoboImage
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The important taps of first start, on the real screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE)
class StartFlowTest {
    @get:Rule val rule = createComposeRule()

    private var opened = 0

    private fun show(
        graph: AppGraph = firstStartGraph(),
        page: Int = 0,
        motion: MotionLevel = MotionLevel.Off,
        saved: List<String>? = null,
        env: StartEnvironment = PlainEnvironment(),
    ): AppGraph {
        rule.setContent { Themed(graph, motion) { StartFlow(graph, env, done = { opened++ }, firstPage = page, saved = saved) } }
        return graph
    }

    /**
     * In place of `performScrollTo`, which can run without end for the last control of a page. The same as in
     * :feature:look (`Stage.kt`); it moves to :core:testing.
     */
    private fun SemanticsNodeInteraction.intoView(): SemanticsNodeInteraction {
        fun step(before: Float, after: Float) = if (before < 0) before else if (after > 0) after else 0f
        repeat(4) {
            val node = fetchSemanticsNode()
            val list = generateSequence(node.parent) { it.parent }.firstOrNull { SemanticsActions.ScrollBy in it.config } ?: return this
            val room = list.boundsInRoot
            val at = Rect(node.positionInRoot, node.size.toSize())
            val x = if (SemanticsProperties.HorizontalScrollAxisRange in list.config) step(at.left - room.left, at.right - room.right) else 0f
            val y = if (SemanticsProperties.VerticalScrollAxisRange in list.config) step(at.top - room.top, at.bottom - room.bottom) else 0f
            if (x == 0f && y == 0f) return this
            rule.runOnUiThread { list.config[SemanticsActions.ScrollBy].action?.invoke(x, y) }
            rule.waitForIdle()
        }
        return this
    }

    @Test
    fun withMotionOffTheFirstPageIsCompleteAtOnce() {
        show()
        rule.onNodeWithText("Every SMS in its place").assertIsDisplayed()
        rule.onNodeWithText("Start").assertIsDisplayed()
        rule.onNodeWithContentDescription("Transactions, −₹1,856").assertIsDisplayed()
        rule.onNodeWithContentDescription("School, 4 Jan").assertIsDisplayed()
    }

    @Test
    fun withFullMotionThePageCanBeReadAndUsedBeforeTheShowEnds() {
        rule.mainClock.autoAdvance = false
        show(motion = MotionLevel.Full)
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithText("Every SMS in its place").assertIsDisplayed()
        rule.onNodeWithText("Start").assertIsDisplayed().performClick()
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText("Your old SMS come along").assertIsDisplayed()
    }

    @Test
    fun welcomeTouchLeavesTheComparisonSweepForTheSecondPage() {
        show(motion = MotionLevel.Full)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Start").performTouchInput { click() }
        rule.mainClock.advanceTimeBy(400)
        val seam = rule.onNodeWithContentDescription("Compare before and after")
        fun sorted() = seam.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        val before = sorted()
        assertTrue(before < 4f)
        seam.performTouchInput { click() }
        rule.mainClock.advanceTimeBy(700)
        assertEquals(before, sorted())
    }

    @Test
    fun aPocketCanBeTappedWhileTheMessagesStillFly() {
        rule.mainClock.autoAdvance = false
        show(motion = MotionLevel.Full)
        rule.mainClock.advanceTimeBy(300)
        rule.onNodeWithContentDescription("Bills, 28 Dec").performClick()
        rule.mainClock.autoAdvance = true
        rule.onNodeWithContentDescription("Bills, 28 Dec").assertIsDisplayed()
    }

    @Test
    fun theThreePagesFollowEachOtherAndBackReturns() {
        show()
        rule.onNodeWithText("Start").performClick()
        rule.onNodeWithText("Your old SMS come along").assertIsDisplayed()
        rule.onNodeWithText("Continue").performClick()
        rule.onNodeWithText("Make it yours").assertIsDisplayed()
        rule.onNodeWithText("Set as default SMS app").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Your old SMS come along").assertIsDisplayed()
        assertEquals(0, opened)
    }

    @Test
    fun notNowOpensTheAppWithoutTheRole() {
        val graph = show(page = 2)
        rule.onNodeWithText("Not now").performClick()
        rule.waitForIdle()
        assertEquals(1, opened)
        assertFalse(graph.system.state.value.isDefaultSmsApp)
    }

    @Test
    fun aColourAndAModeAreSavedAndShownAtOnce() {
        val graph = show(page = 2)
        rule.onNodeWithText("Auto").assertIsDisplayed()
        rule.onNodeWithContentDescription("Teal").performClick()
        rule.onNodeWithText("Black").performClick()
        rule.waitForIdle()
        val look = graph.settings.settings.value.look
        assertEquals(AccentSwatch.Teal.light.toArgb(), look.accent)
        assertEquals(ThemeMode.BLACK, look.mode)
        rule.onNodeWithContentDescription("Preview of your inbox").assertIsDisplayed()
    }

    @Test
    fun aSimNameIsSavedWhileTyping() {
        val graph = show(page = 2)
        // The name and the colour come only after a tap on a SIM card.
        rule.onNodeWithContentDescription("Name of SIM 1").assertDoesNotExist()
        rule.onNodeWithContentDescription("Change the colour of SIM 1").assertDoesNotExist()
        rule.onNodeWithText("SIM 1").performClick()
        rule.onNodeWithContentDescription("Name of SIM 1").performTextReplacement("Home")
        rule.waitForIdle()
        val sim = graph.sims.sims.value.first()
        assertEquals("Home", graph.settings.settings.value.sims.looks.getValue(sim.id.value).label)
    }

    @Test
    fun aTapOnASimCardChoosesItAndTheDotGivesItsNextColour() {
        val graph = show(page = 2)
        rule.onNodeWithText("SIM 1").performClick()
        rule.onNodeWithContentDescription("Name of SIM 1").assertIsDisplayed()
        rule.onNodeWithText("SIM 2").performClick()
        rule.onNodeWithContentDescription("Name of SIM 1").assertDoesNotExist()
        rule.onNodeWithContentDescription("Name of SIM 2").assertIsDisplayed()
        rule.onNodeWithContentDescription("Change the colour of SIM 2").performClick()
        rule.waitForIdle()
        val sim = graph.sims.sims.value[1]
        assertTrue(graph.settings.settings.value.sims.looks.getValue(sim.id.value).colour in SimColours)
    }

    @Test
    fun theLanguageIsChosenAtTheTopOfTheFirstPage() {
        val graph = show()
        rule.onNode(hasContentDescription("Language", substring = true)).performClick()
        rule.onNodeWithText("தமிழ்").performClick()
        rule.waitForIdle()
        assertEquals(AppLanguage.TAMIL, graph.settings.settings.value.language.app)
    }

    @Test
    fun talkBackMovesTheSeamOneRowAtATime() {
        show(page = 1)
        val seam = rule.onNodeWithContentDescription("Compare before and after")
        seam.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "4 of 6 sorted"))
        seam.performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
        rule.waitForIdle()
        seam.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "2 of 6 sorted"))
        seam.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(2f, 0f..6f, 5)),
        )
    }

    @Test
    fun peopleFromSmsOrganizerSeeWhatIsHereAndWhatStays() {
        show(page = 1)
        rule.onNodeWithText("Stars, folders, reminders").performClick()
        rule.onNodeWithText("From SMS Organizer").assertIsDisplayed()
        rule.onNodeWithText("All SMS on this phone").assertIsDisplayed()
        rule.onNodeWithText("Stars, own folders and own reminders").assertIsDisplayed()
    }

    @Test
    fun aPermissionStepCanBeSkipped() {
        show(firstStartGraph(AllSet.copy(granted = emptySet())), page = 2, saved = onStep(Step.CONTACTS))
        rule.onNodeWithText("Show names from your contacts").assertIsDisplayed()
        rule.onNodeWithText("Skip").performClick()
        rule.onNodeWithText("Know when an SMS arrives").assertIsDisplayed()
        // No arrow on a question of Android: it would look like "one question back".
        rule.onNodeWithContentDescription("Back").assertDoesNotExist()
        rule.onNodeWithText("Skip").performClick()
        // Exact alarms are not asked here any more: the next step is the last one.
        rule.onNodeWithText("Open inbox").assertIsDisplayed()
        assertEquals(0, opened)
    }

    @Test
    fun aPhoneWithNeitherAppSeesNoAppNameOnPageTwo() {
        show(page = 1, env = PlainEnvironment(previous = PreviousApp.NONE))
        // The tag on the line says "Before" (in the picture start_2_sorted_other; TalkBack reads the line as one control).
        rule.onNodeWithText("Google Messages").assertDoesNotExist()
        rule.onNodeWithText("Stars, folders, reminders").assertDoesNotExist()
        rule.onNodeWithText("Coming from SMS Organizer?").performClick()
        rule.onNodeWithText("From SMS Organizer").assertIsDisplayed()
    }

    @Test
    fun aaStepsTheTextSizeAndSavesIt() {
        val graph = show(page = 2)
        rule.onNodeWithContentDescription("Text size, 100%").performClick()
        rule.waitForIdle()
        assertEquals(1.15f, graph.settings.settings.value.look.textScale)
        rule.onNodeWithContentDescription("Text size, 115%").performClick()
        rule.onNodeWithContentDescription("Text size, 130%").performClick()
        rule.onNodeWithContentDescription("Text size, 90%").assertIsDisplayed()
        rule.onNodeWithText("Set as default SMS app").assertIsDisplayed()
    }

    @Test
    fun theBatteryStepShowsTheStepsOfThisPhonesMakerAndCanBeSkipped() {
        val graph = firstStartGraph(AllSet.copy(batteryUnrestricted = false))
        show(graph, page = 2, saved = onStep(Step.BATTERY, opened = true), env = PlainEnvironment(maker = Maker.OPPO))
        val words = RuntimeEnvironment.getApplication().resources
        val app = words.getString(DesignR.string.app_name)
        words.getStringArray(DesignR.array.common_steps_oppo).forEachIndexed { number, line -> rule.onNodeWithText("${number + 1}. ${line.format(app)}").assertIsDisplayed() }
        rule.onNodeWithText("Try again").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").assertDoesNotExist()
        rule.onNodeWithText("Skip").performClick()
        rule.onNodeWithText("Open inbox").assertIsDisplayed()
    }

    @Test
    fun onAFullPhoneTheChoiceIsNotKeptTheUserIsToldAndTheAppStillOpens() {
        val base = firstStartGraph()
        show(FullPhone(base), page = 2)
        rule.onNodeWithContentDescription("Teal").performClick()
        rule.onNodeWithText("The phone is full, so nothing was changed").assertIsDisplayed()
        assertEquals(AppSettings(), base.settings.settings.value)
        rule.onNodeWithText("Not now").performClick()
        rule.waitForIdle()
        assertEquals(1, opened)
    }

    @Test
    fun aPhoneWithFewSmsIsOfferedItsBackupOnTheLastStep() {
        show(StagedGraph(firstStartGraph(AllSet), chats = 2), page = 2, saved = onStep(Step.IMPORT))
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Restore a backup").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("All sorted").assertIsDisplayed()
        rule.onNodeWithText("Open inbox").assertIsDisplayed()
        rule.assertSizes()
        rule.onRoot().captureRoboImage("$SHOTS_DIR/start_step_import_restore.png")
        // The app cannot list the files of an earlier installation, so it never says "No backup found": it says where they are.
        rule.onNodeWithText("Restore a backup").performClick()
        rule.onNodeWithText("Your backups are in Documents > Messages. Choose the newest file.").assertIsDisplayed()
        rule.onNodeWithText("Choose a file").assertIsDisplayed()
        rule.assertSizes()
    }

    @Test
    fun theFileWindowOpensInDocumentsMessagesForAnyKindOfFile() {
        val intent = BackupFile().createIntent(RuntimeEnvironment.getApplication(), arrayOf("*/*"))
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
        assertEquals("*/*", intent.type)
        @Suppress("DEPRECATION") val opens = intent.getParcelableExtra<Uri>(DocumentsContract.EXTRA_INITIAL_URI)
        assertEquals("content://com.android.externalstorage.documents/document/primary%3ADocuments%2FMessages", opens.toString())
    }

    @Test
    fun withTheSwitchOffTheBackupKeepsItsLookAndSettings() {
        val base = firstStartGraph(AllSet)
        val asked = mutableListOf<Boolean?>()
        val graph = object : AppGraph by base {
            override val backup: BackupRepository = object : BackupRepository by base.backup {
                override suspend fun startRestore(withSettings: Boolean?) {
                    asked += withSettings
                }
            }
        }
        var state: StartState? = null
        rule.setContent {
            Themed(graph) {
                val scope = rememberCoroutineScope()
                val start = remember { StartState(graph, PlainEnvironment(), scope, { }, onStep(Step.IMPORT)).also { state = it } }
                Page { RestoreSheet(graph, start) { } }
            }
        }
        rule.runOnIdle { state!!.backupPicked("content://backups/phone.backup") }
        rule.onNode(isToggleable()).assertIsOn().performClick().assertIsOff()
        rule.onNodeWithText("Restore").performClick()
        rule.waitUntil(5_000) { asked.isNotEmpty() }
        assertEquals(listOf<Boolean?>(false), asked)
    }

    /** Only in a build that has a client for Google Drive. */
    @Test
    fun aBackupOnGoogleDriveCanBeChosen() {
        val base = firstStartGraph(AllSet)
        var ready by mutableStateOf(false)
        var read: String? = null
        val graph = object : AppGraph by base {
            override val backup: BackupRepository = object : BackupRepository by base.backup {
                override val isDriveSetUp get() = ready
                override suspend fun prepareRestore(uri: String?, secret: String?) = base.backup.prepareRestore(uri, secret).also { read = uri }
            }
        }
        var state: StartState? = null
        rule.setContent {
            Themed(graph) {
                val scope = rememberCoroutineScope()
                val start = remember { StartState(graph, PlainEnvironment(), scope, { }, onStep(Step.IMPORT)).also { state = it } }
                Page { RestoreSheet(graph, start) { } }
            }
        }
        rule.runOnIdle { state!!.secondary() }
        rule.onNodeWithText("Choose a file").assertIsDisplayed()
        rule.onNodeWithText("Google Drive").assertDoesNotExist()
        ready = true
        rule.onNodeWithText("Google Drive").performClick()
        rule.onNodeWithText("Pixel 6a").performClick()
        rule.waitForIdle()
        assertEquals("drive:copy-2", read)
        rule.onNodeWithText("Restore").assertIsEnabled()
        // Back to the list, not to the files of the phone.
        rule.onNodeWithText("Choose another file").performClick()
        rule.onNodeWithText("Pixel 9").assertIsDisplayed()
    }

    /** The app was installed again and the phone still has every message: the look, the settings and lost pictures are what is missing. */
    @Test
    fun aBackupWithoutNewMessagesCanStillBringTheRest() {
        for ((pictures, withSettings) in listOf(0 to true, 2 to false)) assertTrue(RestorePreview(1, "Pixel 9", 9, 0, 1, 2, pictures, false, picturesToAdd = pictures).brings(withSettings))
        val base = firstStartGraph(AllSet)
        val graph = object : AppGraph by base {
            override val backup: BackupRepository = object : BackupRepository by base.backup {
                override suspend fun prepareRestore(uri: String?, secret: String?) = base.backup.prepareRestore(uri, secret)!!.copy(new = 0, incompletePictures = 1)
            }
        }
        var state: StartState? = null
        rule.setContent {
            Themed(graph) {
                val scope = rememberCoroutineScope()
                val start = remember { StartState(graph, PlainEnvironment(), scope, { }, onStep(Step.IMPORT)).also { state = it } }
                Page { RestoreSheet(graph, start) { } }
            }
        }
        rule.runOnIdle { state!!.backupPicked("content://backups/phone.backup") }
        rule.onNodeWithText("Some pictures could not be read").assertExists()
        rule.onNodeWithText("Restore").assertIsEnabled()
        rule.onNode(isToggleable()).performClick()
        rule.onNodeWithText("Restore").assertIsNotEnabled()
    }

    @Test
    fun aPhoneWithManySmsIsNotAskedAboutABackup() {
        show(firstStartGraph(AllSet), page = 2, saved = onStep(Step.IMPORT))
        rule.waitUntil(5_000) { rule.onAllNodesWithText("All sorted").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Restore a backup").assertDoesNotExist()
    }

    @Test
    fun theBackupSheetSaysWhatTheFileHoldsAndRestoreWritesIt() {
        val graph = firstStartGraph(AllSet)
        var state: StartState? = null
        var closed = 0
        rule.setContent {
            Themed(graph) {
                val scope = rememberCoroutineScope()
                val start = remember { StartState(graph, PlainEnvironment(), scope, { opened++ }, onStep(Step.IMPORT)).also { state = it } }
                Page { if (closed == 0) RestoreSheet(graph, start) { closed++ } }
            }
        }
        rule.runOnIdle { state!!.backupPicked("content://backups/phone.backup") }
        rule.onNodeWithText("Pixel 9", substring = true).assertIsDisplayed()
        rule.onNodeWithText("12 are not on this phone yet").assertIsDisplayed()
        rule.onNodeWithText("Also restore my look and settings").assertIsDisplayed()
        rule.onNode(isToggleable()).assertIsOn()
        rule.onNodeWithText("Choose another file").assertIsDisplayed()
        rule.assertSizes()
        rule.onNodeWithText("Restore").performClick()
        rule.waitUntil(10_000) { graph.backup.lastResult.value != null }
        rule.waitForIdle()
        assertEquals(12, graph.backup.lastResult.value?.added)
        assertEquals(null, state!!.restore)
    }

    @Test
    fun theInboxCanBeOpenedWhileOldMessagesAreStillRead() {
        val graph = StagedGraph(firstStartGraph(AllSet), IndexState(IndexPhase.FIRST_READ, 1240, 3600))
        show(graph, page = 2, saved = onStep(Step.IMPORT))
        rule.onNodeWithText("Sorting your SMS").assertIsDisplayed()
        rule.onNodeWithContentDescription("1,240 of 3,600 SMS sorted").assertIsDisplayed()
        rule.onNodeWithText("Open inbox").performClick()
        rule.waitForIdle()
        assertEquals(1, opened)
    }

    @Test
    fun withFullMotionTheInboxOpensBeforeTheNextFrame() {
        val graph = StagedGraph(firstStartGraph(AllSet), IndexState(IndexPhase.FIRST_READ, 10, 20))
        show(graph, page = 2, motion = MotionLevel.Full, saved = onStep(Step.IMPORT))
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Open inbox").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun aFactComesUpWhenItsOwnMessageLandsNotWhenAnotherOneDoes() {
        rule.mainClock.autoAdvance = false
        val graph = firstStartGraph()
        val intro = PocketsIntro(plays = true, fades = false)
        rule.setContent { Themed(graph, MotionLevel.Full) { PocketsStage(intro, pull = false, Modifier.fillMaxSize()) } }
        // The salary (lands at 340) and the card statement (405) are in their pockets; the debit and the power bill are not.
        rule.mainClock.advanceTimeBy(560)
        assertEquals(HiddenDrop, intro.physics.drop[0].value)
        assertEquals(HiddenDrop, intro.physics.drop[1].value)
        // The debit landed at 665: its amount comes up. The power bill lands at 795.
        rule.mainClock.advanceTimeBy(180)
        assertTrue(intro.physics.drop[0].value <= RiseFrom)
        assertEquals(HiddenDrop, intro.physics.drop[1].value)
        rule.mainClock.advanceTimeBy(300)
        assertEquals(0f, intro.physics.drop[0].value)
        assertEquals(0f, intro.physics.drop[1].value)
    }

    // ---- Sizes (review 3, report 08): no text under 11 sp, nothing to tap under 48 dp ----

    @Test
    fun sizesOnPageOne() {
        show()
        rule.assertSizes()
    }

    @Test
    fun sizesOnPageOneWithTheLanguageSheet() {
        show()
        rule.onNode(hasContentDescription("Language", substring = true)).performClick()
        rule.onNodeWithText("தமிழ்").assertIsDisplayed()
        rule.assertSizes()
    }

    @Test
    fun sizesOnPageTwoWithItsSheet() {
        show(page = 1)
        rule.assertSizes()
        rule.onNodeWithText("Stars, folders, reminders").performClick()
        rule.onNodeWithText("From SMS Organizer").assertIsDisplayed()
        rule.assertSizes()
    }

    @Test
    fun sizesOnPageTwoFromGoogleMessagesWithItsSheet() {
        show(page = 1, env = PlainEnvironment(previous = PreviousApp.GOOGLE_MESSAGES))
        rule.assertSizes()
        rule.onNodeWithText(string(R.string.start_rcs_row)).performClick()
        rule.onNodeWithText(string(R.string.start_rcs_text)).assertIsDisplayed()
        rule.assertSizes()
    }

    @Test
    fun sizesOnPageTwoWithoutAnOldApp() {
        show(page = 1, env = PlainEnvironment(previous = PreviousApp.NONE))
        rule.assertSizes()
    }

    @Test
    fun sizesOnPageThreeWithASimChosen() {
        show(page = 2)
        rule.assertSizes()
        rule.onNodeWithText("SIM 1").performClick()
        rule.onNodeWithContentDescription("Name of SIM 1").assertIsDisplayed()
        rule.assertSizes()
    }

    @Test fun sizesOnTheRcsStep() = sizesOn(Step.RCS, FirstStart)
    @Test fun sizesOnTheRestrictedStep() = sizesOn(Step.RESTRICTED, FirstStart)
    @Test fun sizesOnTheContactsStep() = sizesOn(Step.CONTACTS, AllSet.copy(granted = emptySet()))
    @Test fun sizesOnTheNotificationsStep() = sizesOn(Step.NOTIFICATIONS, AllSet.copy(granted = emptySet()))
    @Test fun sizesOnTheBatteryStep() = sizesOn(Step.BATTERY, AllSet.copy(batteryUnrestricted = false))

    @Test
    fun sizesOnTheImportStep() {
        show(StagedGraph(firstStartGraph(AllSet), IndexState(IndexPhase.FIRST_READ, 1240, 3600), chats = 2), page = 2, saved = onStep(Step.IMPORT))
        rule.assertSizes()
    }

    private fun sizesOn(step: Step, system: SystemState) {
        show(firstStartGraph(system), page = 2, saved = onStep(step), env = PlainEnvironment(maker = Maker.XIAOMI))
        rule.assertSizes()
    }

    private fun string(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    /** Five moments of the first second, as pictures: the green line under the debit's amount ends as the dot before the fact. */
    @Test
    fun theDebitIsFollowedIntoItsPocket() {
        rule.mainClock.autoAdvance = false
        show(motion = MotionLevel.Full)
        var now = 0L
        listOf(280L, 450L, 590L, 720L, 1200L).forEachIndexed { number, time ->
            rule.mainClock.advanceTimeBy(time - now)
            now = time
            rule.onRoot().captureRoboImage("$SHOTS_DIR/start_1_flight_${number + 1}.png")
        }
        rule.onNodeWithContentDescription("Transactions, −₹1,856").assertIsDisplayed()
    }

    /** The page as it is with the keyboard open: the keyboard takes the lower 300 dp, as the inset does on a phone. */
    @Test
    fun theSimNameIsInViewAboveTheKeyboard() {
        val graph = firstStartGraph()
        rule.setContent {
            Themed(graph) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) { StartFlow(graph, PlainEnvironment(), done = { }, firstPage = 2) }
                    KeyboardPicture(Modifier.fillMaxWidth().height(300.dp))
                }
            }
        }
        rule.onNodeWithText("SIM 1").intoView().performClick()
        rule.onNodeWithContentDescription("Name of SIM 1").intoView().performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Name of SIM 1").assertIsFocused().assertIsDisplayed()
        rule.onNodeWithText("Set as default SMS app").assertIsDisplayed()
        rule.onNodeWithContentDescription("Name of SIM 1").performTextReplacement("Home")
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Name of SIM 1").assertIsDisplayed()
        rule.onRoot().captureRoboImage("$SHOTS_DIR/start_3_look_keyboard.png")
    }
}

/** A plain drawing of a keyboard, so the picture shows what is left of the screen. */
@Composable
private fun KeyboardPicture(modifier: Modifier) {
    Canvas(modifier) {
        drawRect(Color(0xFFD3D6DC))
        val gap = 6.dp.toPx()
        val rows = listOf(10, 9, 7, 5)
        val high = (size.height - gap * (rows.size + 3)) / rows.size
        rows.forEachIndexed { row, keys ->
            val wide = (size.width - gap * (keys + 1)) / keys
            repeat(keys) { key ->
                drawRoundRect(Color.White, Offset(gap + key * (wide + gap), gap + row * (high + gap)), Size(wide, high), CornerRadius(6.dp.toPx()))
            }
        }
    }
}
