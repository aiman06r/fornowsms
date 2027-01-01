package com.dhananjaytech.messages.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rowDivider
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.design.text.Times
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.BackupCheck
import com.dhananjaytech.messages.model.BackupError
import com.dhananjaytech.messages.model.BackupTarget
import com.dhananjaytech.messages.model.HealthResult
import kotlinx.coroutines.flow.StateFlow

/** Reads a backup back. [last] = the last result; [percent] = how far the test is that runs now, or null; [run] gives null when nothing was tested. */
internal class BackupTester(val last: StateFlow<BackupCheck?>, val percent: StateFlow<Int?>, val run: suspend (BackupTarget) -> BackupCheck?)

/** The file itself is bad. Every other error only says that it could not be tested just now. */
internal val BackupCheck.isBad: Boolean get() = error in setOf(BackupError.BAD_FILE, BackupError.FOLDER_LOST, BackupError.NEWER_FILE, BackupError.OTHER)

/** The row "Test the backup", its progress in the same place, and under it what the last test said. */
@Composable
internal fun BackupTestRows(tester: BackupTester, enabled: Boolean, times: Times, now: Long, onTest: () -> Unit, bad: @Composable (BackupCheck) -> Unit) {
    val percent by tester.percent.collectAsStateWithLifecycle()
    val check by tester.last.collectAsStateWithLifecycle()
    // Stays for the moment in which the row folds away.
    var last by remember { mutableStateOf(check) }
    check?.let { last = it }
    when (val done = percent) {
        null -> LinkRow(LineIcons.ShieldCheck.ref, stringResource(R.string.settings_test_backup), onTest, color = TileTint.Green, enabled = enabled)
        else -> ProgressPill(stringResource(R.string.settings_testing, done), done, 100, Modifier.rowDivider(true, 58.dp).padding(horizontal = 14.dp, vertical = 4.dp), counted = false)
    }
    Unfold(percent == null && check != null) {
        last?.let { if (it.isBad) bad(it) else if (it.error == null) TestedRow(it, times, now) }
    }
}

@Composable
private fun TestedRow(check: BackupCheck, times: Times, now: Long) {
    val day = times.near(times.date(check.checkedAt), times.date(now), inside = true)
    val messages = pluralStringResource(R.plurals.settings_tested_messages, check.messages, count(check.messages))
    val pictures = pluralStringResource(R.plurals.settings_tested_pictures, check.pictures, count(check.pictures))
    Row(
        Modifier.fillMaxWidth().rowDivider(true, 58.dp).padding(horizontal = 14.dp, vertical = 10.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size(TILE), Alignment.Center) { DrawnMark(HealthResult.OK, TileTint.Green, 28.dp) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            AppText(stringResource(if (check.target == BackupTarget.GOOGLE_DRIVE) DesignR.string.common_google_drive else R.string.settings_folder), style = AppTheme.type.bodyMedium)
            AppText(
                if (check.pictures == 0) stringResource(R.string.settings_tested, day, messages) else stringResource(R.string.settings_tested_both, day, messages, pictures),
                style = AppTheme.type.value, color = AppTheme.colors.inkSoft,
            )
        }
    }
}

/** Asks which backup to test, because the one on Google Drive has to be loaded first. */
@Composable
internal fun TestPlaces(folder: String?, onFolder: (() -> Unit)?, onDrive: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppCard {
            if (onFolder != null) LinkRow(LineIcons.SaveToPhone.ref, stringResource(R.string.settings_folder), onFolder, folder, TileTint.Brown, first = true)
            LinkRow(TileIcon.ConnectGoogleDrive.ref, stringResource(DesignR.string.common_google_drive), onDrive, first = onFolder == null)
        }
        Note(stringResource(R.string.settings_test_drive_loads))
    }
}
