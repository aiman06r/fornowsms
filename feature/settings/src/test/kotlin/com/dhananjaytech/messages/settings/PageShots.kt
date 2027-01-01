package com.dhananjaytech.messages.settings

import kotlinx.coroutines.flow.flowOf
import com.dhananjaytech.messages.model.SystemRepository
import com.dhananjaytech.messages.model.MessageCheck
import com.dhananjaytech.messages.model.FailedMessage
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.phone.rememberSafeWrites
import com.dhananjaytech.messages.design.text.rememberTimes
import com.dhananjaytech.messages.design.phone.OwnerCheck
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.BackupError
import com.dhananjaytech.messages.model.BackupProgress
import com.dhananjaytech.messages.model.BackupTarget
import com.dhananjaytech.messages.model.WaitingBackup
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ImportResult
import com.dhananjaytech.messages.model.settings.AppLanguage
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BackupSchedule
import com.dhananjaytech.messages.model.settings.BackupSettings
import com.dhananjaytech.messages.model.settings.CleanUpRule
import com.dhananjaytech.messages.model.settings.CleanUpSettings
import com.dhananjaytech.messages.model.settings.DeveloperSettings
import com.dhananjaytech.messages.model.settings.LanguageSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.OtpAutoDelete
import com.dhananjaytech.messages.model.settings.OtpSettings
import com.dhananjaytech.messages.model.settings.SendSettings
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings as a user has them after some weeks, so that no list is empty. */
internal val used = AppSettings(
    startDone = true,
    otp = OtpSettings(autoDelete = OtpAutoDelete.ONE_DAY),
    cleanUp = CleanUpSettings(rules = listOf(CleanUpRule("a", CategoryId.OFFERS, 30), CleanUpRule("b", CategoryId.ORDERS, 365))),
    sending = SendSettings(delaySeconds = 5, signature = "Asha", quickReplies = listOf("I will call you back", "On my way", "धन्यवाद, कल मिलते हैं")),
    lock = LockSettings(scope = LockScope.MONEY).with(LockScope.CHOSEN_CHATS, true),
    backup = BackupSettings(
        schedule = BackupSchedule.DAILY, toDrive = true, driveSchedule = BackupSchedule.DAILY,
        localFolder = "content://com.android.externalstorage.documents/tree/primary%3ABackups%2FMessages",
    ),
)

internal enum class Screen(val draw: @Composable (FakeAppGraph, SettingsNav) -> Unit) {
    HOME({ g, nav -> SettingsScreen(g, nav) }),
    NOTIFICATIONS({ g, _ -> NotificationsScreen(g, {}) }),
    HEALTH({ g, _ -> HealthScreen(g, {}) }),
    SWIPES({ g, _ -> SwipesScreen(g, {}) }),
    CLEAN_UP({ g, _ -> CleanUpScreen(g, {}, openBin = {}) }),
    BLOCKED({ g, _ -> BlockedScreen(g, {}) }),
    SENDING({ g, _ -> SendingScreen(g, {}) }),
    LANGUAGE({ g, _ -> LanguagePage(g, {}, Modifier, AppLanguage.entries) }),
    LOCK({ g, _ -> LockSettingsScreen(g, {}) }),
    BACKUP({ g, _ -> BackupScreen(g, {}) }),
    MOVING({ g, _ -> MovingScreen(g, {}, {}) }),
    ABOUT({ g, _ -> AboutPage(g, {}, {}, Modifier, ALL_ADDRESSES) { 0 } }),
    UNLOCK({ g, _ -> UnlockScreen(g) }),
}

/** The page "About" as it is when the owner has given every address. */
internal val ALL_ADDRESSES = Addresses("https://example.com/source", "https://example.com/privacy", "help@example.com", "https://example.com/store")

/** Every screen in light, dark, black and at 200% text. */
@RunWith(ParameterizedRobolectricTestRunner::class)
internal class PageShots(private val screen: Screen, private val look: Look) : Stage() {
    @Test @Config(qualifiers = TALL) fun page() = draw()
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun small() { if (look == Look.BIG) draw("_320") }
    @Test @Config(qualifiers = "w915dp-h412dp-land-xhdpi") fun wide() { if (look == Look.LIGHT) draw("_wide") }

