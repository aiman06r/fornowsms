package com.dhananjaytech.messages.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.SectionBand
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rowDivider
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.design.motion.SwapText
import com.dhananjaytech.messages.design.phone.rememberSettingsImport
import com.dhananjaytech.messages.design.text.rememberTimes
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.BackupError
import com.dhananjaytech.messages.model.BackupState
import com.dhananjaytech.messages.model.BackupTarget
import com.dhananjaytech.messages.model.ImportResult
import com.dhananjaytech.messages.model.SettingsImport
import com.dhananjaytech.messages.model.settings.BackupSchedule
import com.dhananjaytech.messages.model.settings.BackupSettings
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.delay

private val KEEP = listOf(1, 3, 5, 10)
/** A backup with a password has no type of its own. */
private val BACKUP_TYPES = arrayOf("*/*")
private val IMPORT_TYPES = arrayOf("text/xml", "application/xml", "text/csv", "text/comma-separated-values", "*/*")
private val SETTINGS_TYPES = arrayOf("application/json", "*/*")

private enum class BackupSheetKind { DRIVE, PASSWORD, RESTORE, COPIES, IMPORT, EXPORT, TEST }

/** What waits for a folder or an account. Android can make the page again behind the window that asks, so it is a value and no code. */
private enum class Waiting(val schedule: BackupSchedule? = null) {
    BACK_UP, OFF(BackupSchedule.OFF), DAILY(BackupSchedule.DAILY), WEEKLY(BackupSchedule.WEEKLY), MONTHLY(BackupSchedule.MONTHLY),
    /** The offer after a restore. */
    DAILY_TOLD(BackupSchedule.DAILY),
    DRIVE_ON, COPIES,
}

/** A job of this page that the repository reports as a plain backup or restore. */
private enum class FileJob(val phase: Int) { IMPORT(DesignR.string.common_reading_the_file), EXPORT(R.string.settings_saving_file) }

@Composable
internal fun BackupPage(graph: AppGraph, back: () -> Unit, modifier: Modifier, openMoving: (() -> Unit)?, tester: BackupTester? = null) {
    // Without a route of its own the page about SMS Organizer opens in here.
    var moving by rememberSaveable { mutableStateOf(false) }
    BackHandler(moving) { moving = false }
    if (moving) MovingPage(graph, { moving = false }, openBackup = { moving = false }, modifier)
    else BackupCards(graph, back, modifier, openMoving ?: { moving = true }, tester)
}

