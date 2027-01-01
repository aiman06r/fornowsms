package com.dhananjaytech.messages.start

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.model.SimLook
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.model.SystemState
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.ThemeMode
import com.dhananjaytech.messages.model.updateLook
import com.dhananjaytech.messages.testing.ScreenshotTest
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/**
 * Every page and step of first start as a picture, with motion Off so each one is its resting state.
 */
class StartShots : ScreenshotTest() {

    private fun graph(mode: ThemeMode = ThemeMode.LIGHT, system: SystemState = FirstStart, change: (AppSettings) -> AppSettings = { it }): AppGraph =
        firstStartGraph(system).also { graph ->
            runBlocking {
                graph.settings.updateLook { it.copy(mode = mode) }
                graph.settings.update(change)
            }
        }

    private fun page(
        name: String,
        page: Int,
        mode: ThemeMode = ThemeMode.LIGHT,
        fontScale: Float = 1f,
        graph: AppGraph = graph(mode),
        env: StartEnvironment = PlainEnvironment(),
        saved: List<String>? = null,
    ) = shot(name, night = mode != ThemeMode.LIGHT, fontScale = fontScale) {
        Themed(graph) { StartFlow(graph, env, done = { }, firstPage = page, saved = saved) }
    }

    // Page 1
    @Test fun pockets() = page("start_1_pockets", 0)
    @Test fun pocketsDark() = page("start_1_pockets_dark", 0, ThemeMode.DARK)
    @Test fun pocketsBlack() = page("start_1_pockets_black", 0, ThemeMode.BLACK)
    @Test fun pocketsLargeText() = page("start_1_pockets_large", 0, fontScale = 2f)
    @Test fun pocketsLargerText() = page("start_1_pockets_130", 0, fontScale = 1.3f)

    // Page 2
    @Test fun compare() = page("start_2_sorted", 1)
    @Test fun compareDark() = page("start_2_sorted_dark", 1, ThemeMode.DARK)
    @Test fun compareBlack() = page("start_2_sorted_black", 1, ThemeMode.BLACK)
    @Test fun compareLargeText() = page("start_2_sorted_large", 1, fontScale = 2f)
    @Test fun compareFromGoogle() = page("start_2_sorted_google", 1, env = PlainEnvironment(previous = PreviousApp.GOOGLE_MESSAGES))
    @Test fun compareFromNoApp() = page("start_2_sorted_other", 1, env = PlainEnvironment(previous = PreviousApp.NONE))
    @Test fun compareLargerText() = page("start_2_sorted_130", 1, fontScale = 1.3f)

    // Page 3
    @Test fun look() = page("start_3_look", 2)
    @Test fun lookDark() = page("start_3_look_dark", 2, ThemeMode.DARK)
    @Test fun lookBlack() = page("start_3_look_black", 2, ThemeMode.BLACK)
    @Test fun lookLargeText() = page("start_3_look_large", 2, fontScale = 2f)
    @Test fun lookOneSim() = page("start_3_look_one_sim", 2, graph = StagedGraph(firstStartGraph(), sims = 1))
    @Test fun lookSameNames() = page("start_3_look_same_names", 2, graph = graph { it.copy(sims = it.sims.copy(looks = mapOf(1 to SimLook("Airtel"), 2 to SimLook("Airtel")))) })
    @Test fun lookNoSim() = page("start_3_look_no_sim", 2, graph = StagedGraph(firstStartGraph(), sims = 0))
    @Test fun lookLargerText() = page("start_3_look_130", 2, fontScale = 1.3f)
    // "Aa" at its largest and its smallest step.
    @Test fun lookTextAt130() = page("start_3_look_aa130", 2, graph = graph { it.copy(look = it.look.copy(textScale = 1.3f)) })
    @Test fun lookTextAt90() = page("start_3_look_aa90", 2, graph = graph { it.copy(look = it.look.copy(textScale = 0.9f)) })

    // The real steps
    private val missing = AllSet.copy(granted = setOf(AppPermission.SMS, AppPermission.PHONE_STATE))

    @Test fun stepRcs() = page("start_step_rcs", 2, saved = onStep(Step.RCS, Source.GOOGLE))
    @Test fun stepRcsDark() = page("start_step_rcs_dark", 2, ThemeMode.DARK, saved = onStep(Step.RCS, Source.GOOGLE))
    @Test fun stepRcsLargerText() = page("start_step_rcs_130", 2, fontScale = 1.3f, saved = onStep(Step.RCS, Source.GOOGLE))
    @Test fun stepRestricted() = page("start_step_restricted", 2, saved = onStep(Step.RESTRICTED))
    @Test fun stepRestrictedLargerText() = page("start_step_restricted_130", 2, fontScale = 1.3f, saved = onStep(Step.RESTRICTED))
    @Test fun stepContacts() = page("start_step_contacts", 2, graph = graph(system = missing), saved = onStep(Step.CONTACTS))
    @Test fun stepNotifications() = page("start_step_notifications", 2, graph = graph(system = missing), saved = onStep(Step.NOTIFICATIONS))
    @Test fun stepNotificationsDark() =
        page("start_step_notifications_dark", 2, ThemeMode.DARK, graph = graph(ThemeMode.DARK, missing), saved = onStep(Step.NOTIFICATIONS))
    private val sleeps = AllSet.copy(batteryUnrestricted = false)