    private fun draw(end: String = "") {
        val graph = graph(used)
        versionName("1.0")
        // The phone's lock window stays open, so the locked screen can be seen.
        val check = object : OwnerCheck { override val ready = true; override fun ask(title: String, onResult: (Boolean) -> Unit) = Unit }
        if (screen == Screen.SENDING) schedule(graph, "Happy birthday! See you at seven")
        if (screen == Screen.UNLOCK) graph.lock.lockNow()
        show(look, check = check) { screen.draw(graph, nav) }
        shoot("${screen.name.lowercase()}_${look.name.lowercase()}$end")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}")
        fun all() = Screen.entries.flatMap { s -> (Look.entries - Look.STILL).map { arrayOf<Any>(s, it) } }
    }
}

/** States and sheets that a fresh page does not show. */
internal class StateShots : Stage() {
    private fun tap(text: String) { rule.onNodeWithText(text).performClick(); rule.waitForIdle() }

    private fun repairs(look: Look, language: AppLanguage? = null) {
        val base = graph(used)
        base.system.current.value = base.system.state.value.copy(granted = emptySet())
        val g = SpiedGraph(base)
        g.backup.failed(BackupTarget.LOCAL_FILE, BackupError.FOLDER_LOST)
        show(look, language) { SettingsScreen(g, nav, contentPadding = underBar) }
        shoot("repairs_${language ?: look}")
    }

    @Test fun repairsLight() = repairs(Look.LIGHT)
    @Test fun repairsDark() = repairs(Look.DARK)
    @Test fun repairsBig() = repairs(Look.BIG)
    @Test fun repairsHindi() = repairs(Look.LIGHT, AppLanguage.HINDI)

    @Test fun homeNotAllowed() {
        val graph = graph(AppSettings(startDone = true, developer = DeveloperSettings(shown = true)))
        graph.system.current.value = graph.system.state.value.copy(isDefaultSmsApp = false, granted = emptySet())
        show(Look.LIGHT) { SettingsScreen(graph, nav, contentPadding = underBar) }
        shoot("state_home_not_allowed")
    }