@Composable
private fun BackupCards(graph: AppGraph, back: () -> Unit, modifier: Modifier, openMoving: () -> Unit, tester: BackupTester?) {
    val page = rememberPageState(graph)
    val jobs = rememberBackupJobs(graph, page)
    val owner = rememberOwnerGate(graph)
    val settings = graph.settingsNow()
    val now = settings.backup
    val backup = graph.backup
    val state by backup.state.collectAsStateWithLifecycle()
    val open by backup.openRestore.collectAsStateWithLifecycle()
    val system by graph.system.state.collectAsStateWithLifecycle()
    val askDefault = rememberDefaultAppRequest(graph)
    val context = LocalContext.current
    val resources = LocalResources.current
    val times = rememberTimes(graph.clock, settings.language.use24Hour)
    var sheet by remember { mutableStateOf<BackupSheetKind?>(null) }
    /** The backup that the question is about, until it is answered. The question comes back when Android makes the page again. */
    var asked by rememberSaveable { mutableStateOf<String?>(null) }
    /** The same while its sheet is there, also while that leaves. */
    var source by remember { mutableStateOf(asked) }
    /** The answer so far about the look and settings. A new question starts with "yes". */
    val withLook = rememberSaveable(source) { mutableStateOf(true) }
    var fileJob by remember { mutableStateOf<FileJob?>(null) }
    var hasPassword by remember(now.encrypt) { mutableStateOf(now.encrypt) }
    var afterFolder by rememberSaveable { mutableStateOf<Waiting?>(null) }
    var afterSignIn by rememberSaveable { mutableStateOf<Waiting?>(null) }
    var more by rememberSaveable { mutableStateOf(false) }
    val running = state.running
    val idle = running == null && fileJob == null && !jobs.saving && !jobs.restoring
    val driveOn = now.toDrive && state.driveAccount != null
    val savedText = stringResource(R.string.settings_exported)
    val settingsInText = stringResource(DesignR.string.common_settings_imported)
    val neverText = stringResource(R.string.settings_not_yet)
    val dailyText = stringResource(R.string.settings_daily_on)
    val untestedText = stringResource(R.string.settings_test_later)
    fun change(edit: (BackupSettings) -> BackupSettings) = page.change { it.copy(backup = edit(it.backup)) }
    fun time(at: Long?) = at?.let { times.nearTime(it, graph.clock.now()) } ?: neverText
    fun writable(then: () -> Unit) = if (system.isDefaultSmsApp) then() else askDefault()
    fun ask(kind: BackupSheetKind) = owner { sheet = kind }
    /** Another file would replace the restore that stopped, so its card comes first: "Continue" or "Stop here". */
    fun choose(backupFile: String) { if (backup.openRestore.value == null) { asked = backupFile; source = backupFile } }
    fun work(job: FileJob, block: suspend () -> Unit) {
        fileJob = job
        jobs.forgetSeen(importing = job == FileJob.IMPORT)
        page.finish { try { block() } finally { fileJob = null } }
    }

    LaunchedEffect(Unit) { backup.checkFolder() }

    suspend fun goOn(next: Waiting) {
        when (next) {
            Waiting.BACK_UP -> {
                val onPhone = graph.settings.settings.value.backup.localFolder != null || backup.firstFolder != null
                jobs.backUp(listOfNotNull(BackupTarget.LOCAL_FILE.takeIf { onPhone }, BackupTarget.GOOGLE_DRIVE.takeIf { driveOn }))
            }
            Waiting.DRIVE_ON -> graph.settings.update { it.copy(backup = it.backup.copy(toDrive = true, driveSchedule = it.backup.schedule)) }
            Waiting.COPIES -> sheet = BackupSheetKind.COPIES
            // One schedule for every place.
            else -> {
                graph.settings.update { it.copy(backup = it.backup.copy(schedule = next.schedule!!, driveSchedule = next.schedule)) }
                if (next == Waiting.DAILY_TOLD) page.toast.show(dailyText)
            }
        }
    }
    val pickFolder = rememberBackupFolder(graph, page) {
        val next = afterFolder
        afterFolder = null
        next?.let { goOn(it) }
    }
    fun chooseFolder(next: Waiting? = null) = owner { afterFolder = next; pickFolder() }
    /** Goes on with [next] when there is a place for the backup. The first one on this phone needs the owner. */
    fun withPlace(next: Waiting) = when {
        now.localFolder != null || driveOn -> page.finish { goOn(next) }
        backup.firstFolder == null -> chooseFolder(next)
        state.lastLocalAt == null -> owner { page.finish { goOn(next) } }
        else -> page.finish { goOn(next) }
    }
    val pickBackup = rememberLauncherForActivityResult(remember(now.localFolder, backup) { OpenBackup(backupFolderUri(now.localFolder, backup.firstFolder)) }) { uri -> uri?.let { choose(it.toString()) } }
    val pickImport = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) work(FileJob.IMPORT) {
            jobs.fileResult { backup.importFile(uri.toString()) }?.let { jobs.show(it, fromBackup = false) }
        }
    }
    val onSettingsFile = rememberSettingsImport(backup, stringResource(R.string.settings_settings_file)) { read ->
        work(FileJob.IMPORT) { if (read() == SettingsImport.IMPORTED) page.toast.show(settingsInText) }
    }
    val pickSettings = rememberLauncherForActivityResult(OpenDocument(), onResult = onSettingsFile)
    fun save(uri: String, export: suspend (String) -> Unit) = work(FileJob.EXPORT) {
        jobs.fileResult { export(uri) }?.let { page.toast.show(savedText) }
    }
    val saveXml = rememberSave("text/xml") { save(it, backup::exportXml) }
    val saveCsv = rememberSave("text/csv") { save(it, backup::exportCsv) }
    val saveSettings = rememberSave("application/json") { save(it, backup::exportSettings) }

    /** Google's own window signs in. [next] comes when there is an account. */
    fun signIn(next: Waiting? = null) = owner { afterSignIn = next; backup.signInToDrive() }
    /** After a question that was not answered, or access that was taken away. What was to come after it still comes. */
    fun signInAgain() = owner { backup.signInToDrive(state.driveAccount) }
    fun withDrive(next: Waiting) = if (state.driveAccount != null) page.finish { goOn(next) } else signIn(next)
    LaunchedEffect(state.driveAccount) {
        val next = afterSignIn
        if (state.driveAccount != null && next != null) { afterSignIn = null; page.finish { goOn(next) } }
    }

    fun backUp() = withPlace(Waiting.BACK_UP)
    fun schedule(pick: BackupSchedule) {
        val next = Waiting.entries.first { it.schedule == pick }
        if (pick == BackupSchedule.OFF) page.finish { goOn(next) } else withPlace(next)
    }
    fun test(place: BackupTarget) = page.finish {
        val check = tester?.run(place)
        val error = check?.error
        when {
            check == null -> page.toast.show(untestedText)
            // Good and bad results stand on the page.
            error != null && !check.isBad -> page.toast.show(resources.getString(R.string.settings_not_tested, resources.getString(error.whyNotTested(now.wifiOnly))))
        }
    }
    /** What helps against [error] of a backup in [place], or of another job (null). Null = there is nothing to press. */
    fun fixFor(error: BackupError, place: BackupTarget?): Fix? = when (error) {
        BackupError.SIGN_IN_NEEDED -> Fix(R.string.settings_choose_account) { signInAgain() }
        BackupError.FOLDER_LOST -> Fix(R.string.settings_choose_folder) { chooseFolder() }
        BackupError.NO_SPACE ->
            if (place == BackupTarget.GOOGLE_DRIVE) Fix(R.string.settings_delete_old_backups) { ask(BackupSheetKind.COPIES) }
            else Fix(R.string.settings_free_up) { context.openStorage() }
        BackupError.PASSWORD_NEEDED -> Fix(R.string.settings_backup_password) { ask(BackupSheetKind.PASSWORD) }
        BackupError.WRONG_PASSWORD -> Fix(DesignR.string.common_try_again) { ask(BackupSheetKind.RESTORE) }.takeIf { open == null }
        BackupError.BAD_FILE, BackupError.NEWER_FILE ->
            if (jobs.importing) Fix(DesignR.string.common_choose_a_file) { ask(BackupSheetKind.IMPORT) }
            else Fix(DesignR.string.common_choose_a_file) { ask(BackupSheetKind.RESTORE) }.takeIf { open == null }
        BackupError.NOT_DEFAULT_APP -> Fix(DesignR.string.common_set_default_app) { askDefault() }
        BackupError.SMS_ACCESS_OFF -> Fix(DesignR.string.common_open_settings) { context.openPermissions() }
        BackupError.NOT_SET_UP, BackupError.INCOMPLETE -> null
        BackupError.NO_NETWORK, BackupError.STOPPED, BackupError.OTHER -> when {
            place != null -> Fix(DesignR.string.common_try_again) { jobs.backUp(listOf(place)) }
            // Without a place, only signing in to Google needs a network.
            error == BackupError.NO_NETWORK -> Fix(DesignR.string.common_try_again) { signInAgain() }
            else -> null
        }
    }

    val place = now.localFolder?.let { rememberBackupPlace(it) }
    val folder = if (now.localFolder != null) place?.folder else backup.firstFolder

    SettingsPage(stringResource(R.string.settings_backup), back, modifier, page.toast) {
        val job = fileJob
        when {
            job != null -> ProgressPill(stringResource(job.phase), running?.done ?: 0, running?.total ?: 0, onCancel = backup::cancel)
            source == null && (jobs.restoring || running?.restoring == true) ->
                ProgressPill(stringResource(R.string.settings_restoring), running?.done ?: 0, running?.total ?: 0, onCancel = jobs::cancel)
        }
        // A stopped restore has its own card, with "Continue".
        val error = state.jobProblem?.takeUnless { it == BackupError.STOPPED && open != null }
        if (idle && source == null && error != null && error != jobs.seen) AppCard { Problem(stringResource(error.words(null, now.wifiOnly)), fixFor(error, null)) }
        if (idle && source == null && !jobs.restoring) open?.let { StoppedCard(it, onContinue = { writable { jobs.restore() } }, onDrop = { jobs.errorSeen(); page.finish { backup.dropRestore() } }) }

        AppCard {
            LastBackupRow(listOfNotNull(state.lastLocalAt, state.lastDriveAt.takeIf { driveOn }).maxOrNull(), graph.clock, ::time)
            Choice(stringResource(R.string.settings_schedule), BackupSchedule.entries, now.schedule, { stringResource(it.title()) }) { pick -> schedule(pick) }
            val inFolder = now.localFolder != null || backup.firstFolder != null || !driveOn
            Unfold(!hasPassword && inFolder && state.lastLocalAt == null) { OpenFileWarning() }
            BackUpButton(state, jobs, idle, fileJob == null, ::backUp)
        }
        AppCard {
            SectionBand(stringResource(R.string.settings_where))
            LinkRow(
                LineIcons.SaveToPhone.ref, place?.name ?: stringResource(R.string.settings_folder), { chooseFolder() },
                folder ?: stringResource(DesignR.string.common_choose), TileTint.Brown, first = true,
            )
            PlaceProblem(state, BackupTarget.LOCAL_FILE, now.wifiOnly, idle, ::fixFor)
            WaitingRow(state, BackupTarget.LOCAL_FILE, now.schedule, idle)
            if (backup.isDriveSetUp) SwitchRow(TileIcon.ConnectGoogleDrive.ref, stringResource(DesignR.string.common_google_drive), driveOn, { on -> if (on) ask(BackupSheetKind.DRIVE) else change { it.copy(toDrive = false) } })
            Unfold(driveOn) {
                SettingRow(stringResource(R.string.settings_last_backup), leading = { RowTile(LineIcons.Cloud.ref, TileTint.Teal) }, value = time(state.lastDriveAt), divider = true)
                PlaceProblem(state, BackupTarget.GOOGLE_DRIVE, now.wifiOnly, idle, ::fixFor)
                WaitingRow(state, BackupTarget.GOOGLE_DRIVE, now.schedule, idle)
                SwitchRow(LineIcons.Globe.ref, stringResource(R.string.settings_wifi_only), now.wifiOnly, { on -> change { it.copy(wifiOnly = on) } }, TileTint.Blue)
            }
            // Also without a backup to Drive: signed in only to restore, or to delete what is there.
            Unfold(state.driveAccount != null) {
                LinkRow(LineIcons.User.ref, state.driveAccount.orEmpty(), { signIn() }, color = TileTint.Sky)
                LinkRow(LineIcons.List.ref, stringResource(R.string.settings_drive_copies), { ask(BackupSheetKind.COPIES) }, color = TileTint.Teal, enabled = idle && open == null)
                SettingRow(stringResource(R.string.settings_sign_out), leading = { RowTile(LineIcons.Close.ref, TileTint.Grey) }, divider = true, onClick = { page.finish { backup.setDriveAccount(null) } }, arrow = false)
            }
        }
        // With Google Drive on, the backups do not stay on this phone only. The switch above says so.
        if (!driveOn || place?.kind == FolderKind.OTHER_APP) Note(
            when (place?.kind) {
                null, FolderKind.PHONE -> stringResource(R.string.settings_backup_note)
                FolderKind.CARD -> stringResource(R.string.settings_backup_note_card)
                FolderKind.OTHER_APP -> stringResource(R.string.settings_backup_note_app, place.name.orEmpty())
            },
        )
        AppCard {
            LinkRow(
                TileIcon.PrivacyLock.ref, stringResource(R.string.settings_backup_password), { ask(BackupSheetKind.PASSWORD) },
                stringResource(if (hasPassword) R.string.settings_on else DesignR.string.common_off), first = true,
            )
            SwitchRow(LineIcons.Image.ref, stringResource(R.string.settings_pictures), now.includePictures, { on -> change { it.copy(includePictures = on) } }, TileTint.Pink)
            state.usedBytes?.let { SettingRow(stringResource(R.string.settings_space_used), leading = { RowTile(LineIcons.Chart.ref, TileTint.Teal) }, value = spaceUsed(state.keptFiles.values.sum(), Formatter.formatShortFileSize(context, it)), divider = true) }
            val hasDriveCopy = driveOn && state.lastDriveAt != null
            if (tester != null && (state.lastLocalAt != null || hasDriveCopy)) BackupTestRows(
                tester, idle, times, graph.clock.now(), onTest = { if (hasDriveCopy) sheet = BackupSheetKind.TEST else test(BackupTarget.LOCAL_FILE) },
            ) { check ->
                // A lost folder already stands under "Where", with "Choose folder".
                if (state.problemOf(check.target) != BackupError.FOLDER_LOST) Problem(
                    stringResource(R.string.settings_test_bad, times.day(check.madeAt, graph.clock.now())), Fix(R.string.settings_back_up_now) { if (idle) backUp() }, divider = true,
                )
            }
        }
        AppCard {
            LinkRow(TileIcon.RestoreFromDrive.ref, stringResource(DesignR.string.common_restore_a_backup), { ask(BackupSheetKind.RESTORE) }, first = true, enabled = idle && open == null)
            val daysLeft = daysLeftToMove(graph.clock)
            LinkRow(TileIcon.BackupFileImport.ref, stringResource(if (daysLeft == null) R.string.settings_import_after else R.string.settings_import), { ask(BackupSheetKind.IMPORT) }, enabled = idle)
            LinkRow(TileIcon.BackupFileExport.ref, stringResource(R.string.settings_export), { ask(BackupSheetKind.EXPORT) }, enabled = idle)
            if (daysLeft != null) LinkRow(TileIcon.ImportTransactions.ref, stringResource(R.string.settings_moving), openMoving, daysLeft.asDaysLeft())
        }
        AppCard {
            val turn = animateFloatAsState(if (more) 180f else 0f, AppTheme.motion.tween(180), label = "more")
            SettingRow(
                stringResource(R.string.settings_more), Modifier.semantics { if (more) collapse { more = false; true } else expand { more = true; true } },
                leading = { RowTile(LineIcons.List.ref, TileTint.Grey) }, onClick = { more = !more }, arrow = false,
                trailing = { AppIcon(LineIcons.ChevronDown, Modifier.graphicsLayer { rotationZ = turn.value }, size = 17.dp, tint = AppTheme.colors.inkSoft) },
            )
            Unfold(more) {
                Choice(stringResource(R.string.settings_keep_files), (KEEP + now.keepFiles).distinct().sorted(), now.keepFiles, { it.toString() }) { pick -> change { it.copy(keepFiles = pick) } }
            }
        }
    }

    val close = { sheet = null }
    when (sheet) {
        BackupSheetKind.DRIVE -> DriveSheet(hasPassword, state.driveAccount != null, backup, { hasPassword = true }, { withDrive(Waiting.DRIVE_ON) }, close)
        BackupSheetKind.PASSWORD -> PasswordSheet(hasPassword, driveOn, backup, { hasPassword = it }, close)
        BackupSheetKind.RESTORE -> AppSheet(close, title = stringResource(DesignR.string.common_restore_a_backup)) { closer ->
            RestoreSources(
                folder,
                onFile = { pickBackup.launch(BACKUP_TYPES); closer.close { } },
                // On a new phone nobody is signed in yet, and a restore needs no backup to Drive.
                onDrive = if (backup.isDriveSetUp) ({ closer.close { withDrive(Waiting.COPIES) } }) else null,
                driveAt = state.lastDriveAt?.let(::time),
            )
        }
        BackupSheetKind.COPIES -> AppSheet({ jobs.errorSeen(); sheet = null }, title = stringResource(DesignR.string.common_google_drive)) { closer ->
            DriveCopies(backup, page.writes, times, graph.clock.now(), { choose(it.uri); closer.close { } }, { signInAgain(); closer.close { } })
        }
        BackupSheetKind.IMPORT -> AppSheet(close, title = stringResource(R.string.settings_import)) { closer ->
            ImportChoices({ writable { pickImport.launch(IMPORT_TYPES) }; closer.close { } }, { pickSettings.launch(SETTINGS_TYPES); closer.close { } })
        }
        BackupSheetKind.EXPORT -> AppSheet(close, title = stringResource(R.string.settings_export)) { closer ->
            val day = Instant.ofEpochMilli(graph.clock.now()).atZone(ZoneId.of(graph.clock.zone)).toLocalDate()
            ExportChoices(
                { saveXml("messages-$day.xml"); closer.close { } }, { saveCsv("messages-$day.csv"); closer.close { } },
                { saveSettings("messages-settings-$day.json"); closer.close { } },
            )
        }
        BackupSheetKind.TEST -> AppSheet(close, title = stringResource(R.string.settings_test_backup)) { closer ->
            fun pick(place: BackupTarget) { test(place); closer.close { } }
            TestPlaces(folder, if (state.lastLocalAt != null) ({ pick(BackupTarget.LOCAL_FILE) }) else null, { pick(BackupTarget.GOOGLE_DRIVE) })
        }
        null -> Unit
    }
    source?.let { from ->
        // The job can be at its end before the sheet has closed, so "is running" does not say whether it was started.
        var started by remember { mutableStateOf(false) }
        // Without the SMS role nothing was read, and an older restore that stopped can still go on.
        var prepared by remember { mutableStateOf(false) }
        LocalizedSheet(
            onDismiss = {
                source = null
                asked = null
                // Closing the sheet gives the prepared restore up, and its error was in the sheet.
                if (prepared && !started) { jobs.errorSeen(); page.finish { backup.cancel(); backup.dropRestore() } }
            },
            title = stringResource(R.string.settings_restore_ask),
        ) { closer ->
            RestoreBody(from, backup, times, graph.clock.now(), system.isDefaultSmsApp, askDefault, { prepared = true; jobs.preparing() }, withLook, wifiOnly = now.wifiOnly) { withSettings ->
                started = true
                asked = null
                jobs.restore(withSettings)
                closer.close { }
            }
        }
    }
    if (source == null) jobs.restored?.let { counts ->
        AppSheet(jobs::resultSeen, title = stringResource(DesignR.string.common_done)) { closer ->
            // A restore leaves the schedule as it is on this phone, so on a new phone it is off.
            val offer = jobs.fromBackup && now.schedule == BackupSchedule.OFF
            ImportSummary(counts, if (offer) ({ closer.close { }; withPlace(Waiting.DAILY_TOLD) }) else null)
        }
    }
}

