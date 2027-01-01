package com.dhananjaytech.messages.settings

import androidx.core.app.ActivityOptionsCompat
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.compose.LocalActivityResultRegistryOwner
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import com.dhananjaytech.messages.design.phone.LocalOwnerCheck
import com.dhananjaytech.messages.design.theme.AppTheme
import androidx.compose.ui.test.click
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.model.SystemRepository
import com.dhananjaytech.messages.model.MessageCheck
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.CodeBlock
import com.dhananjaytech.messages.model.CodeBlocked
import com.dhananjaytech.messages.model.HealthResult
import com.dhananjaytech.messages.model.HealthItem
import com.dhananjaytech.messages.model.HealthFix
import com.dhananjaytech.messages.model.HealthCheck
import com.dhananjaytech.messages.model.FailedMessage
import com.dhananjaytech.messages.design.text.rememberTimes
import com.dhananjaytech.messages.design.phone.rememberSafeWrites
import com.dhananjaytech.messages.design.component.rememberToastState
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.test.assertIsOn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.dhananjaytech.messages.design.glass.BarItem
import com.dhananjaytech.messages.design.glass.BottomDock
import com.dhananjaytech.messages.design.glass.DockState
import com.dhananjaytech.messages.design.glass.LocalDock
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.BackupError
import com.dhananjaytech.messages.model.BackupRepository
import com.dhananjaytech.messages.model.SettingsImport
import com.dhananjaytech.messages.model.BackupState
import com.dhananjaytech.messages.model.BackupTarget
import com.dhananjaytech.messages.model.ImportResult
import com.dhananjaytech.messages.model.BlockKind
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.PasswordResult
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.SimRepository
import com.dhananjaytech.messages.model.WaitingBackup
import com.dhananjaytech.messages.model.settings.AppLanguage
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BackupSchedule
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.NotificationButton
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.model.settings.OtpAutoDelete
import com.dhananjaytech.messages.model.settings.SendSettings
import com.dhananjaytech.messages.model.settings.SwipeAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException

internal class BehaviourTest : Stage() {
    private fun tap(text: String) { rule.onNodeWithText(text).performScrollTo().performClick(); rule.waitForIdle() }
    /** A tap inside a sheet: the last one of that text is the one on top. */
    private fun tapOnTop(text: String) { rule.onAllNodesWithText(text).onLast().performClick(); rule.waitForIdle() }

    /** A tap on the dark part above it. */
    private fun closeSheet() { rule.onAllNodes(isRoot()).onLast().performTouchInput { click(Offset(centerX, 5f)) }; rule.waitForIdle() }

    @Test fun onlyActionableFailuresLeadSettingsAndDisappearAfterRepair() {
        val base = graph()
        val g = SpiedGraph(base)
        base.system.current.update { it.copy(granted = it.granted - AppPermission.SMS) }
        g.backup.failed(BackupTarget.LOCAL_FILE, BackupError.FOLDER_LOST)
        val files = Files()
        show { CompositionLocalProvider(LocalActivityResultRegistryOwner provides files) { SettingsScreen(g, nav) } }
        rule.onNodeWithText("SMS access is off").assertIsDisplayed()
        rule.onNodeWithText("The backup folder is gone").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals("content://files.example/1", g.settings.settings.value.backup.localFolder)
        base.system.current.update { it.copy(granted = it.granted + AppPermission.SMS) }
        g.backup.failed(BackupTarget.LOCAL_FILE, null)
        g.backup.waits(WaitingBackup(BackupTarget.LOCAL_FILE, 0, 50))
        rule.onNodeWithText("SMS access is off").assertDoesNotExist()
        rule.onNodeWithText("The backup folder is gone").assertDoesNotExist()
        rule.onNodeWithText("Android stopped the backup").assertDoesNotExist()
    }

    @Test fun anInactiveSimOpensNetworkSettings() {
        val base = graph()
        val checked = object : AppGraph by base {
            override val system = object : SystemRepository by base.system {
                override suspend fun healthCheck() = listOf(HealthItem(HealthCheck.SIM, HealthResult.PROBLEM))
            }
        }
        show { SettingsScreen(checked, nav) }
        tap("No active SIM")
        assertEquals(Settings.ACTION_WIRELESS_SETTINGS, shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity.action)
    }

    @Test fun backupRepairsStillRequireTheOwner() {
        val g = SpiedGraph(graph(used.copy(lock = used.lock.copy(scope = LockScope.MONEY))))
        g.backup.failed(BackupTarget.LOCAL_FILE, BackupError.FOLDER_LOST)
        g.backup.failed(BackupTarget.GOOGLE_DRIVE, BackupError.SIGN_IN_NEEDED)
        val check = SaidYes(passes = false)
        show(check = check) { SettingsScreen(g, nav) }
        tap("The backup folder is gone")
        tap("Sign in to Google Drive again")
        assertEquals(2, check.asked)
        assertEquals(0, g.backup.signIns)
    }

    @Test fun searchFindsRowsAndSettingsInsidePages() {
        var backup = 0
        val g = graph()
        show { SettingsScreen(g, nav.copyWith(openBackup = { backup++ })) }
        rule.onNode(hasSetTextAction()).performTextInput("recycle")
        rule.onNodeWithText("Recycle bin").assertIsDisplayed()
        rule.onNodeWithText("Dual SIM").assertDoesNotExist()
        rule.onNode(hasSetTextAction()).performTextInput(" zebra")
        rule.onNodeWithText("Nothing found").assertIsDisplayed()
        rule.onNodeWithContentDescription("Clear").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("password")
        rule.onNodeWithText("Backup password").performClick()
        assertEquals(1, backup)
        rule.onNodeWithContentDescription("Clear").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("test the b")
        rule.onNodeWithText("Test the backup").performClick()
        assertEquals(2, backup)
    }

    @Test fun searchMatchesOnlyTheStartOfWords() {
        val g = graph()
        show { SettingsScreen(g, nav) }
        rule.onNode(hasSetTextAction()).performTextInput("lock")
        rule.onAllNodesWithText("App lock").onFirst().assertIsDisplayed()
        rule.onNodeWithText("Language").assertDoesNotExist() // its words hold "clock"
        rule.onNodeWithText("Spam and blocking").assertDoesNotExist()
    }

    @Test fun dualSimIsHiddenWithOneSim() {
        val g = graph()
        val one = object : AppGraph by g {
            override val sims = object : SimRepository by g.sims { override val sims = MutableStateFlow(g.sims.sims.value.take(1)) }
        }
        show { SettingsScreen(one, nav) }
        rule.onNodeWithText("Swipe actions").assertExists()
        rule.onNodeWithText("Dual SIM").assertDoesNotExist()
    }

    @Test fun chatsToLockAreChosen() {
        val g = graph()
        show { ChatPickerHost(g) }
        waitForText("Aai")
        rule.onNodeWithText("Aai").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Aai").assertIsSelected()
    }

    @Test fun sendingOpensInsideSettingsWithoutARoute() {
        val g = graph()
        show { SettingsScreen(g, nav) }
        tap("Sending")
        rule.onNodeWithText("Time to undo a send").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w392dp-h700dp-xhdpi") fun aTapOnTheOpenTabScrollsToTheTop() {
        val g = graph()
        val scrolled = mutableListOf<Boolean>()
        show {
            CompositionLocalProvider(LocalDock provides remember { DockState() }) {
                SettingsScreen(g, nav, contentPadding = underBar, onScrolled = { scrolled += it })
                BottomDock(listOf(BarItem("a", LineIcons.Message, "Home tab"), BarItem("b", LineIcons.Gear, "Settings tab")), 1, {}, null, Modifier.align(Alignment.BottomCenter))
            }
        }
        rule.onNodeWithText("Swipe actions").performTouchInput { down(center); repeat(6) { moveBy(Offset(0f, -100f)) }; up() }
        rule.waitForIdle()
        rule.onNodeWithText("Notifications").assertIsNotDisplayed()
        assertEquals(listOf(false, true), scrolled)
        rule.onNodeWithText("Settings tab").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Notifications").assertIsDisplayed()
        assertEquals(listOf(false, true, false), scrolled)
    }

    @Test fun developerOptionsShowOnlyWhenTurnedOn() {
        val g = graph()
        show { SettingsScreen(g, nav) }
        val shown = g.settings.settings.value.developer.shown
        assertEquals(if (shown) 1 else 0, rule.onAllNodesWithText("Developer Options").fetchSemanticsNodes().size)
    }

    @Test fun categoryModeIsSaved() {
        val g = graph()
        show { NotificationsScreen(g, {}) }
        tap("Transactions")
        tapOnTop("Silent")
        assertEquals(NotifyMode.SILENT, g.settings.settings.value.notifications.categories[CategoryId.MONEY])
    }

    @Test fun stickyCodesAreOffUntilTheUserWantsThem() {
        val g = graph()
        show { NotificationsScreen(g, {}) }
        assertFalse(g.settings.settings.value.otp.sticky)
        tap("Sticky OTPs")
        assertTrue(g.settings.settings.value.otp.sticky)
        tap("Sticky OTPs")
        assertFalse(g.settings.settings.value.otp.sticky)
    }

    @Test fun oneSwitchLetsCodesBeSeen() {
        val g = graph()
        runBlocking { g.settings.update { it.copy(notifications = it.notifications.copy(preview = false, lockScreen = LockScreenText.HIDE_ALL, categories = mapOf(CategoryId.OTP to NotifyMode.NONE))) } }
        show { NotificationsScreen(g, {}) }
        val hidden = g.settings.settings.value
        tap("Always show OTPs"); rule.onNodeWithText("Show the text of all messages too?").assertExists()
        tapOnTop("Cancel"); assertEquals(hidden, g.settings.settings.value)
        tap("Always show OTPs"); tapOnTop("Show")
        val on = g.settings.settings.value
        assertTrue(on.otp.sticky); assertTrue(on.notifications.preview)
        assertEquals(LockScreenText.ALL, on.notifications.lockScreen); assertEquals(NotifyMode.SOUND, on.notifications.modeOf(CategoryId.OTP))
        tap("Always show OTPs")
        assertEquals(on.copy(otp = on.otp.copy(sticky = false)), g.settings.settings.value)
        // It says "on" only while all of it is.
        tap("Always show OTPs"); tap("Hide codes")
        assertFalse(g.settings.settings.value.showsCodes())
        // Only codes were hidden: nothing else becomes visible, so nothing is asked.
        tap("Always show OTPs"); assertTrue(g.settings.settings.value.showsCodes())
    }