    @Test fun stepBattery() = page("start_step_battery", 2, graph = graph(system = sleeps), saved = onStep(Step.BATTERY))
    @Test fun stepBatteryDark() =
        page("start_step_battery_dark", 2, ThemeMode.DARK, graph = graph(ThemeMode.DARK, sleeps), saved = onStep(Step.BATTERY))
    @Test fun stepBatteryLargerText() = page("start_step_battery_130", 2, fontScale = 1.3f, graph = graph(system = sleeps), saved = onStep(Step.BATTERY))
    @Test fun stepBatteryAgain() =
        page("start_step_battery_again", 2, graph = graph(system = sleeps), env = PlainEnvironment(maker = Maker.OPPO), saved = onStep(Step.BATTERY, opened = true))
    @Test fun stepBatteryLargeText() =
        page("start_step_battery_large", 2, fontScale = 2f, graph = graph(system = sleeps), env = PlainEnvironment(maker = Maker.XIAOMI), saved = onStep(Step.BATTERY))

    private fun reading(mode: ThemeMode = ThemeMode.LIGHT) =
        StagedGraph(graph(mode, AllSet) as com.dhananjaytech.messages.fake.FakeAppGraph, IndexState(IndexPhase.FIRST_READ, 1240, 3600))

    @Test fun stepImport() = page("start_step_import", 2, graph = reading(), saved = onStep(Step.IMPORT))
    @Test fun stepImportDark() = page("start_step_import_dark", 2, ThemeMode.DARK, graph = reading(ThemeMode.DARK), saved = onStep(Step.IMPORT))
    @Test fun stepImportLargerText() = page("start_step_import_130", 2, fontScale = 1.3f, graph = reading(), saved = onStep(Step.IMPORT))
    @Test fun stepImportLargeText() = page("start_step_import_large", 2, fontScale = 2f, graph = reading(), saved = onStep(Step.IMPORT))

    // "Restore a backup": where the backups are, then what the chosen file holds.
    private fun restore(name: String, file: String?, mode: ThemeMode = ThemeMode.LIGHT, fontScale: Float = 1f, drive: Boolean = false, hasLock: Boolean = false) {
        val plain = graph(mode, AllSet)
        val graph = if (!hasLock) plain else object : AppGraph by plain {
            override val backup = object : com.dhananjaytech.messages.model.BackupRepository by plain.backup {
                override suspend fun prepareRestore(uri: String?, secret: String?) = plain.backup.prepareRestore(uri, secret)?.copy(hasLock = true)
            }
        }
        shot(name, night = mode != ThemeMode.LIGHT, fontScale = fontScale) {
            Themed(graph) {
                val scope = rememberCoroutineScope()
                val state = remember {
                    StartState(graph, PlainEnvironment(), scope, { }, onStep(Step.IMPORT)).also {
                        it.secondary()
                        if (file != null) it.backupPicked(file)
                        if (drive) it.pickFromDrive()
                    }
                }
                Page { RestoreSheet(graph, state) { } }
            }
        }
    }

    @Test fun restoreChoose() = restore("start_restore_choose", null)
    @Test fun restoreChooseDark() = restore("start_restore_choose_dark", null, ThemeMode.DARK)
    @Test fun restoreFile() = restore("start_restore_sheet", "content://backups/phone.backup")
    @Test fun restoreFileDark() = restore("start_restore_sheet_dark", "content://backups/phone.backup", ThemeMode.DARK)
    @Test fun restoreFileLargerText() = restore("start_restore_sheet_130", "content://backups/phone.backup", fontScale = 1.3f)
    /** Locks come with the settings, and this phone has no screen lock. */
    @Test fun restoreLock() = restore("start_restore_lock", "content://backups/phone.backup", hasLock = true)

    @Test fun restoreDrive() = restore("start_restore_drive", null, drive = true)
    @Test fun restoreDriveDark() = restore("start_restore_drive_dark", null, ThemeMode.DARK, drive = true)
    @Test fun restoreDriveLargeText() = restore("start_restore_drive_large", null, fontScale = 2f, drive = true)

    // Other phones
    @Test
    fun smallPhone() {
        RuntimeEnvironment.setQualifiers("w320dp-h568dp-port-xhdpi")
        page("start_1_pockets_small", 0)
    }

    @Test
    fun smallPhoneLook() {
        RuntimeEnvironment.setQualifiers("w320dp-h568dp-port-xhdpi")
        page("start_3_look_small", 2)
    }

    @Test
    fun smallPhoneCompare() {
        RuntimeEnvironment.setQualifiers("w320dp-h568dp-port-xhdpi")
        page("start_2_sorted_small", 1)
    }

    @Test
    fun smallPhoneBattery() {
        RuntimeEnvironment.setQualifiers("w320dp-h568dp-port-xhdpi")
        page("start_step_battery_small", 2, graph = graph(system = sleeps), env = PlainEnvironment(maker = Maker.SAMSUNG), saved = onStep(Step.BATTERY))
    }

    @Test
    fun smallPhoneRcs() {
        RuntimeEnvironment.setQualifiers("w320dp-h568dp-port-xhdpi")
        page("start_step_rcs_small", 2, saved = onStep(Step.RCS, Source.GOOGLE))
    }

    @Test
    fun landscape() {
        RuntimeEnvironment.setQualifiers("w915dp-h412dp-land-xxhdpi")
        page("start_1_pockets_land", 0)
    }

    @Test
    fun landscapeLook() {
        RuntimeEnvironment.setQualifiers("w915dp-h412dp-land-xxhdpi")
        page("start_3_look_land", 2)
    }
}