/** How far a stopped backup is. The next night goes on with it, also when the schedule is weekly; so does "Back up now". */
@Composable
private fun WaitingRow(state: BackupState, target: BackupTarget, schedule: BackupSchedule, idle: Boolean) {
    val waiting = state.waiting.find { it.target == target }
    // Stays for the moment in which the row folds away.
    var last by remember { mutableStateOf(waiting) }
    if (waiting != null) last = waiting
    Unfold(idle && waiting != null) {
        val percent = last?.percent ?: return@Unfold
        val goesOn = schedule != BackupSchedule.OFF && state.errors[target].let { it == null || it.passesByItself }
        SettingRow(
            stringResource(if (goesOn) R.string.settings_continues_tonight else R.string.settings_stopped_at, percent),
            leading = { RowTile(LineIcons.Cloud.ref.takeIf { target == BackupTarget.GOOGLE_DRIVE } ?: LineIcons.File.ref, TileTint.Gold) }, divider = true,
        )
    }
}

/** The next run can succeed without the user. */
private val BackupError.passesByItself get() = this == BackupError.STOPPED || this == BackupError.NO_NETWORK

/** What the card of [target] says. A stopped backup that waits for its next run has its own row, which says it better. */
internal fun BackupState.problemOf(target: BackupTarget): BackupError? =
    errors[target]?.takeUnless { it.passesByItself && waiting.any { half -> half.target == target } }