    /** A change waits for the file: it may meet settings that hide more than those on the page. */
    @Test fun theSwitchShowsNoOtherTextWithoutTheQuestion() {
        val hidden = AppSettings().let { it.copy(notifications = it.notifications.copy(lockScreen = LockScreenText.HIDE_ALL)) }
        assertEquals(hidden, hidden.alwaysShowCodes(true))
        assertTrue(hidden.alwaysShowCodes(true, wider = true).showsCodes())
        assertTrue(AppSettings().alwaysShowCodes(true).showsCodes())
    }

    @Test fun whatThePhoneBlocksIsNamedAndItsPageOpens() {
        val base = graph()
        var now = listOf(CodeBlocked(CodeBlock.CHANNEL, "category:otp:sound"), CodeBlocked(CodeBlock.LOCK_SCREEN), CodeBlocked(CodeBlock.BANNERS), CodeBlocked(CodeBlock.DO_NOT_DISTURB))
        val blocked = object : AppGraph by base {
            override val system = object : SystemRepository by base.system { override suspend fun codesBlocked() = now }
        }
        val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        fun move(state: Lifecycle.State) { rule.runOnUiThread { owner.lifecycle.currentState = state }; rule.waitForIdle() }
        move(Lifecycle.State.RESUMED)
        show { CompositionLocalProvider(LocalLifecycleOwner provides owner) { NotificationsScreen(blocked, {}) } }
        rule.onNodeWithText("Lock screen hides OTPs").assertDoesNotExist()
        tap("Always show OTPs")
        fun opens(row: String, page: String) = tap(row).let { shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity.also { assertEquals(page, it.action) } }
        assertEquals("category:otp:sound", opens("OTP notifications are limited", Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).getStringExtra(Settings.EXTRA_CHANNEL_ID))
        opens("Lock screen hides OTPs", "android.settings.LOCK_SCREEN_NOTIFICATIONS_SETTINGS")
        opens("Banners are off", "android.settings.NOTIFICATION_SETTINGS")
        opens("Do not disturb is on", "android.settings.ZEN_MODE_SETTINGS")
        // Repaired there: gone after the return.
        move(Lifecycle.State.STARTED); now = now.take(1); move(Lifecycle.State.RESUMED)
        rule.onNodeWithText("Banners are off").assertDoesNotExist(); rule.onNodeWithText("OTP notifications are limited").assertExists()
    }