    @Test @Config(qualifiers = "w392dp-h860dp-xhdpi") fun homeEndUnderBar() {
        val graph = graph(used)
        show(Look.LIGHT) {
            SettingsScreen(graph, nav, contentPadding = underBar)
            // Stands for the glass bar of the app.
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp).height(64.dp).background(AppTheme.colors.accentSoft.copy(alpha = 0.8f), CircleShape))
        }
        repeat(3) { rule.onNodeWithText("Swipe actions").performTouchInput { down(center); repeat(8) { moveBy(Offset(0f, -120f)) }; up() }; rule.waitForIdle() }
        shoot("state_home_end")
    }

    @Test fun search() {
        val graph = graph(used)
        show(Look.LIGHT) { SettingsScreen(graph, nav) }
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("lock")
        shoot("state_search")
    }

    @Test fun searchNothing() {
        val graph = graph(used)
        show(Look.LIGHT) { SettingsScreen(graph, nav) }
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("zebra")
        shoot("state_search_nothing")
    }

    @Test fun mode() { val g = graph(); show(Look.LIGHT) { NotificationsScreen(g, {}) }; tap("Offers"); shoot("sheet_mode") }
    @Test fun buttons() { val g = graph(); show(Look.LIGHT) { NotificationsScreen(g, {}) }; tap("Buttons"); shoot("sheet_buttons") }
    @Test fun buttonsBig() { val g = graph(); show(Look.BIG) { NotificationsScreen(g, {}) }; rule.onNodeWithText("Buttons").performScrollTo(); tap("Buttons"); shoot("sheet_buttons_big") }
    @Test fun swipe() { val g = graph(); show(Look.LIGHT) { SwipesScreen(g, {}) }; tap("Swipe left"); shoot("sheet_swipe") }

    @Test fun swipeHalf() {
        val g = graph(); show(Look.LIGHT) { SwipesScreen(g, {}) }
        rule.onNodeWithTag("try").performTouchInput { down(center); repeat(10) { moveBy(Offset(width * 0.05f, 0f)) } }
        shoot("state_swipe_half")
    }

    @Test fun rule() { val g = graph(used); show(Look.LIGHT) { CleanUpScreen(g, {}) }; tap("Offers"); shoot("sheet_rule") }
    @Test fun ruleBig() { val g = graph(used); show(Look.BIG) { CleanUpScreen(g, {}) }; rule.onNodeWithText("Offers").performScrollTo(); tap("Offers"); shoot("sheet_rule_big") }
    @Test fun block() { val g = graph(); show(Look.LIGHT) { BlockedScreen(g, {}) }; tap("Block"); shoot("sheet_block") }
    private fun rules(name: String, look: Look) {
        val g = graph()
        kotlinx.coroutines.runBlocking {
            g.spam.save(com.dhananjaytech.messages.model.BlockRule("a", com.dhananjaytech.messages.model.BlockKind.WORD, "lottery", false))
            g.spam.save(com.dhananjaytech.messages.model.BlockRule("b", com.dhananjaytech.messages.model.BlockKind.NUMBER, "98765 43210", false))
            g.spam.save(com.dhananjaytech.messages.model.BlockRule("c", com.dhananjaytech.messages.model.BlockKind.SENDER_ID, "HDFCBK", true))
        }
        show(look) { BlockedScreen(g, {}) }
        shoot(name)
    }

    @Test fun rules() = rules("state_rules", Look.LIGHT)
    @Test fun rulesBlack() = rules("state_rules_black", Look.BLACK)
    @Test fun rulesBig() = rules("state_rules_big", Look.BIG)
    @Test fun steps() { val g = graph(); show(Look.LIGHT) { HealthScreen(g, {}) }; tap("Settings on this phone"); shoot("sheet_steps") }
    @Test fun lockText() { val g = graph(used); show(Look.LIGHT) { LockSettingsScreen(g, {}) }; tap("On the lock screen"); shoot("sheet_lock_text") }
    @Test fun quiet() { val g = graph(); show(Look.LIGHT) { NotificationsScreen(g, {}) }; rule.onNodeWithText("10 PM to 7 AM").performScrollTo(); tap("10 PM to 7 AM"); shoot("state_quiet") }
    private fun codes(name: String, look: Look, language: AppLanguage? = null) {
        val g = graph()
        g.system.blocked = com.dhananjaytech.messages.model.CodeBlock.entries.drop(1).map { com.dhananjaytech.messages.model.CodeBlocked(it) }
        kotlinx.coroutines.runBlocking { g.settings.update { it.alwaysShowCodes(true) } }
        show(look, language) { NotificationsScreen(g, {}) }; shoot(name)
    }
    @Test fun codesBlocked() = codes("state_codes_blocked", Look.LIGHT)
    @Test fun codesBlockedBig() = codes("state_codes_blocked_big", Look.BIG, AppLanguage.TAMIL)
    @Test fun languageNow() { val g = graph(); show(Look.LIGHT) { LanguageScreen(g, {}) }; shoot("state_language_only_english") }
    private fun policy(look: Look, language: AppLanguage? = null) {
        val g = SpiedGraph(graph())
        show(look, language) { AboutScreen(g, {}, {}) }
        shoot("about_${language ?: look}_drive")
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        rule.onNodeWithText(context.inLanguage(language).getString(R.string.settings_policy)).performScrollTo().performClick()
        if (language == AppLanguage.HINDI) rule.onNodeWithText("ऐप आपके मैसेज", substring = true).assertExists()
        shoot("policy_${language ?: look}")
    }

    @Test fun policy() = policy(Look.LIGHT)
    @Test fun policyDark() = policy(Look.DARK)
    @Test fun policyBig() = policy(Look.BIG)
    @Test fun policyHindi() = policy(Look.LIGHT, AppLanguage.HINDI)
    @Test fun aboutNow() { val g = graph(); versionName("1.0"); show(Look.LIGHT) { AboutScreen(g, {}, {}) }; shoot("state_about_without_addresses") }
    @Test fun reset() { val g = graph(); show(Look.LIGHT) { AboutScreen(g, {}, {}) }; rule.onNodeWithText("Reset all settings").performScrollTo(); tap("Reset all settings"); shoot("dialog_reset") }
    @Test fun binOff() { val g = graph(); show(Look.LIGHT) { CleanUpScreen(g, {}) }; rule.onNodeWithText("Recycle bin").performScrollTo(); tap("Recycle bin"); shoot("dialog_bin_off") }
    @Test fun afterTheMove() { val g = graph(); g.clock.time += 40 * 86_400_000L; show(Look.LIGHT) { MovingScreen(g, {}, {}) }; shoot("state_moving_over") }
    @Test fun homeAfterTheMove() { val g = graph(used); g.clock.time += 40 * 86_400_000L; show(Look.LIGHT) { SettingsScreen(g, nav) }; shoot("state_home_after_move") }

    private fun messageCheck(name: String, look: Look, check: MessageCheck, onPage: () -> Unit = {}) {
        val g = graph()
        val counted = object : AppGraph by g { override val system = object : SystemRepository by g.system { override val messageCheck = flowOf(check) } }
        show(look) { HealthScreen(counted, {}) }
        onPage()
        shoot(name)
    }
    private val unread = listOf(FailedMessage("1", "AD-SHOPIN", 1_798_000_000_000), FailedMessage("2", null, null))

    @Test fun allMessagesAreHere() = messageCheck("state_health_all_here", Look.LIGHT, MessageCheck(24_310, 24_310, emptyList()))
    @Test fun someMessagesAreMissing() = messageCheck("state_health_missing", Look.DARK, MessageCheck(24_310, 24_296, unread))
    @Test fun someMessagesAreMissingBig() = messageCheck("state_health_missing_big", Look.BIG, MessageCheck(24_310, 24_296, unread))
    @Test fun messagesNotRead() = messageCheck("sheet_not_read", Look.LIGHT, MessageCheck(24_310, 24_308, unread)) {
        rule.onNodeWithText("2 messages could not be read").performScrollTo(); tap("2 messages could not be read")
    }

    @Test fun licences() { val g = graph(); show(Look.LIGHT) { AboutScreen(g, {}, {}) }; tap("Fonts and licences"); shoot("sheet_licences") }
    @Test fun chats() { val g = graph(); show(Look.LIGHT) { LockSettingsScreen(g, {}) }; tap("Locked chats"); waitForText("Aai"); shoot("sheet_chats") }
    @Test fun noScreenLock() { val g = graph(); show(Look.LIGHT, check = SaidYes(ready = false)) { LockSettingsScreen(g, {}) }; tap("Whole app"); shoot("dialog_no_screen_lock") }

    @Test fun healthy() {
        val g = graph()
        g.system.current.value = g.system.state.value.copy(batteryUnrestricted = true)
        show(Look.DARK) { HealthScreen(g, {}) }
        shoot("state_healthy")
    }

    @Test fun notDefaultHealth() {
        val g = graph()
        g.system.current.value = g.system.state.value.copy(isDefaultSmsApp = false)
        show(Look.LIGHT) { HealthScreen(g, {}) }
        shoot("state_health_problem")
    }

    @Test fun hindi() { val g = graph(used.copy(language = LanguageSettings(app = AppLanguage.HINDI))); show(Look.LIGHT, AppLanguage.HINDI) { LanguagePage(g, {}, Modifier, AppLanguage.entries) }; shoot("state_hindi") }

    @Test fun longSignatureInTamil() {
        val g = graph(used.copy(sending = used.sending.copy(signature = "அன்புடன் ஆஷா, சென்னை அலுவலகம், மாலை ஆறு மணிக்குப் பிறகு அழைக்கவும்", quickReplies = listOf("நான் பிறகு அழைக்கிறேன், இப்போது கூட்டத்தில் இருக்கிறேன், தயவுசெய்து மாலை வரை காத்திருக்கவும்"))))
        show(Look.BIG) { SendingScreen(g, {}) }
        shoot("state_tamil_big")
    }

    private fun moveTime(name: String, look: Look) {
        val g = graph(used)
        schedule(g, "Happy birthday! See you at seven")
        show(look) { SendingScreen(g, {}) }
        // The signature stands under the words.
        rule.onNodeWithText("Happy birthday! See you at seven", substring = true).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Change the time").performScrollTo()
        tap("Change the time")
        // The clock and the days belong to `WhenSheet` of :core:design; asked for in REQUESTS.md.
        shoot(name, setOf("\"Hour\"", "\"Minute\"", "2026\" reacts", "2027\" reacts"))
    }

    @Test fun whenSheet() = moveTime("sheet_when", Look.LIGHT)
    @Test fun whenSheetDark() = moveTime("sheet_when_dark", Look.DARK)
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun whenSheetBig() = moveTime("sheet_when_big_320", Look.BIG)

    // Backup

    private fun backup(name: String, settings: AppSettings = used, look: Look = Look.LIGHT, set: SpyBackup.() -> Unit) {
        val spied = SpiedGraph(graph(settings)).also { it.backup.set() }
        show(look) { BackupScreen(spied, {}) }
        shoot(name)
    }

    @Test fun backupFirstTime() = backup("state_backup_first", AppSettings(startDone = true)) { firstFolder = "Documents/Messages"; flow.value = com.dhananjaytech.messages.model.BackupState() }
    @Test fun backupFirstTimeDark() = backup("state_backup_first_dark", AppSettings(startDone = true), Look.DARK) { firstFolder = "Documents/Messages"; flow.value = com.dhananjaytech.messages.model.BackupState() }
    @Test @Config(qualifiers = "w320dp-h1400dp-xhdpi") fun backupFirstTimeBig() = backup("state_backup_first_big_320", AppSettings(startDone = true), Look.BIG) { firstFolder = "Documents/Messages"; flow.value = com.dhananjaytech.messages.model.BackupState() }

    private fun tested(name: String, look: Look = Look.LIGHT, set: SpyBackup.() -> Unit) {
        val g = SpiedGraph(graph(used)).also { it.backup.signedIn(); it.backup.flow.value = it.backup.flow.value.copy(usedBytes = 48_000_000, keptFiles = mapOf(BackupTarget.LOCAL_FILE to 2, BackupTarget.GOOGLE_DRIVE to 1)); it.backup.set() }
        show(look) { BackupScreen(g, {}) }
        shoot(name)
    }
    @Test fun testedGood() = tested("state_backup_tested") { lastTest.value = good(BackupTarget.LOCAL_FILE) }
    @Test fun testedGoodLarger() = tested("state_backup_tested_130", Look.LARGER) { lastTest.value = good(BackupTarget.LOCAL_FILE) }
    @Test @Config(qualifiers = "w320dp-h2400dp-xhdpi") fun testedGoodBig() = tested("state_backup_tested_big_320", Look.BIG) { lastTest.value = good(BackupTarget.GOOGLE_DRIVE) }
    @Test fun testedBad() = tested("state_backup_tested_bad", Look.DARK) { lastTest.value = good(BackupTarget.LOCAL_FILE).copy(error = BackupError.BAD_FILE) }
    @Test fun testing() = tested("state_backup_testing") { percent.value = 45 }
    @Test fun testPlaces() = sheet("part_test_places") { TestPlaces("Documents/Messages", {}, {}) }
    @Test fun restoreSources() = sheet("part_restore_sources") { RestoreSources("Documents/Messages", {}, {}, "Today, 11 PM") }
    @Test fun restoredOnANewPhone() = sheet("part_restored_new_phone") { ImportSummary(ImportResult(12_340, 4_105, 0)) {} }
    @Test fun restoredOnANewPhoneBig() = sheet("part_restored_new_phone_big", Look.BIG) { ImportSummary(ImportResult(12_340, 4_105, 0)) {} }
    @Test fun backupRunning() = backup("state_backup_running") { signedIn(); flow.value = flow.value.copy(running = BackupProgress(false, BackupTarget.LOCAL_FILE, 3120, 9800)) }
    @Test fun backupRunningBig() = backup("state_backup_running_big", look = Look.BIG) { flow.value = flow.value.copy(running = BackupProgress(false, BackupTarget.LOCAL_FILE, 3120, 9800)) }
    @Test fun restoreRunning() = backup("state_restore_running", look = Look.DARK) { signedIn(); flow.value = flow.value.copy(running = BackupProgress(true, BackupTarget.LOCAL_FILE, 6000, 9800)) }
    @Test fun backupDrive() = backup("state_backup_drive", used.copy(backup = used.backup.copy(encrypt = true)), Look.DARK) { signedIn() }
    @Test fun backupError() = backup("state_backup_error") { signedIn(); flow.value = flow.value.copy(error = BackupError.SIGN_IN_NEEDED) }
    private fun SpyBackup.bothFailed() { signedIn(); failed(BackupTarget.LOCAL_FILE, BackupError.FOLDER_LOST); failed(BackupTarget.GOOGLE_DRIVE, BackupError.NO_SPACE) }
    @Test fun backupErrors() = backup("state_backup_errors") { bothFailed() }
    @Test fun backupErrorsDark() = backup("state_backup_errors_dark", look = Look.DARK) { bothFailed() }
    @Test @Config(qualifiers = "w320dp-h1400dp-xhdpi") fun backupErrorsBig() = backup("state_backup_errors_big_320", look = Look.BIG) { bothFailed() }
    @Test fun backupIncomplete() = backup("state_backup_incomplete") { signedIn(); failed(BackupTarget.LOCAL_FILE, BackupError.INCOMPLETE) }
    @Test @Config(qualifiers = "w320dp-h1400dp-xhdpi") fun backupIncompleteBig() = backup("state_backup_incomplete_big_320", look = Look.BIG) { signedIn(); failed(BackupTarget.GOOGLE_DRIVE, BackupError.INCOMPLETE) }
    @Test fun backupNotDefault() = backup("state_backup_not_default") { failed(BackupTarget.LOCAL_FILE, BackupError.NOT_DEFAULT_APP) }
    @Test fun backupNoAccess() = backup("state_backup_no_access") { failed(BackupTarget.LOCAL_FILE, BackupError.SMS_ACCESS_OFF) }
    @Test fun backupWaiting() = backup("state_backup_waiting") { signedIn(); waits(WaitingBackup(BackupTarget.GOOGLE_DRIVE, 0, 62)) }
    @Test fun backupWaitingDark() = backup("state_backup_waiting_dark", look = Look.DARK) { signedIn(); waits(WaitingBackup(BackupTarget.LOCAL_FILE, 0, 50), WaitingBackup(BackupTarget.GOOGLE_DRIVE, 0, 62)) }
    @Test fun backupWaitingBig() = backup("state_backup_waiting_big", used.copy(backup = used.backup.copy(schedule = BackupSchedule.OFF)), Look.BIG) { signedIn(); waits(WaitingBackup(BackupTarget.LOCAL_FILE, 0, 50), WaitingBackup(BackupTarget.GOOGLE_DRIVE, 0, 62)) }
    @Test fun restoreStopped() = backup("state_restore_stopped") { open.value = ImportResult(1200, 400, 0) }
    @Test fun backupOnACard() = backup("state_backup_card", used.copy(backup = used.backup.copy(localFolder = "content://com.android.externalstorage.documents/tree/1A2B-3C4D%3ABackups", toDrive = false))) { flow.value = flow.value.copy(usedBytes = 48_200_000) }
    @Test fun backupInAnotherApp() = backup("state_backup_other_app", used.copy(backup = used.backup.copy(localFolder = "content://com.example.cloud.documents/tree/abc", toDrive = false))) { }
    @Test fun restoreStoppedInPart() = backup("state_restore_stopped_in_part") { open.value = ImportResult(1200, 400, 0, total = 9_800) }
    @Test fun driveNotSetUp() = backup("state_drive_not_set_up") { driveReady = false }

    private fun sheet(name: String, look: Look = Look.LIGHT, content: @Composable () -> Unit) {
        show(look) { Box(Modifier.fillMaxSize().background(AppTheme.colors.background).padding(16.dp)) { content() } }
        shoot(name)
    }

    @Test fun password() { val g = graph(); sheet("part_password") { PasswordForm(false, g.backup, {}, {}) } }
    @Test fun passwordNotSaved() {
        val g = SpiedGraph(graph()).also { it.backup.refuse = { com.dhananjaytech.messages.model.PasswordResult.NotSaved } }
        show(Look.LIGHT) { Box(Modifier.fillMaxSize().background(AppTheme.colors.background).padding(16.dp)) { PasswordForm(true, g.backup, {}, {}) } }
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("long enough")
        rule.onAllNodes(hasSetTextAction()).onLast().performTextInput("long enough")
        rule.onNodeWithText("Save").performClick()
        shoot("part_password_not_saved")
    }
    @Test fun passwordRemove() {
        val g = graph()
        show(Look.LIGHT) { Box(Modifier.fillMaxSize().background(AppTheme.colors.background).padding(16.dp)) { PasswordForm(true, g.backup, {}, {}) } }
        tap("Remove password")
        shoot("dialog_password_remove")
    }
    @Test fun recoveryKey() = sheet("part_recovery_key") { RecoveryKeyCard("7K2M-9QX4-B6TN-W3HC-5RDV-8FJP-2YGZ-4ASE") {} }
    @Test fun recoveryKeyBig() = sheet("part_recovery_key_big", Look.BIG) { RecoveryKeyCard("7K2M-9QX4-B6TN-W3HC-5RDV-8FJP-2YGZ-4ASE") {} }
    @Test fun export() = sheet("part_export") { ExportChoices({}, {}, {}) }
    @Test fun imported() = sheet("part_import_done") { ImportSummary(ImportResult(12_340, 4_105, 3)) }

    @Test fun preview() {
        val g = graph()
        sheet("part_restore") { RestoreBody("content://x", g.backup, rememberTimes(g.clock, null), g.clock.now(), true, {}) {} }
    }

    @Test fun previewNotDefault() {
        val g = graph()
        sheet("part_restore_not_default") { RestoreBody("content://x", g.backup, rememberTimes(g.clock, null), g.clock.now(), false, {}) {} }
    }

    private fun wifi(look: Look, language: AppLanguage? = null) {
        val g = SpiedGraph(graph()).also { it.backup.unreadable = BackupError.NO_NETWORK }
        show(look, language) {
            LocalizedSheet({}, title = stringResource(R.string.settings_restore_ask)) {
                RestoreBody("drive:a", g.backup, rememberTimes(g.clock, null), g.clock.now(), true, {}, wifiOnly = true) {}
            }
        }
        if (language == AppLanguage.HINDI) rule.onNodeWithText("Wi-Fi कनेक्शन नहीं है").assertExists()
        shoot("wifi_${language ?: look}")
    }

    @Test fun wifiLight() = wifi(Look.LIGHT)
    @Test fun wifiDark() = wifi(Look.DARK)
    @Test fun wifiBig() = wifi(Look.BIG)
    @Test fun wifiHindi() = wifi(Look.LIGHT, AppLanguage.HINDI)

    @Test fun previewNoAccess() {
        val g = SpiedGraph(graph()).also { it.backup.unreadable = BackupError.SMS_ACCESS_OFF }
        sheet("part_restore_no_access") { RestoreBody("content://x", g.backup, rememberTimes(g.clock, null), g.clock.now(), true, {}) {} }
    }

    @Test fun previewLocked() {
        val g = SpiedGraph(graph()).also { it.backup.locked = "right" }
        sheet("part_restore_locked") { RestoreBody("content://x", g.backup, rememberTimes(g.clock, null), g.clock.now(), true, {}) {} }
    }

    /** The backup brings locks, and this phone cannot ask who holds it. */
    private fun previewWithLock(name: String, look: Look, ready: Boolean) {
        val g = graph()
        val backup = object : com.dhananjaytech.messages.model.BackupRepository by g.backup {
            override suspend fun prepareRestore(uri: String?, secret: String?) = g.backup.prepareRestore(uri, secret)?.copy(hasLock = true)
        }
        sheet(name, look) {
            androidx.compose.runtime.CompositionLocalProvider(com.dhananjaytech.messages.design.phone.LocalOwnerCheck provides SaidYes(ready)) {
                RestoreBody("content://x", backup, rememberTimes(g.clock, null), g.clock.now(), true, {}) {}
            }
        }
        val warning = rule.onAllNodesWithText("This phone has no screen lock, so anyone can open what you locked").fetchSemanticsNodes()
        kotlin.test.assertEquals(if (ready) 0 else 1, warning.size)
    }

    @Test fun previewLockWithoutScreenLock() = previewWithLock("part_restore_no_screen_lock", Look.LIGHT, ready = false)
    @Test fun previewLockWithoutScreenLockBig() = previewWithLock("part_restore_no_screen_lock_big", Look.BIG, ready = false)
    @Test fun previewLockWithScreenLock() = previewWithLock("part_restore_screen_lock", Look.LIGHT, ready = true)

    @Test fun previewWithoutPictures() {
        val g = graph()
        val backup = object : com.dhananjaytech.messages.model.BackupRepository by g.backup {
            override suspend fun prepareRestore(uri: String?, secret: String?) = g.backup.prepareRestore(uri, secret)?.copy(new = 0, pictures = 0, picturesToAdd = 4, picturesLeftOut = true)
        }
        sheet("part_restore_no_pictures") { RestoreBody("content://x", backup, rememberTimes(g.clock, null), g.clock.now(), true, {}) {} }
    }

    private fun copies(name: String, look: Look = Look.LIGHT, set: SpyBackup.() -> Unit) {
        val g = SpiedGraph(graph()).also { it.backup.set() }
        sheet(name, look) { DriveCopies(g.backup, rememberSafeWrites(rememberToastState()), rememberTimes(g.clock, null), g.clock.now(), {}, {}) }
    }

    @Test fun drivePassword() { val g = graph(); sheet("part_drive_password") { DrivePassword(g.backup) {} } }
    @Test fun drivePasswordBig() { val g = graph(); sheet("part_drive_password_big", Look.BIG) { DrivePassword(g.backup) {} } }
    @Test fun driveQuestion() = sheet("part_drive_question") { DriveQuestion(signedIn = false) {} }
    @Test fun driveDeleteAll() {
        val g = SpiedGraph(graph()).also { it.backup.twoPhones() }
        show(Look.LIGHT) { Box(Modifier.fillMaxSize().background(AppTheme.colors.background).padding(16.dp)) { DriveCopies(g.backup, rememberSafeWrites(rememberToastState()), rememberTimes(g.clock, null), g.clock.now(), {}, {}) } }
        tap("Delete all backups on Google Drive")
        shoot("dialog_drive_delete_all")
    }
    @Test fun driveCopies() = copies("part_drive_copies") { twoPhones() }
    @Test fun driveCopiesDark() = copies("part_drive_copies_dark", Look.DARK) { twoPhones() }
    @Test fun driveCopiesBig() = copies("part_drive_copies_big", Look.BIG) { twoPhones() }
    @Test fun driveCopiesNone() = copies("part_drive_copies_none") { }
    @Test fun driveCopiesOffline() = copies("part_drive_copies_offline") { copies = null }
}