/** The failure of a restore, an import, an export or a sign-in. Those of the backups stand in the card "Where". */
internal val BackupState.jobProblem: BackupError? get() = jobError ?: error?.takeUnless { it in errors.values }

@Composable
private fun PlaceProblem(state: BackupState, target: BackupTarget, wifiOnly: Boolean, idle: Boolean, fixFor: (BackupError, BackupTarget?) -> Fix?) {
    val error = state.problemOf(target)
    // Stays for the moment in which it folds away.
    var last by remember { mutableStateOf(error) }
    if (error != null) last = error
    Unfold(idle && error != null) { last?.let { Problem(stringResource(it.words(target, wifiOnly)), fixFor(it, target), divider = true) } }
}

@Composable
private fun rememberSave(type: String, save: (uri: String) -> Unit): (name: String) -> Unit {
    val launcher = rememberLauncherForActivityResult(CreateDocument(type)) { uri -> if (uri != null) save(uri.toString()) }
    return launcher::launch
}

/** The newest backup of all places. When one has just been made, its old time turns into "Just now" for a minute. */
@Composable
private fun LastBackupRow(at: Long?, clock: AppClock, time: (Long?) -> String) {
    var fresh by remember { mutableStateOf(false) }
    LaunchedEffect(at) {
        val left = 60_000 - (clock.now() - (at ?: 0))
        fresh = left in 1..60_000
        if (fresh) { delay(left); fresh = false }
    }
    val value = if (fresh) stringResource(R.string.settings_just_now) else time(at)
    val title = stringResource(R.string.settings_last_backup)
    if (AppTheme.bigText) SettingRow(title, leading = { RowTile(TileIcon.BackupRestore.ref) }, value = value)
    else SettingRow(title, leading = { RowTile(TileIcon.BackupRestore.ref) }, trailing = { SwapText(value, style = AppTheme.type.value, color = AppTheme.colors.inkSoft) })
}