    @Test fun onlyThreeNotificationButtons() {
        val g = graph()
        show { NotificationsScreen(g, {}) }
        tap("Buttons")
        rule.onNode(hasText("Archive") and hasClick()).assertIsNotEnabled()
        rule.onNodeWithContentDescription("Remove Reply").performClick()
        rule.waitForIdle()
        rule.onNode(hasText("Archive") and hasClick()).assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf(NotificationButton.COPY_CODE, NotificationButton.MARK_READ, NotificationButton.ARCHIVE), g.settings.settings.value.notifications.buttons)
    }

    @Test fun tryingASwipeChangesNoMessage() {
        val g = graph()
        val before = runBlocking { g.conversations.top(ConversationFilter(), 50).first() }
        show { SwipesScreen(g, {}) }
        rule.onNodeWithTag("try").performTouchInput { down(center); repeat(12) { moveBy(Offset(-width * 0.05f, 0f)) }; up() }
        rule.waitForIdle()
        assertEquals(before, runBlocking { g.conversations.top(ConversationFilter(), 50).first() })
    }

    @Test fun swipeFiresOnlyAfterTheChosenDistance() {
        val tried = mutableListOf<SwipeAction>()
        val g = graph()
        val swipes = g.settings.settings.value.swipes.copy(distance = 0.5f)
        show { TryRow(swipes, onTry = { tried += it }) { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier) { com.dhananjaytech.messages.design.component.SettingRow("Row") } } }
        fun drag(share: Float) {
            rule.onNodeWithTag("try").performTouchInput { down(center); repeat(20) { moveBy(Offset(width * share / 20, 0f), 40) }; advanceEventTime(300); up() }
            rule.waitForIdle()
        }
        drag(0.35f)
        assertTrue(tried.isEmpty())
        drag(0.6f)
        assertEquals(listOf(SwipeAction.MARK_READ), tried)
        val names = rule.onNodeWithTag("try").fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        assertEquals(listOf("Mark read", "Archive"), names)
    }

    /** The newest message can be a code or a payment behind a lock. */
    @Test fun tryingASwipeShowsNoRealMessage() {
        val g = graph()
        val newest = runBlocking { g.conversations.top(ConversationFilter(), 1).first() }.single()
        show { SwipesScreen(g, {}) }
        rule.onNodeWithTag("try").assertIsDisplayed()
        rule.onAllNodes(hasText(newest.title, substring = true)).assertCountEquals(0)
    }

    @Test fun swipeActionIsSaved() {
        val g = graph()
        show { SwipesScreen(g, {}) }
        tap("Swipe left")
        tapOnTop("Delete")
        assertEquals(SwipeAction.DELETE, g.settings.settings.value.swipes.toLeft)
    }

    @Test fun cleanUpRuleIsAddedAndDeleted() {
        val g = graph().also { it.clock.time += 20 * 86_400_000L }
        val start = g.settings.settings.value.cleanUp.rules.size
        show { CleanUpScreen(g, {}) }
        tap("24 hours")
        assertEquals(OtpAutoDelete.ONE_DAY, g.settings.settings.value.otp.autoDelete)
        tap("Clean up a category")
        tapOnTop("7 days")
        tapOnTop("Save")
        rule.onNodeWithText("to the recycle bin?", substring = true).assertIsDisplayed()
        assertEquals("nothing is saved before the answer", start, g.settings.settings.value.cleanUp.rules.size)
        tapOnTop("Save")
        val rule = g.settings.settings.value.cleanUp.rules.also { assertEquals(start + 1, it.size) }.last()
        assertEquals(7, rule.olderThanDays)
        this.rule.waitForIdle()
        tap("After 7 days")
        tapOnTop("Delete this rule")
        assertEquals(start, g.settings.settings.value.cleanUp.rules.size)
    }

    @Test fun blockedWordIsAddedRemovedAndBroughtBack() {
        val g = graph()
        fun words() = runBlocking { g.spam.blockRules.first() }.filter { it.kind == BlockKind.WORD && it.value == "lottery" }
        show { BlockedScreen(g, {}) }
        tap("Block")
        tapOnTop("Word")
        rule.onNode(hasSetTextAction()).performTextInput("lottery")
        tapOnTop("Save")
        assertEquals(1, words().size)
        assertFalse(words().single().allow)
        rule.onNodeWithContentDescription("Remove lottery").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(0, words().size)
        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()
        assertEquals(1, words().size)
    }

    @Test fun lockNeedsTheOwner() {
        val g = graph()
        val check = SaidYes(passes = false)
        show(check = check) { LockSettingsScreen(g, {}) }
        tap("Whole app")
        assertEquals(LockScope.OFF, g.settings.settings.value.lock.scope)
        check.passes = true
        tap("Whole app")
        assertEquals(LockScope.WHOLE_APP, g.settings.settings.value.lock.scope)
        assertEquals(2, check.asked)
    }

    @Test fun lockingTheAppDoesNotCoverThisPage() {
        val g = graph(AppSettings(startDone = true, lock = LockSettings(scope = LockScope.MONEY)))
        g.lock.lockNow()
        show { LockSettingsScreen(g, {}) }
        tap("Whole app")
        assertEquals(LockScope.WHOLE_APP, g.settings.settings.value.lock.scope)
        assertTrue(g.lock.unlocked(LockScope.WHOLE_APP).value)
        assertFalse("Money still asks", g.lock.unlocked(LockScope.MONEY).value)
    }

    @Test fun severalLocksAtTheSameTime() {
        val g = graph()
        fun lock() = g.settings.settings.value.lock
        show { LockSettingsScreen(g, {}) }
        tap("Money")
        tap("Whole app")
        assertEquals(listOf(LockScope.WHOLE_APP, LockScope.MONEY), lock().parts)
        assertEquals(LockScope.WHOLE_APP, lock().scope)
        tap("Whole app")
        assertEquals(listOf(LockScope.MONEY), lock().parts)
        tap("Locked chats")
        waitForText("Aai")
        tapOnTop("Done")
        assertEquals("no chat, no lock", listOf(LockScope.MONEY), lock().parts)
        tap("Locked chats")
        waitForText("Aai")
        tapOnTop("Aai")
        assertEquals(listOf(LockScope.MONEY, LockScope.CHOSEN_CHATS), lock().parts)
        tapOnTop("Done")
        tap("Money")
        assertEquals(LockScope.CHOSEN_CHATS, lock().scope)
        tap("Locked chats")
        waitForText("Aai")
        tapOnTop("Aai")
        assertEquals(LockScope.OFF, lock().scope)
        tapOnTop("Done")
        rule.onNodeWithText("Lock now").assertDoesNotExist()
    }

    @Test fun lockWithoutAScreenLockExplains() {
        val g = graph()
        show(check = SaidYes(ready = false)) { LockSettingsScreen(g, {}) }
        tap("Money")
        rule.onNodeWithText("First set a screen lock on this phone").assertIsDisplayed()
        assertEquals(LockScope.OFF, g.settings.settings.value.lock.scope)
    }

    @Test fun unlockOnlyAfterTheCheck() {
        val g = graph(AppSettings(startDone = true, lock = LockSettings(scope = LockScope.WHOLE_APP)))
        g.lock.lockNow()
        val check = SaidYes(passes = false)
        show(check = check) { UnlockScreen(g) }
        assertFalse(g.lock.unlocked.value)
        check.passes = true
        rule.onNodeWithText("Unlock").performClick()
        assertTrue(g.lock.unlocked.value)
    }

    @Test fun unlockingMoneyLeavesTheChatsLocked() {
        val g = graph(AppSettings(startDone = true, lock = LockSettings().with(LockScope.MONEY, true).with(LockScope.CHOSEN_CHATS, true)))
        g.lock.lockNow()
        show(check = SaidYes()) { UnlockScreen(g, part = LockScope.MONEY) }
        assertTrue(g.lock.unlocked(LockScope.MONEY).value)
        assertFalse(g.lock.unlocked(LockScope.CHOSEN_CHATS).value)
    }

    @Test fun languageSwitchesAtOnce() {
        val g = graph()
        show { LanguagePage(g, {}, Modifier, AppLanguage.entries) }
        tap("தமிழ்")
        assertEquals(AppLanguage.TAMIL, g.settings.settings.value.language.app)
        rule.onNodeWithText("தமிழ்").assertIsSelected()
        rule.onAllNodesWithText("Same as phone").onFirst().performClick()
        rule.waitForIdle()
        assertNull(g.settings.settings.value.language.app)
    }

    @Test fun quickReplyIsAddedOnce() {
        val g = graph(AppSettings(startDone = true, sending = SendSettings(quickReplies = listOf("On my way"))))
        show { SendingScreen(g, {}) }
        tap("Quick replies")
        rule.onNode(hasSetTextAction()).performTextInput("On my way")
        rule.onAllNodesWithText("Save").onLast().assertIsNotEnabled()
        rule.onNode(hasSetTextAction()).performTextInput(" now")
        tapOnTop("Save")
        assertEquals(listOf("On my way", "On my way now").size, g.settings.settings.value.sending.quickReplies.size)
    }

    @Test fun scheduledMessageCanBeStopped() {
        val g = graph()
        schedule(g, "Happy birthday")
        show { SendingScreen(g, {}) }
        rule.onNodeWithText("Happy birthday", substring = true).performScrollTo().performClick()
        rule.waitForIdle()
        tapOnTop("Do not send")
        assertTrue(runBlocking { g.composer.scheduled().first() }.isEmpty())
    }

    @Test fun scheduledMessageGetsANewTime() {
        val g = graph()
        schedule(g, "Happy birthday")
        val before = runBlocking { g.composer.scheduled().first() }.single().sendAt!!
        show { SendingScreen(g, {}) }
        rule.onNodeWithText("Happy birthday", substring = true).performScrollTo().performClick()
        rule.waitForIdle()
        tapOnTop("Change the time")
        // The first ready time is today at six in the evening.
        rule.onAllNodesWithText("6:00 PM", substring = true).onFirst().performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("6:00 PM", substring = true).onLast().performClick()
        rule.waitForIdle()
        val after = runBlocking { g.composer.scheduled().first() }.single().sendAt!!
        assertTrue(after in g.clock.now()..<before)
        rule.onNodeWithText("Do not send").assertIsDisplayed()
    }

    @Test fun roamingIsAskedOnlyWithDownloads() {
        val g = graph()
        show { SendingScreen(g, {}) }
        tap("Also while roaming")
        assertTrue(g.settings.settings.value.sending.autoDownloadWhenRoaming)
        tap("Download picture messages")
        assertFalse(g.settings.settings.value.sending.autoDownloadMms)
        rule.onNodeWithText("Also while roaming").assertDoesNotExist()
    }

    // Backup

    private val withFolder = used.copy(backup = used.backup.copy(toDrive = false))

    @Test fun backupShowsProgressThenTick() {
        val g = SpiedGraph(graph(withFolder))
        show { BackupScreen(g, {}) }
        tap("Back up now")
        rule.onNodeWithText("Backing up").assertIsDisplayed()
        g.backup.progress(50, 200)
        rule.onNodeWithText("Backing up, 50 of 200").assertIsDisplayed()
        rule.mainClock.autoAdvance = false
        g.backup.finish(at = g.clock.now())
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Backed up").assertIsDisplayed()
        rule.mainClock.advanceTimeBy(3_000)
        rule.onNodeWithText("Back up now").assertIsDisplayed()
    }

    @Test fun cancelledOrFailedBackupHasNoTick() {
        val g = SpiedGraph(graph(withFolder))
        show { BackupScreen(g, {}) }
        tap("Back up now")
        rule.onNodeWithContentDescription("Cancel").performClick()
        rule.waitForIdle()
        assertEquals(1, g.backup.cancels)
        rule.onNodeWithText("Backed up").assertDoesNotExist()
        tap("Back up now")
        g.backup.finish(at = null, error = BackupError.FOLDER_LOST)
        rule.waitForIdle()
        rule.onNodeWithText("Backed up").assertDoesNotExist()
        rule.onNodeWithText("The backup folder is gone").assertIsDisplayed()
    }

    @Test fun stoppedBackupSaysHowFarItIs() {
        val g = SpiedGraph(graph(withFolder))
        g.backup.waits(WaitingBackup(BackupTarget.LOCAL_FILE, 0, 62))
        show { BackupScreen(g, {}) }
        rule.onNodeWithText("Continues tonight, 62%").assertIsDisplayed()
        rule.onNodeWithText("Android stopped the backup").assertDoesNotExist()
        // Without a schedule nothing goes on by itself.
        runBlocking { g.settings.update { it.copy(backup = it.backup.copy(schedule = BackupSchedule.OFF)) } }
        rule.onNodeWithText("Stopped at 62%").assertIsDisplayed()
        // The older copy gets ready, the new one stops again: that is not "Backed up".
        tap("Back up now")
        assertEquals(1, g.backup.started)
        rule.onNodeWithText("Stopped at 62%").assertDoesNotExist()
        rule.mainClock.autoAdvance = false
        g.backup.finish(at = g.clock.now(), error = BackupError.STOPPED)
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Backed up").assertDoesNotExist()
        rule.onNodeWithText("Stopped at 62%").assertIsDisplayed()
        // The older copy got ready, and the new one could not begin.
        rule.mainClock.autoAdvance = true
        g.backup.flow.update { it.copy(waiting = emptyList()) }
        tap("Back up now")
        rule.mainClock.autoAdvance = false
        g.backup.finish(at = g.clock.now() + 1, error = BackupError.NOT_DEFAULT_APP)
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("Backed up").assertDoesNotExist()
        rule.onNodeWithText("Not your default SMS app").assertIsDisplayed()
    }

    @Test fun anErrorThatNeedsTheUserStaysBesideAWaitingBackup() {
        val g = SpiedGraph(graph(withFolder))
        g.backup.waits(WaitingBackup(BackupTarget.LOCAL_FILE, 0, 50))
        g.backup.failed(BackupTarget.LOCAL_FILE, BackupError.FOLDER_LOST)
        show { BackupScreen(g, {}) }
        rule.onNodeWithText("The backup folder is gone").assertIsDisplayed()
        rule.onNodeWithText("Stopped at 50%").assertIsDisplayed()
    }

    @Test fun eachPlaceShowsItsOwnError() {
        val g = SpiedGraph(graph(used.copy(backup = used.backup.copy(wifiOnly = true))))
        g.backup.signedIn()
        // Drive waits for its next run, the folder needs the user: neither hides the other.
        g.backup.waits(WaitingBackup(BackupTarget.GOOGLE_DRIVE, 0, 62))
        g.backup.failed(BackupTarget.LOCAL_FILE, BackupError.FOLDER_LOST)
        show { BackupScreen(g, {}) }
        rule.onNodeWithText("The backup folder is gone").assertExists()
        rule.onNodeWithText("Choose folder").assertExists()
        rule.onNodeWithText("Continues tonight, 62%").assertExists()
        g.backup.flow.update { it.copy(waiting = emptyList()) }
        g.backup.failed(BackupTarget.GOOGLE_DRIVE, BackupError.NO_NETWORK)
        rule.onNodeWithText("The backup folder is gone").assertExists()
        rule.onNodeWithText("No Wi-Fi connection").assertExists()
        tap("Try again")
        assertEquals(BackupTarget.GOOGLE_DRIVE, g.backup.lastTarget)
    }

    @Test fun fullDriveOffersToDeleteOldBackups() {
        val g = SpiedGraph(graph(used)).also { it.backup.twoPhones() }
        g.backup.failed(BackupTarget.GOOGLE_DRIVE, BackupError.NO_SPACE)
        show { BackupScreen(g, {}) }
        tap("Delete old backups")
        rule.onNodeWithText("Galaxy A54", substring = true).assertIsDisplayed()
    }

    @Test fun failureOfAnotherJobIsAboveTheCards() {
        val g = SpiedGraph(graph(used)).also { it.backup.signedIn() }
        g.backup.failed(BackupTarget.LOCAL_FILE, BackupError.FOLDER_LOST)
        g.backup.flow.update { it.copy(error = BackupError.NO_SPACE) }
        show { BackupScreen(g, {}) }
        rule.onNodeWithText("Not enough space on the phone").assertExists()
        rule.onNodeWithText("Free up space").assertExists()
        rule.onNodeWithText("The backup folder is gone").assertExists()
    }

    @Test fun oldBackupErrorDoesNotHideAFinishedRestore() {
        val g = SpiedGraph(graph(withFolder)).also { it.backup.open.value = com.dhananjaytech.messages.model.ImportResult(5, 1, 0) }
        g.backup.failed(BackupTarget.LOCAL_FILE, BackupError.FOLDER_LOST)
        show { BackupScreen(g, {}) }
        tap("Continue")
        g.backup.restored(com.dhananjaytech.messages.model.ImportResult(321, 4, 0))
        rule.waitForIdle()
        rule.onNodeWithText("321").assertIsDisplayed()
    }

    @Test fun lockedBackupAsksForItsPassword() {
        val g = SpiedGraph(graph()).also { it.backup.locked = "right one" }
        var restored: Boolean? = null
        show { RestoreBody("content://x", g.backup, rememberTimes(g.clock, null), g.clock.now(), true, {}) { restored = it } }
        rule.onNodeWithText("This backup has a password").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performTextInput("wrong")
        tapOnTop("Open")
        rule.onNodeWithText("Wrong password").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performTextReplacement("right one")
        tapOnTop("Open")
        rule.onNodeWithText("Pixel 9").assertIsDisplayed()
        assertNull(restored)
        tapOnTop("Restore")
        assertEquals(true, restored)
    }

    @Test fun restoreNeedsTheDefaultApp() {
        val g = SpiedGraph(graph())
        var isDefault by mutableStateOf(false)
        show { RestoreBody("drive:a", g.backup, rememberTimes(g.clock, null), g.clock.now(), isDefault, { isDefault = true }) { error("must not restore") } }
        rule.onNodeWithText("Restore").assertDoesNotExist()
        assertEquals(0, g.backup.prepared)
        tapOnTop("Set as default SMS app")
        assertEquals(1, g.backup.prepared)
        rule.onNodeWithText("Pixel 9").assertIsDisplayed()
        rule.onNodeWithText("Restore").assertIsDisplayed()
    }

    /** The page of this app in Android's settings, and not the question for the SMS role. */
    private fun assertPermissionsOpened() {
        val opened = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened.action)
        assertEquals("package:" + RuntimeEnvironment.getApplication().packageName, opened.dataString)
    }

    @Test fun aBackupWithoutSmsAccessOpensThePermissions() {
        val g = SpiedGraph(graph(withFolder))
        g.backup.failed(BackupTarget.LOCAL_FILE, BackupError.SMS_ACCESS_OFF)
        show { BackupScreen(g, {}) }
        rule.onNodeWithText("SMS access is off").assertIsDisplayed()
        rule.onNodeWithText("Set as default SMS app").assertDoesNotExist()
        tap("Open settings")
        assertPermissionsOpened()
    }

    @Test fun aRestoreWithoutSmsAccessReadsAgainAfterThePermissions() {
        val g = SpiedGraph(graph()).also { it.backup.unreadable = BackupError.SMS_ACCESS_OFF }
        val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        show { CompositionLocalProvider(LocalLifecycleOwner provides owner) { RestoreBody("content://x", g.backup, rememberTimes(g.clock, null), g.clock.now(), true, {}) {} } }
        rule.onNodeWithText("SMS access is off").assertIsDisplayed()
        tapOnTop("Open settings")
        assertPermissionsOpened()
        g.backup.unreadable = null
        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED; owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        rule.waitForIdle()
        rule.onNodeWithText("Pixel 9").assertIsDisplayed()
    }

    @Test fun driveBackupIsChosenAndDeletedAfterAQuestion() {
        val g = SpiedGraph(graph()).also { it.backup.twoPhones() }
        val picked = mutableListOf<String>()
        show { DriveCopies(g.backup, rememberSafeWrites(rememberToastState()), rememberTimes(g.clock, null), g.clock.now(), { picked += it.uri }, {}) }
        rule.onNodeWithText("Galaxy A54", substring = true).performClick()
        assertEquals(listOf("drive:b"), picked)
        fun bin() = rule.onNodeWithContentDescription("Delete Galaxy A54", substring = true)
        bin().performClick()
        tapOnTop("Cancel")
        assertEquals(2, g.backup.copies?.size)
        g.backup.deleteFails = true
        bin().performClick()
        tapOnTop("Delete")
        rule.onNodeWithText("No internet connection").assertIsDisplayed()
        bin().assertExists()
        g.backup.deleteFails = false
        bin().performClick()
        tapOnTop("Delete")
        bin().assertDoesNotExist()
        rule.onNodeWithText("Pixel 9", substring = true).assertExists()
        assertEquals(1, picked.size)
    }

    @Test fun driveAsksForAPasswordBeforeTheAccount() {
        val g = SpiedGraph(graph(used.copy(backup = used.backup.copy(toDrive = false, encrypt = false))))
        show { BackupScreen(g, {}) }
        tap("Google Drive")
        rule.onNodeWithText("If you lose it and the recovery key, nobody can open them.", substring = true).assertIsDisplayed()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("long enough")
        rule.onAllNodes(hasSetTextAction()).onLast().performTextInput("long enough")
        tapOnTop("Turn on")
        rule.onNodeWithText("It is shown only once.", substring = true).assertIsDisplayed()
        assertEquals(0, g.backup.signIns)
        assertFalse(g.settings.settings.value.backup.toDrive)
        tapOnTop("Copy")
        tapOnTop("I saved it")
        rule.onNodeWithText("Back up to Google Drive?").assertIsDisplayed()
        tapOnTop("Choose account")
        assertEquals(1, g.backup.signIns)
        g.settings.settings.value.backup.let { assertTrue(it.toDrive && it.encrypt) }
        rule.onNodeWithText("asha@example.com").assertExists()
    }

    @Test fun driveSwitchedOffKeepsTheAccountUntilTheUserSignsOut() {
        val g = SpiedGraph(graph(used.copy(backup = used.backup.copy(toDrive = true, encrypt = true)))).also { it.backup.signedIn() }
        show { BackupScreen(g, {}) }
        tap("Google Drive")
        assertFalse(g.settings.settings.value.backup.toDrive)
        rule.onNodeWithText("asha@example.com").assertExists()
        rule.onNodeWithText("Backups on Google Drive").assertExists()
        // On again: the password and the account are there, so there is one question only.
        tap("Google Drive")
        tapOnTop("Turn on")
        assertEquals(0, g.backup.signIns)
        assertTrue(g.settings.settings.value.backup.toDrive)
        tap("Sign out")
        assertNull(g.backup.flow.value.driveAccount)
        rule.onNodeWithText("Backups on Google Drive").assertDoesNotExist()
    }

    private fun restoreWithoutNetwork(settings: AppSettings) {
        val g = SpiedGraph(graph(settings)).also { it.backup.twoPhones(); it.backup.unreadable = BackupError.NO_NETWORK }
        show { BackupScreen(g, {}) }
        tap("Restore a backup")
        tapOnTop("Google Drive")
        rule.onNodeWithText("Galaxy A54", substring = true).performClick()
    }

    @Test fun driveRestoreAllowsMobileDataWhenWifiOnlyIsOff() {
        restoreWithoutNetwork(used.copy(backup = used.backup.copy(wifiOnly = false, toDrive = false)))
        rule.onNodeWithText("No internet connection").assertIsDisplayed()
        rule.onNodeWithText("No Wi-Fi connection").assertDoesNotExist()
    }

    @Test fun driveRestoreUsesTheWifiSettingEvenWhenDriveBackupIsOff() {
        restoreWithoutNetwork(AppSettings(startDone = true))
        rule.onNodeWithText("No Wi-Fi connection").assertIsDisplayed()
        rule.onNodeWithText("No internet connection").assertDoesNotExist()
    }

    @Test fun aNewPhoneRestoresFromDriveWithoutTurningABackupOn() {
        val g = SpiedGraph(graph(AppSettings(startDone = true))).also { it.backup.twoPhones(); it.backup.flow.update { old -> old.copy(driveAccount = null) }; it.backup.locked = "right" }
        val before = g.settings.settings.value
        show { BackupScreen(g, {}) }
        tap("Restore a backup")
        tapOnTop("Google Drive")
        assertEquals(1, g.backup.signIns)
        rule.onNodeWithText("Galaxy A54", substring = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Restore this backup?").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).assertIsDisplayed() // the password of the old phone
        assertEquals(before, g.settings.settings.value)
    }

    @Test fun withoutAPasswordNothingGoesToDrive() {
        val g = SpiedGraph(graph(used.copy(backup = used.backup.copy(toDrive = true, encrypt = true)))).also { it.backup.signedIn() }
        show { BackupScreen(g, {}) }
        tap("Backup password")
        tapOnTop("Remove password")
        rule.onNodeWithText("Backups to Google Drive will stop.", substring = true).assertIsDisplayed()
        tapOnTop("Remove")
        g.settings.settings.value.backup.let { assertFalse(it.toDrive || it.encrypt) }
    }

    @Test fun allBackupsOnDriveAreDeletedAfterAQuestion() {
        val g = SpiedGraph(graph()).also { it.backup.twoPhones() }
        show { DriveCopies(g.backup, rememberSafeWrites(rememberToastState()), rememberTimes(g.clock, null), g.clock.now(), {}, {}) }
        tapOnTop("Delete all backups on Google Drive")
        rule.onNodeWithText("Pixel 9, Galaxy A54").assertIsDisplayed()
        tapOnTop("Cancel")
        assertEquals(2, g.backup.copies?.size)
        tapOnTop("Delete all backups on Google Drive")
        tapOnTop("Delete")
        assertEquals(0, g.backup.copies?.size)
        rule.onNodeWithText("Delete all backups on Google Drive").assertDoesNotExist()
    }

    @Test fun driveListOpensFromTheBackupPage() {
        val g = SpiedGraph(graph()).also { it.backup.twoPhones() }
        show { BackupScreen(g, {}) }
        tap("Restore a backup")
        tapOnTop("Google Drive")
        rule.onNodeWithText("Galaxy A54", substring = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Restore this backup?").assertIsDisplayed()
    }

    @Test fun stoppedRestoreGoesOn() {
        val g = SpiedGraph(graph()).also { it.backup.open.value = com.dhananjaytech.messages.model.ImportResult(5, 1, 0) }
        show { BackupScreen(g, {}) }
        tap("Continue")
        assertEquals(1, g.backup.started)
        rule.onNodeWithText("Restoring").assertIsDisplayed()
    }

    @Test fun passwordMustMatchAndGivesTheRecoveryKey() {
        val g = graph()
        var key: String? = null
        show { PasswordForm(false, g.backup, { key = it }, {}) }
        val fields = rule.onAllNodes(hasSetTextAction())
        fields.onFirst().performTextInput("long enough")
        fields.onLast().performTextInput("something else")
        tapOnTop("Turn on")
        rule.onNodeWithText("The passwords are not the same").assertIsDisplayed()
        assertNull(key)
        fields.onLast().performTextReplacement("long enough")
        tapOnTop("Turn on")
        assertEquals(39, key?.length)
    }

    @Test fun fullPhoneKeepsTheOldPassword() {
        val g = SpiedGraph(graph())
        var changed = 0
        show { PasswordForm(true, g.backup, { changed++ }, { changed++ }) }
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("long enough")
        rule.onAllNodes(hasSetTextAction()).onLast().performTextInput("long enough")
        // The engine says it, or its write fails: the app stays open both times.
        for (refusal in listOf<() -> PasswordResult>({ PasswordResult.NotSaved }, { throw IOException("ENOSPC") })) {
            g.backup.refuse = refusal
            tapOnTop("Save")
            rule.onNodeWithText("The phone is full, so nothing was changed").assertIsDisplayed()
            rule.onNodeWithText("Free up space").assertIsDisplayed()
        }
        tapOnTop("Remove password")
        tapOnTop("Remove")
        rule.onNodeWithText("The phone is full, so nothing was changed").assertIsDisplayed()
        assertEquals(0, changed)
        g.backup.refuse = null
        tapOnTop("Save")
        assertEquals(1, changed)
    }

    @Test fun fullPhoneCannotChangeASettingAndSaysSo() {
        val g = graph(used)
        val full = object : AppGraph by g {
            override val settings = object : SettingsRepository by g.settings {
                override suspend fun update(change: (AppSettings) -> AppSettings) = throw IOException("ENOSPC")
            }
        }
        show { SendingScreen(full, {}) }
        tap("Delivery reports")
        rule.onNodeWithText("The phone is full, so nothing was changed").assertIsDisplayed()
        assertEquals(used.sending, g.settings.settings.value.sending)
    }

    // Review 3: a lock is not walked around

    private val locked = used.copy(backup = used.backup.copy(encrypt = true))

    @Test fun aLockedAppGivesNoMessageAwayWithoutTheOwner() {
        val g = SpiedGraph(graph(locked))
        val check = SaidYes(passes = false)
        show(check = check) { BackupScreen(g, {}) }
        // Drive is turned on in the settings but has no account, so its switch is off.
        listOf(
            "Export" to "All SMS as XML", "Import" to "Settings file", "Restore a backup" to "File on this phone",
            "Google Drive" to "Back up to Google Drive?", "Backup password" to "Remove password",
        ).forEachIndexed { i, (row, inside) ->
            check.passes = false
            tap(row)
            assertEquals(row, 2 * i + 1, check.asked)
            rule.onNodeWithText(inside).assertDoesNotExist()
            check.passes = true
            tap(row)
            rule.onNodeWithText(inside).assertIsDisplayed()
            closeSheet()
        }
        assertFalse(g.backup.flow.value.driveAccount != null)
    }

    @Test fun theAccountOfDriveIsChangedOnlyByTheOwner() {
        val g = SpiedGraph(graph(locked)).also { it.backup.signedIn() }
        val check = SaidYes(passes = false)
        show(check = check) { BackupScreen(g, {}) }
        tap("asha@example.com")
        assertEquals(1, check.asked)
        // Off takes nothing out of the phone, so nobody asks.
        tap("Google Drive")
        assertEquals(1, check.asked)
        assertFalse(g.settings.settings.value.backup.toDrive)
    }

    @Test fun withoutALockNobodyAsks() {
        val g = SpiedGraph(graph())
        val check = SaidYes(passes = false)
        show(check = check) { BackupScreen(g, {}) }
        tap("Export")
        rule.onNodeWithText("All SMS as XML").assertIsDisplayed()
        assertEquals(0, check.asked)
    }

    @Test fun aWeakerLockNeedsTheOwner() {
        val g = graph(AppSettings(startDone = true, lock = LockSettings(scope = LockScope.MONEY, afterSeconds = 30)))
        val check = SaidYes(passes = false)
        show(check = check) { LockSettingsScreen(g, {}) }
        tap("5 min")
        assertEquals(30, g.settings.settings.value.lock.afterSeconds)
        assertEquals(1, check.asked)
        tap("At once")
        assertEquals(0, g.settings.settings.value.lock.afterSeconds)
        assertEquals(1, check.asked)
    }

    @Test fun theLockOfTheWholeAppAlwaysHidesTheRecentApps() {
        val g = graph(AppSettings(startDone = true, lock = LockSettings(scope = LockScope.WHOLE_APP, hideInRecents = false)))
        show { LockSettingsScreen(g, {}) }
        rule.onNodeWithText("Hide in recent apps").assertIsOn().assertIsNotEnabled()
    }

    @Test fun resetNeedsTheOwnerAndCanBeTakenBack() {
        val g = graph(locked)
        val check = SaidYes(passes = false)
        show(check = check) { AboutScreen(g, {}, {}) }
        tap("Reset all settings")
        rule.onNodeWithText("Reset all settings?").assertDoesNotExist()
        check.passes = true
        tap("Reset all settings")
        assertEquals("only after the question", locked.lock, g.settings.settings.value.lock)
        tapOnTop("Reset")
        assertEquals(LockScope.OFF, g.settings.settings.value.lock.scope)
        tapOnTop("Undo")
        assertEquals(locked.lock, g.settings.settings.value.lock)
        assertEquals("Asha", g.settings.settings.value.sending.signature)
    }

    @Test fun unlockDoesNotAskForEverAfterANo() {
        val g = graph(AppSettings(startDone = true, lock = LockSettings(scope = LockScope.WHOLE_APP)))
        g.lock.lockNow()
        val check = SaidYes(passes = false)
        val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        show(check = check) { CompositionLocalProvider(LocalLifecycleOwner provides owner) { UnlockScreen(g) } }
        assertEquals(1, check.asked)
        fun move(state: Lifecycle.State) { rule.runOnUiThread { owner.lifecycle.currentState = state }; rule.waitForIdle() }
        // Leaving the app and coming back is a new try.
        move(Lifecycle.State.STARTED)
        move(Lifecycle.State.RESUMED)
        assertEquals(2, check.asked)
        assertFalse(g.lock.unlocked.value)
    }

    // Review 3: nothing is lost by one tap

    @Test fun removingThePasswordAsksFirst() {
        val g = SpiedGraph(graph())
        var removed = 0
        show { PasswordForm(true, g.backup, {}, { removed++ }) }
        tapOnTop("Remove password")
        rule.onNodeWithText("New backups can be read by anyone who gets the file.").assertIsDisplayed()
        tapOnTop("Cancel")
        assertEquals(0, removed)
        tapOnTop("Remove password")
        tapOnTop("Remove")
        assertEquals(1, removed)
    }

    @Test fun theRecoveryKeyIsKeptBeforeItIsGone() {
        var done = 0
        show { RecoveryKeyCard("7K2M-9QX4-B6TN-W3HC-5RDV-8FJP-2YGZ-4ASE") { done++ } }
        rule.onNodeWithText("I saved it").assertIsNotEnabled()
        rule.onNodeWithText("Copy").performClick()
        rule.onNodeWithText("I saved it").assertIsEnabled().performClick()
        assertEquals(1, done)
    }

    @Test fun cleaningNeverTouchesPeopleAndKeepsMoneyForAYear() {
        val g = graph()
        show { CleanUpScreen(g, {}) }
        tap("Clean up a category")
        rule.onNodeWithText("Personal").assertDoesNotExist()
        rule.onNodeWithText("30 days").assertExists()
        for (name in listOf("Transactions", "Bills")) {
            tapOnTop(name)
            rule.onNodeWithText("30 days").assertDoesNotExist()
            rule.onNodeWithText("1 year").assertIsSelected()
        }
    }

    @Test fun cleaningNowSaysHowMany() {
        val rule = com.dhananjaytech.messages.model.settings.CleanUpRule("a", CategoryId.OFFERS, 7)
        val g = graph(AppSettings(startDone = true, cleanUp = com.dhananjaytech.messages.model.settings.CleanUpSettings(rules = listOf(rule)))).also { it.clock.time += 20 * 86_400_000L }
        val found = runBlocking { g.cleanUp.preview(rule).first() }
        assertTrue(found > 0)
        show { CleanUpScreen(g, {}) }
        tap("Clean up now · $found")
        this.rule.onNodeWithText("Clean up now").assertIsNotEnabled()
        assertEquals(0, runBlocking { g.cleanUp.preview(rule).first() })
    }

    @Test fun turningTheBinOffAsksFirst() {
        val g = graph()
        show { CleanUpScreen(g, {}) }
        tap("Recycle bin")
        assertTrue(g.settings.settings.value.bin.on)
        tapOnTop("Turn off")
        assertFalse(g.settings.settings.value.bin.on)
        rule.onNodeWithText("Deleted messages are gone for good. Starred messages are never deleted.").assertExists()
        tap("Recycle bin")
        assertTrue(g.settings.settings.value.bin.on)
    }

    // Review 3: fewer controls

    @Test fun oneButtonAndOneScheduleForEveryPlace() {
        val g = SpiedGraph(graph(used)).also { it.backup.signedIn() }
        show { BackupScreen(g, {}) }
        tap("Weekly")
        g.settings.settings.value.backup.let { assertEquals(BackupSchedule.WEEKLY to BackupSchedule.WEEKLY, it.schedule to it.driveSchedule) }
        tap("Back up now")
        g.backup.finish(at = g.clock.now())
        rule.waitForIdle()
        assertEquals(listOf(BackupTarget.LOCAL_FILE, BackupTarget.GOOGLE_DRIVE), g.backup.targets)
    }

    @Test fun switchingDriveOffWhileSavingLocallySkipsTheSecondPlace() {
        val g = SpiedGraph(graph(used)).also { it.backup.signedIn() }
        show { BackupScreen(g, {}) }
        tap("Back up now")
        runBlocking { g.settings.update { it.copy(backup = it.backup.copy(toDrive = false)) } }
        g.backup.finish(at = g.clock.now())
        rule.waitForIdle()
        assertEquals(listOf(BackupTarget.LOCAL_FILE), g.backup.targets)
    }

    @Test fun aFirstFolderSavesTheQuestionForOne() {
        val g = SpiedGraph(graph()).also { it.backup.firstFolder = "Documents/Messages" }
        show { BackupScreen(g, {}) }
        rule.onNodeWithText("Documents/Messages").assertExists()
        tap("Back up now")
        assertEquals(listOf(BackupTarget.LOCAL_FILE), g.backup.targets)
    }

    // The last round: first backup, restore on a new phone, test of a backup

    private val openFile = "Without a password, other apps with access to all files can read the backup."

    @Test fun theFirstFileWithoutAPasswordComesWithAWarning() {
        val g = SpiedGraph(graph()).also { it.backup.firstFolder = "Documents/Messages"; it.backup.flow.value = BackupState() }
        show { BackupScreen(g, {}) }
        rule.onNodeWithText(openFile).assertIsDisplayed()
        rule.onNodeWithText("Not yet").assertIsDisplayed()
        tap("Back up now")
        g.backup.finish(at = g.clock.now())
        rule.waitForIdle()
        rule.onNodeWithText(openFile).assertDoesNotExist()
    }

    @Test fun aPasswordNeedsNoWarning() {
        val g = SpiedGraph(graph(locked)).also { it.backup.firstFolder = "Documents/Messages"; it.backup.flow.value = BackupState() }
        show { BackupScreen(g, {}) }
        rule.onNodeWithText(openFile).assertDoesNotExist()
    }

    @Test fun afterANewInstallationTheUserIsShownWhereTheBackupsAre() {
        val g = SpiedGraph(graph()).also { it.backup.firstFolder = "Documents/Messages"; it.backup.flow.value = BackupState() }
        show { BackupScreen(g, {}) }
        tap("Restore a backup")
        rule.onNodeWithText("Your backups are in Documents > Messages. Choose the newest file.").assertIsDisplayed()
        rule.onNodeWithText("No backup", substring = true).assertDoesNotExist()
    }

    @Test fun theFileWindowOpensInTheFolderOfTheBackups() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val intent = OpenBackup(backupFolderUri(null, "Documents/Messages")).createIntent(context, arrayOf("*/*"))
        val start = androidx.core.content.IntentCompat.getParcelableExtra(intent, android.provider.DocumentsContract.EXTRA_INITIAL_URI, android.net.Uri::class.java)
        assertEquals("content://com.android.externalstorage.documents/document/primary%3ADocuments%2FMessages", start.toString())
        assertEquals("*/*", intent.type)
        assertEquals(
            "content://com.android.externalstorage.documents/tree/primary%3ABackups/document/primary%3ABackups",
            backupFolderUri("content://com.android.externalstorage.documents/tree/primary%3ABackups", "Documents/Messages").toString(),
        )
        assertNull(backupFolderUri(null, null))
    }

    @Test fun aRestoreOnANewPhoneOffersTheSchedule() {
        val g = SpiedGraph(graph()).also { it.backup.firstFolder = "Documents/Messages"; it.backup.open.value = ImportResult(5, 1, 0) }
        show { BackupScreen(g, {}) }
        tap("Continue")
        g.backup.restored(ImportResult(321, 4, 0))
        rule.waitForIdle()
        tapOnTop("Back up every day")
        g.settings.settings.value.backup.let { assertEquals(BackupSchedule.DAILY to BackupSchedule.DAILY, it.schedule to it.driveSchedule) }
        rule.onNodeWithText("Daily backup is on").assertIsDisplayed()
        rule.onNodeWithText("321").assertDoesNotExist()
    }

    @Test fun aScheduleThatIsOnIsNotOfferedAgain() {
        val g = SpiedGraph(graph(withFolder)).also { it.backup.open.value = ImportResult(5, 1, 0) }
        show { BackupScreen(g, {}) }
        tap("Continue")
        g.backup.restored(ImportResult(321, 4, 0))
        rule.waitForIdle()
        rule.onNodeWithText("321").assertIsDisplayed()
        rule.onNodeWithText("Back up every day").assertDoesNotExist()
    }

    @Test fun cancelledFileJobsHaveNoSuccessToShow() {
        val g = SpiedGraph(graph())
        lateinit var jobs: BackupJobs
        show { jobs = rememberBackupJobs(g, rememberPageState(g)) }
        runBlocking {
            assertNull(jobs.fileResult<Unit> { throw kotlinx.coroutines.CancellationException() })
            assertNull(jobs.fileResult<ImportResult> { throw kotlinx.coroutines.CancellationException() })
            assertEquals(Unit, jobs.fileResult { Unit })
            val done = ImportResult(0, 0, 0)
            assertEquals(done, jobs.fileResult { done })
        }
    }

    @Test fun aRestoreSummaryWarnsAboutUnreadablePictures() {
        val g = SpiedGraph(graph(withFolder)).also { it.backup.open.value = ImportResult(5, 1, 0) }
        show { BackupScreen(g, {}) }
        tap("Continue")
        g.backup.restored(ImportResult(321, 4, 0, incompletePictures = 2))
        rule.waitForIdle()
        rule.onNodeWithText("Some pictures could not be read", substring = true).assertExists()
    }

    @Test fun aStoppedRestoreKeepsTheChoiceAboutTheLook() {
        val g = SpiedGraph(graph())
        var jobs: BackupJobs? = null
        show { jobs = rememberBackupJobs(g, rememberPageState(g)) }
        rule.runOnUiThread { jobs!!.restore(withSettings = false); jobs.cancel(); jobs.restore() }
        rule.waitForIdle()
        // Null = the choice that the engine keeps.
        assertEquals(listOf(false, null), g.backup.withSettings)
    }

    /** The page as Android makes it again, for example after another text size or when the app was closed behind the phone's page for files. */
    private fun again(g: SpiedGraph, files: ActivityResultRegistryOwner) = StateRestorationTester(rule).also {
        it.setContent {
            AppTheme(Look.STILL.spec) { CompositionLocalProvider(LocalOwnerCheck provides SaidYes(), LocalActivityResultRegistryOwner provides files) { BackupScreen(g, {}) } }
        }
        rule.waitForIdle()
    }

    @Test fun theQuestionOfARestoreComesBackWithItsAnswer() {
        val g = SpiedGraph(graph())
        val page = again(g, Files())
        tap("Restore a backup")
        tapOnTop("File on this phone")
        rule.onNodeWithText("Also restore my look and settings").performClick()
        page.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithText("The restore stopped").assertDoesNotExist()
        rule.onNodeWithText("Restore this backup?").assertIsDisplayed()
        tapOnTop("Restore")
        assertEquals(listOf<Boolean?>(false), g.backup.withSettings)
        g.backup.restored(ImportResult(321, 4, 0))
        rule.waitForIdle()
        tapOnTop("Back up every day")
        // It was answered, so it does not come back.
        page.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithText("Restore this backup?").assertDoesNotExist()
        assertEquals(1, g.backup.started)
    }

    @Test fun whatWaitedForAFolderComesAlsoAfterThePageWasMadeAgain() {
        val g = SpiedGraph(graph()).also { it.backup.flow.value = BackupState() }
        val folder = Files(later = true)
        val page = again(g, folder)
        rule.onNodeWithText("Weekly").performClick()
        page.emulateSavedInstanceStateRestore()
        rule.runOnUiThread { folder.answer() }
        rule.waitForIdle()
        assertEquals("content://files.example/1" to BackupSchedule.WEEKLY, g.settings.settings.value.backup.run { localFolder to schedule })
    }

    // The result of a job stays until the user has seen it

    private val notDefault = "Not your default SMS app"
    private var here by mutableStateOf(true)
    private fun leave() { rule.runOnUiThread { here = false }; rule.waitForIdle() }
    private fun comeBack() { rule.runOnUiThread { here = true }; rule.waitForIdle() }

    /** The backup page with "Restore this backup?" over it. The sheets move, so closing one takes its time. */
    private fun askToRestore(g: SpiedGraph) {
        g.backup.twoPhones()
        show(Look.LIGHT) { if (here) BackupScreen(g, {}) }
        chooseCopy()
    }

    private fun chooseCopy() {
        tap("Restore a backup")
        tapOnTop("Google Drive")
        rule.onNodeWithText("Galaxy A54", substring = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Restore this backup?").assertIsDisplayed()
    }

    /** The job ends 20 ms after the tap, long before the sheet has closed. */
    private fun restoreEndsAtOnce(tap: String = "Restore", end: () -> Unit) {
        rule.mainClock.autoAdvance = false
        tapOnTop(tap)
        rule.mainClock.advanceTimeBy(20)
        rule.runOnUiThread(end)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        rule.onNodeWithText("Restore this backup?").assertDoesNotExist()
    }

    @Test fun aRestoreThatFailsBeforeItsSheetHasClosedSaysWhy() {
        val g = SpiedGraph(graph())
        askToRestore(g)
        restoreEndsAtOnce { g.backup.restoreFails(BackupError.NOT_DEFAULT_APP) }
        rule.onNodeWithText(notDefault).assertIsDisplayed()
        rule.onNodeWithText("Set as default SMS app").assertIsDisplayed()
        rule.onNodeWithText("The restore stopped").assertIsDisplayed()
        assertEquals(0 to 0, g.backup.cancels to g.backup.dropped)
        // The second try fails for the same reason, and it is said again.
        restoreEndsAtOnce("Continue") { g.backup.restoreFails(BackupError.NOT_DEFAULT_APP) }
        assertEquals(2, g.backup.started)
        rule.onNodeWithText(notDefault).assertIsDisplayed()
        leave()
        comeBack()
        rule.onNodeWithText(notDefault).assertIsDisplayed()
        // Who gives the restore up has read why it failed.
        tap("Stop here")
        assertEquals(1, g.backup.dropped)
        rule.onNodeWithText(notDefault).assertDoesNotExist()
    }

    @Test fun aRestoreSheetThatReadNothingKeepsAnOlderRestore() {
        val base = graph()
        base.system.current.value = base.system.state.value.copy(isDefaultSmsApp = false)
        val g = SpiedGraph(base)
        askToRestore(g)
        rule.onNodeWithText("Set as default SMS app").assertIsDisplayed()
        g.backup.open.value = ImportResult(5, 1, 0)
        closeSheet()
        rule.onNodeWithText("Restore this backup?").assertDoesNotExist()
        assertEquals(listOf(0, 0, 0), listOf(g.backup.prepared, g.backup.cancels, g.backup.dropped))
        rule.onNodeWithText("The restore stopped").assertExists()
    }

    @Test fun anotherBackupWaitsUntilTheStoppedRestoreIsGivenUp() {
        val g = SpiedGraph(graph()).also { it.backup.twoPhones(); it.backup.open.value = ImportResult(5, 1, 0) }
        show(Look.LIGHT) { BackupScreen(g, {}) }
        tap("Restore a backup")
        rule.onNodeWithText("File on this phone").assertDoesNotExist()
        tap("Stop here")
        assertEquals(1, g.backup.dropped)
        chooseCopy()
    }

    /** The phone's page for files. It gives one at once, after [before]. */
    private class Files(val later: Boolean = false, val before: () -> Unit = {}) : ActivityResultRegistryOwner {
        /** With [later]: the user chooses the file now. */
        var answer: () -> Unit = {}
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                before()
                @Suppress("UNCHECKED_CAST")
                answer = { dispatchResult(requestCode, Uri.parse("content://files.example/1") as O) }
                if (!later) answer()
            }
        }
    }

    @Test fun settingsFileWithLocksWarnsBeforeImport() {
        val base = graph()
        val attempts = mutableListOf<Boolean>()
        val g = object : AppGraph by base {
            override val backup = object : BackupRepository by base.backup {
                override suspend fun importSettings(uri: String, allowLock: Boolean): SettingsImport {
                    attempts += allowLock
                    return if (allowLock) SettingsImport.IMPORTED else SettingsImport.CONFIRM_LOCK
                }
            }
        }
        show(check = SaidYes(ready = false)) {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides Files()) { BackupScreen(g, {}) }
        }
        rule.onNode(hasText("Import") or hasText("Import messages")).performScrollTo().performClick()
        rule.waitForIdle()
        tapOnTop("Settings file")
        rule.onNodeWithText("This phone has no screen lock", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Open settings").assertIsDisplayed()
        assertEquals(listOf(false), attempts)
        shoot("settings_import_lock")
        tapOnTop("Restore")
        assertEquals(listOf(false, true), attempts)
        rule.onNodeWithText("Settings imported").assertExists()
    }

    @Test fun anErrorOfAnImportOpensImportAgainAndKeepsTheStoppedRestore() {
        val g = SpiedGraph(graph()).also { it.backup.badImport = BackupError.BAD_FILE; it.backup.open.value = ImportResult(5, 1, 0) }
        show(Look.LIGHT) { CompositionLocalProvider(LocalActivityResultRegistryOwner provides Files()) { BackupScreen(g, {}) } }
        for (stopped in listOf(true, false)) {
            if (!stopped) tap("Stop here")
            rule.onNode(hasText("Import") or hasText("Import messages")).performScrollTo().performClick()
            rule.waitForIdle()
            tapOnTop("SMS Backup & Restore or CSV file")
            tap("Choose a file")
            rule.onNodeWithText("File on this phone").assertDoesNotExist()
            rule.onNodeWithText("SMS Backup & Restore or CSV file").assertIsDisplayed()
            closeSheet()
            assertEquals(if (stopped) 0 else 1, g.backup.dropped)
        }
        // The error of a backup opens the backups.
        g.backup.unreadable = BackupError.BAD_FILE
        tap("Restore a backup")
        tapOnTop("File on this phone")
        rule.onNodeWithText("Restore this backup?").assertIsDisplayed()
        assertEquals(1, g.backup.prepared)
    }

    @Test fun noWayToAnotherBackupReplacesTheStoppedRestore() {
        val g = SpiedGraph(graph(used)).also { it.backup.twoPhones(); it.backup.open.value = ImportResult(5, 1, 0); it.backup.failed(BackupTarget.GOOGLE_DRIVE, BackupError.NO_SPACE) }
        show(Look.LIGHT) { CompositionLocalProvider(LocalActivityResultRegistryOwner provides Files { g.backup.open.value = ImportResult(5, 1, 0) }) { BackupScreen(g, {}) } }
        fun kept() {
            rule.waitForIdle()
            rule.onNodeWithText("Restore this backup?").assertDoesNotExist()
            rule.onNodeWithText("The restore stopped").assertExists()
            assertEquals(0, g.backup.prepared)
        }
        // From the list where old backups are deleted.
        tap("Delete old backups")
        rule.onNodeWithText("Galaxy A54", substring = true).performClick()
        kept()
        // The restore stopped while the phone's page for files was open.
        rule.runOnUiThread { g.backup.open.value = null }
        rule.waitForIdle()
        tap("Restore a backup")
        tapOnTop("File on this phone")
        kept()
        // What is wrong with an earlier backup is no way around it either.
        for (error in listOf(BackupError.WRONG_PASSWORD, BackupError.BAD_FILE, BackupError.NEWER_FILE)) {
            g.backup.restoreFails(error)
            rule.waitForIdle()
            for (button in listOf("Choose a file", "Try again")) rule.onNodeWithText(button).assertDoesNotExist()
        }
        assertEquals(0, g.backup.dropped)
    }

    @Test fun aRestoreThatEndsBeforeItsSheetHasClosedShowsItsNumbers() {
        val g = SpiedGraph(graph())
        askToRestore(g)
        restoreEndsAtOnce { g.backup.restored(ImportResult(321, 4, 0)) }
        rule.onNodeWithText("321").assertIsDisplayed()
        assertEquals(0 to 0, g.backup.cancels to g.backup.dropped)
    }

    @Test fun aRestoreThatStopsBeforeItsSheetHasClosedCanGoOn() {
        val g = SpiedGraph(graph())
        askToRestore(g)
        restoreEndsAtOnce { g.backup.restoreStops() }
        rule.onNodeWithText("The restore stopped").assertIsDisplayed()
        rule.onNodeWithText("Continue").assertIsDisplayed()
        assertEquals(0 to 0, g.backup.cancels to g.backup.dropped)
    }

    @Test fun anErrorThatTheSheetShowedIsNotRepeatedButANewOneIsShown() {
        val g = SpiedGraph(graph()).also { it.backup.locked = "right one" }
        askToRestore(g)
        rule.onNodeWithText("This backup has a password").assertIsDisplayed()
        closeSheet()
        assertEquals(1, g.backup.dropped)
        val said = "Backups need a password"
        rule.onNodeWithText(said).assertDoesNotExist()
        leave()
        comeBack()
        rule.onNodeWithText(said).assertDoesNotExist()
        g.backup.locked = null
        chooseCopy()
        restoreEndsAtOnce { g.backup.restoreFails(BackupError.PASSWORD_NEEDED) }
        rule.onNodeWithText(said).assertIsDisplayed()
    }

    @Test fun aRestoreThatEndsWhileTheUserIsAwayShowsItsNumbersOnce() {
        val g = SpiedGraph(graph(withFolder)).also { it.backup.open.value = ImportResult(5, 1, 0) }
        show { if (here) BackupScreen(g, {}) }
        tap("Continue")
        leave()
        g.backup.restored(ImportResult(321, 4, 0))
        comeBack()
        rule.onNodeWithText("321").assertIsDisplayed()
        closeSheet()
        rule.onNodeWithText("321").assertDoesNotExist()
        leave()
        comeBack()
        rule.onNodeWithText("321").assertDoesNotExist()
    }

    @Test fun aRestoreThatGoesOnAfterACancelStillShowsItsNumbers() {
        val g = SpiedGraph(graph(withFolder)).also { it.backup.open.value = ImportResult(5, 1, 0) }
        var jobs: BackupJobs? = null
        show { jobs = rememberBackupJobs(g, rememberPageState(g)) }
        // The first one comes to its end only after the second one has begun.
        rule.runOnUiThread { jobs!!.restore(); jobs.cancel(); jobs.restore() }
        rule.waitForIdle()
        assertTrue(jobs!!.restoring)
        g.backup.restored(ImportResult(321, 4, 0))
        rule.waitForIdle()
        assertEquals(321, jobs.restored?.added)
    }

    @Test fun aBackupThatEndsWhileTheUserIsAwayShowsItsResult() {
        val g = SpiedGraph(graph(withFolder))
        show { if (here) BackupScreen(g, {}) }
        tap("Back up now")
        leave()
        g.backup.finish(at = null, error = BackupError.FOLDER_LOST)
        comeBack()
        rule.onNodeWithText("The backup folder is gone").assertIsDisplayed()
        tap("Back up now")
        leave()
        g.backup.finish(at = g.clock.now())
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(5_000)
        rule.mainClock.autoAdvance = false
        comeBack()
        rule.mainClock.advanceTimeBy(600)
        assertEquals(2, g.backup.started)
        rule.onNodeWithText("Last backup").assertExists()
        rule.onNodeWithText("Backed up").assertExists()
        rule.mainClock.advanceTimeBy(3_000)
        rule.onNodeWithText("Back up now").assertExists()
    }

    private fun testPage(g: SpiedGraph) = show { BackupScreen(g, {}) }

    @Test fun aGoodTestSaysWhatCanBeRead() {
        val g = SpiedGraph(graph(withFolder)).also { it.backup.flow.update { s -> s.copy(usedBytes = 48_000_000, keptFiles = mapOf(BackupTarget.LOCAL_FILE to 3)) } }
        testPage(g)
        rule.onNodeWithText("3 backups, 48 MB").assertExists()
        tap("Test the backup")
        assertEquals(listOf(BackupTarget.LOCAL_FILE), g.backup.tested)
        rule.onNodeWithText("12,345 messages and 210 pictures can be read", substring = true).assertExists()
        g.backup.percent.value = 45
        rule.waitForIdle()
        rule.onNodeWithText("Testing, 45%").assertExists()
        rule.onNodeWithText("Test the backup").assertDoesNotExist()
    }

    @Test fun aBadBackupIsMadeAgain() {
        val g = SpiedGraph(graph(withFolder))
        g.backup.answer = { g.backup.good(it).copy(error = BackupError.BAD_FILE) }
        testPage(g)
        tap("Test the backup")
        rule.onNodeWithText("cannot be read. Make a new one.", substring = true).assertExists()
        rule.onAllNodesWithText("Back up now").onLast().performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf(BackupTarget.LOCAL_FILE), g.backup.targets)
    }

    @Test fun noNetworkIsNotABadBackup() {
        val g = SpiedGraph(graph(used.copy(backup = used.backup.copy(wifiOnly = false)))).also { it.backup.signedIn() }
        g.backup.answer = { g.backup.good(it).copy(error = BackupError.NO_NETWORK) }
        testPage(g)
        tap("Test the backup")
        rule.onNodeWithText("For Google Drive, the whole file is downloaded first.").assertIsDisplayed()
        assertTrue(g.backup.tested.isEmpty())
        tapOnTop("Google Drive")
        assertEquals(listOf(BackupTarget.GOOGLE_DRIVE), g.backup.tested)
        rule.onNodeWithText("Not tested. No internet connection").assertIsDisplayed()
        rule.onNodeWithText("cannot be read", substring = true).assertDoesNotExist()
    }

    @Test fun withoutABackupThereIsNothingToTest() {
        val g = SpiedGraph(graph()).also { it.backup.flow.value = BackupState() }
        testPage(g)
        rule.onNodeWithText("Test the backup").assertDoesNotExist()
    }

    @Test fun codesOnTheLockScreenAreOneSettingInTwoPlaces() {
        val g = graph()
        show { LockSettingsScreen(g, {}) }
        tap("On the lock screen")
        tapOnTop("Hide all")
        assertEquals(LockScreenText.HIDE_ALL, g.settings.settings.value.notifications.lockScreen)
        tap("Hide codes in the list")
        assertTrue(g.settings.settings.value.otp.hideInList)
    }

    @Test fun theOtherAppIsNamedOnlyUntilItCloses() {
        val g = graph()
        show { SettingsScreen(g, nav) }
        rule.onNodeWithText("Move from SMS Organizer").assertExists()
        rule.onNodeWithText("23 days left").assertExists()
    }

    @Test fun afterItClosedOnlyTheImportIsLeft() {
        val g = graph().also { it.clock.time += 40 * 86_400_000L }
        show { SettingsScreen(g, nav) }
        rule.onNodeWithText("Swipe actions").assertExists()
        rule.onNodeWithText("Move from SMS Organizer").assertDoesNotExist()
    }

    @Test fun readingEverythingAgainAsksFirst() {
        val g = graph()
        show { MovingScreen(g, {}, {}) }
        tap("Read all SMS again")
        rule.onNodeWithText("Read all SMS again?").assertIsDisplayed()
        assertEquals(IndexPhase.IDLE, g.system.index.value.phase)
        rule.mainClock.autoAdvance = false
        tapOnTop("Read again")
        assertEquals(IndexPhase.REBUILDING, g.system.index.value.phase)
        rule.mainClock.autoAdvance = true
    }

    @Test fun numbersThatStartWithDigitsAreBlocked() {
        val g = graph()
        show { BlockedScreen(g, {}) }
        tap("Block")
        rule.onNodeWithText("Pattern").assertDoesNotExist()
        tapOnTop("Starts with")
        rule.onNode(hasSetTextAction()).performTextInput("1 40")
        tapOnTop("Save")
        val saved = runBlocking { g.spam.blockRules.first() }.last { it.kind == BlockKind.PATTERN }
        assertEquals("140*", saved.value)
        rule.onNodeWithContentDescription("Remove 140").assertExists()
    }

    @Test fun nightIsQuietWhenAsked() {
        val g = graph()
        show { NotificationsScreen(g, {}) }
        tap("10 PM to 7 AM")
        assertTrue(g.settings.settings.value.notifications.quietAtNight)
        rule.onNodeWithText("Codes, personal messages and scam warnings still ring.").assertExists()
    }

    /** The words beside the mark are true for each result; only a restriction that Android reports is called one. */
    @Test fun theBatteryLineSaysWhatWasFound() {
        val g = graph()
        var found = HealthResult.OK
        val checked = object : AppGraph by g {
            override val system = object : SystemRepository by g.system {
                override suspend fun healthCheck() = listOf(HealthItem(HealthCheck.BATTERY, found, HealthFix.BATTERY_SETTINGS.takeIf { found != HealthResult.OK }))
            }
        }
        var page by mutableIntStateOf(0)
        show { key(page) { HealthScreen(checked, {}) } }
        mapOf(HealthResult.OK to "Battery not restricted", HealthResult.WARNING to "Check battery settings", HealthResult.PROBLEM to "Battery restricted").forEach { (result, words) ->
            found = result
            page++
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(2_000)
            rule.onNodeWithText(words).assertExists()
        }
    }

    @Test fun fixAllGoesThroughEveryOpenCheck() {
        val g = graph()
        g.system.current.value = g.system.state.value.copy(batteryUnrestricted = false)
        val seen = mutableListOf<HealthCheck>()
        // Two checks that open a sheet of this app, so the test sees them come one after the other.
        val open = object : AppGraph by g {
            override val system = object : SystemRepository by g.system {
                override suspend fun healthCheck() = listOf(HealthCheck.AUTOSTART, HealthCheck.BATTERY).map { HealthItem(it, HealthResult.WARNING, HealthFix.AUTOSTART_SETTINGS) }.also { seen += HealthCheck.AUTOSTART }
            }
        }
        show { HealthScreen(open, {}) }
        tap("Fix all")
        repeat(2) {
            rule.onNodeWithText("Open settings").assertIsDisplayed()
            closeSheet()
            rule.mainClock.advanceTimeBy(1_000)
            rule.waitForIdle()
        }
        rule.onNodeWithText("Open settings").assertDoesNotExist()
        assertTrue(seen.size >= 3)
    }

    @Test fun messagesThatAreMissingAreReadAgain() {
        val g = graph()
        var again = 0
        val broken = object : AppGraph by g {
            override val system = object : SystemRepository by g.system {
                override val messageCheck = MutableStateFlow(MessageCheck(100, 98, listOf(FailedMessage("1", "AD-SHOPIN", null))))
                override suspend fun readFailedAgain() { again++ }
            }
        }
        show { HealthScreen(broken, {}) }
        rule.onNodeWithText("1 message is missing").assertExists()
        tap("1 message could not be read")
        rule.onNodeWithText("AD-SHOPIN").assertIsDisplayed()
        tapOnTop("Try again")
        assertEquals(1, again)
    }

    @Test fun aboutShowsWhatWasSentAndOnlyAddressesThatExist() {
        val g = graph()
        show { AboutPage(g, {}, {}, Modifier, Addresses(source = "https://example.com/source")) { 0 } }
        rule.onNodeWithText("0 bytes").assertExists()
        rule.onNodeWithText("Source code").assertExists()
        rule.onNodeWithText("Report a problem").assertDoesNotExist()
        rule.onNodeWithText("Rate the app").assertDoesNotExist()
        tap("Privacy policy")
        rule.onNodeWithText("There is no account, no advertising", substring = true).assertExists()
        rule.onNodeWithText("Open on the web").assertDoesNotExist()
    }

    @Test fun offlinePolicyOmitsDriveButKeepsLocalDataDisclosures() {
        show { Policy(null, online = false) }
        rule.onNodeWithText("This version has no internet permission.").assertExists()
        rule.onNodeWithText("Google Drive", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Google handles sign-in", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Messages stay in Android", substring = true).assertExists()
    }

    @Test fun aPhoneThatDoesNotCountSaysNothing() {
        val g = graph()
        show { AboutPage(g, {}, {}, Modifier) { null } }
        rule.onNodeWithText("Sent since the phone was switched on").assertDoesNotExist()
    }

    @Test fun aBuildWithoutGooglesLibrariesDoesNotListThem() {
        val g = graph()
        var google by mutableStateOf(true)
        show { AboutPage(g, {}, {}, Modifier, withGoogle = google) { null } }
        tap("Fonts and licences")
        val names = listOf("Google Play services", "Google Play In-App Updates")
        names.forEach { rule.onNodeWithText(it).assertExists() }
        google = false
        names.forEach { rule.onNodeWithText(it).assertDoesNotExist() }
        rule.onNodeWithText("AndroidX, Jetpack Compose").assertExists()
    }

    private fun hasClick() = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)
}

@androidx.compose.runtime.Composable
private fun ChatPickerHost(graph: AppGraph) {
    var chosen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(emptySet<ConversationId>()) }
    ChatPicker(graph, chosen, { chosen = it })
}

private fun SettingsNav.copyWith(openBackup: () -> Unit) = SettingsNav(
    openLook, openTabs, openDualSim, openNotifications, openSwipes, openCleanUp, openBlocked, openLanguage, openLock, openBackup,
    openHealth, openDeveloperOptions, openAbout, openSpendSense,
)