@Composable
private fun BackUpButton(state: BackupState, jobs: BackupJobs, idle: Boolean, own: Boolean, onStart: () -> Unit) {
    val running = state.running?.takeIf { own && !it.restoring }
    val phase = when {
        running != null -> JobPhase.RUNNING
        jobs.saving -> JobPhase.STARTING
        jobs.saved -> JobPhase.DONE
        else -> JobPhase.READY
    }
    JobButton(
        stringResource(R.string.settings_back_up_now), stringResource(R.string.settings_backing_up), stringResource(R.string.settings_backed_up),
        phase, running?.done ?: 0, running?.total ?: 0, idle, onStart, jobs::cancel, Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 14.dp),
    )
}

/** Shared by the backup page and the missing-folder repair. Both callers check the owner before launch. */
@Composable
internal fun rememberBackupFolder(graph: AppGraph, page: PageState, onChosen: suspend () -> Unit = {}): () -> Unit {
    val context = LocalContext.current
    val folder = rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.keepAccess(uri)
            page.finish {
                graph.settings.update { it.copy(backup = it.backup.copy(localFolder = uri.toString())) }
                graph.backup.checkFolder()
                onChosen()
            }
        }
    }
    return { folder.launch(null) }
}

/** Keeps the right to the folder after a restart, for the scheduled backups. */
private fun Context.keepAccess(uri: Uri) {
    runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
}

/** [place] = the backup that failed; null = another job. */
@StringRes
internal fun BackupError.words(place: BackupTarget? = null, wifiOnly: Boolean = false): Int = when (this) {
    BackupError.NO_NETWORK -> if (wifiOnly && place == BackupTarget.GOOGLE_DRIVE) DesignR.string.common_no_wifi_connection else DesignR.string.common_no_internet_connection
    BackupError.SIGN_IN_NEEDED -> DesignR.string.common_sign_in_to_drive_again
    BackupError.NOT_SET_UP -> R.string.settings_error_not_set_up
    BackupError.NO_SPACE -> if (place == null) R.string.settings_error_phone_space else R.string.settings_error_space
    BackupError.FOLDER_LOST -> R.string.settings_error_folder
    BackupError.PASSWORD_NEEDED -> R.string.settings_error_password_needed
    BackupError.WRONG_PASSWORD -> R.string.settings_error_password
    BackupError.BAD_FILE -> R.string.settings_error_file
    BackupError.NEWER_FILE -> R.string.settings_error_newer
    BackupError.NOT_DEFAULT_APP -> DesignR.string.common_not_default_app
    BackupError.SMS_ACCESS_OFF -> DesignR.string.common_sms_access_is_off
    BackupError.STOPPED -> R.string.settings_error_stopped
    BackupError.INCOMPLETE -> R.string.settings_error_incomplete
    BackupError.OTHER -> if (place == null) R.string.settings_error_other else R.string.settings_error_backup
}

@StringRes
private fun BackupError.whyNotTested(wifiOnly: Boolean): Int = when (this) {
    // The file has a password whose key this phone no longer has.
    BackupError.PASSWORD_NEEDED -> DesignR.string.common_backup_has_password
    // The copy is loaded to the phone, so the room is missing there.
    BackupError.NO_SPACE -> R.string.settings_error_phone_space
    else -> words(BackupTarget.GOOGLE_DRIVE, wifiOnly)
}

/** "3 backups, 48 MB". Without a number only the size. */
@Composable
private fun spaceUsed(files: Int, size: String): String = if (files == 0) size else pluralStringResource(R.plurals.settings_backups_kept, files, files, size)

/** Before the first file without a password. After it the page says it only when the user removes a password. */
@Composable
private fun OpenFileWarning() {
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        AppIcon(LineIcons.Alert, size = 18.dp, tint = AppTheme.colors.warn)
        AppText(stringResource(R.string.settings_open_file_warning), Modifier.weight(1f), AppTheme.type.value, AppTheme.colors.inkSoft)
    }
}

internal class Fix(@param:StringRes val name: Int, val run: () -> Unit)

/** One sentence in a card and the button that helps. */
@Composable
private fun Problem(text: String, fix: Fix?, divider: Boolean = false) {
    Column(Modifier.rowDivider(divider, 58.dp).padding(14.dp).semantics { liveRegion = LiveRegionMode.Assertive }, Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RowTile(LineIcons.Alert.ref, TileTint.Red)
            AppText(text, Modifier.weight(1f), AppTheme.type.bodyStrong)
        }
        if (fix != null) AppButton(stringResource(fix.name), fix.run, Modifier.fillMaxWidth(), ButtonKind.Soft)
    }
}

@Composable
private fun StoppedCard(soFar: ImportResult, onContinue: () -> Unit, onDrop: () -> Unit) {
    AppCard {
        val done = count(soFar.added + soFar.alreadyThere)
        SettingRow(
            stringResource(R.string.settings_restore_stopped), leading = { RowTile(TileIcon.BackupRestore.ref) },
            value = if (soFar.total > 0) stringResource(R.string.settings_restored_of, done, count(soFar.total)) else stringResource(R.string.settings_restored_so_far, done),
        )
        FlowRow(
            Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            maxItemsInEachRow = if (AppTheme.bigText) 1 else 2,
        ) {
            AppButton(stringResource(R.string.settings_give_up), onDrop, Modifier.weight(1f), ButtonKind.Quiet)
            AppButton(stringResource(R.string.settings_continue), onContinue, Modifier.weight(1f))
        }
    }
}
