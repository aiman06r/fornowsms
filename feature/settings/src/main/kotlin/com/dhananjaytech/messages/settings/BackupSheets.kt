package com.dhananjaytech.messages.settings

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.AppTextField
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ToggleRow
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.design.phone.SafeWrites
import com.dhananjaytech.messages.design.text.Times
import com.dhananjaytech.messages.design.phone.NoScreenLock
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.BackupError
import com.dhananjaytech.messages.model.BackupRepository
import com.dhananjaytech.messages.model.DriveCopy
import com.dhananjaytech.messages.model.ImportResult
import com.dhananjaytech.messages.model.PasswordResult
import com.dhananjaytech.messages.model.RestorePreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MIN_PASSWORD = 8

/** Google Drive gets only encrypted backups, so without a password the password and its recovery key come first. */
@Composable
internal fun DriveSheet(hasPassword: Boolean, signedIn: Boolean, backup: BackupRepository, onPassword: () -> Unit, onTurnOn: () -> Unit, onDismiss: () -> Unit) {
    var recovery by remember { mutableStateOf<String?>(null) }
    val title = if (recovery != null) R.string.settings_recovery_key else if (hasPassword) R.string.settings_drive_ask else R.string.settings_backup_password
    AppSheet(onDismiss, title = stringResource(title)) { closer ->
        val key = recovery
        when {
            key != null -> RecoveryKeyCard(key) { recovery = null }
            hasPassword -> DriveQuestion(signedIn) { onTurnOn(); closer.close { } }
            else -> DrivePassword(backup) { recovery = it; onPassword() }
        }
    }
}

@Composable
internal fun DrivePassword(backup: BackupRepository, onSet: (recoveryKey: String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        AppText(stringResource(R.string.settings_drive_password_why), Modifier.padding(horizontal = 4.dp))
        PasswordForm(false, backup, onSet, {})
    }
}

@Composable
internal fun DriveQuestion(signedIn: Boolean, onTurnOn: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        AppText(stringResource(R.string.settings_drive_what), Modifier.padding(horizontal = 4.dp))
        AppButton(stringResource(if (signedIn) R.string.settings_turn_on else R.string.settings_choose_account), onTurnOn, Modifier.fillMaxWidth(), icon = LineIcons.User.takeUnless { signedIn })
    }
}

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, hint: String, ime: ImeAction = ImeAction.Done, onDone: () -> Unit = {}, error: Boolean = false) {
    var visible by remember { mutableStateOf(false) }
    AppTextField(
        value, onChange, hint, error = error,
        keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ime),
        actions = if (ime == ImeAction.Done) KeyboardActions(onDone = { onDone() }) else KeyboardActions.Default,
        transformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailing = {
            RoundButton(if (visible) LineIcons.EyeOff else LineIcons.Eye, stringResource(if (visible) R.string.settings_hide_password else R.string.settings_show_password), { visible = !visible }, filled = false)
        },
    )
}

/** Turns the password on, changes it or removes it. After a new password it shows the recovery key once. */
@Composable
internal fun PasswordSheet(on: Boolean, toDrive: Boolean, backup: BackupRepository, onChange: (Boolean) -> Unit, onDismiss: () -> Unit) {
    var recovery by remember { mutableStateOf<String?>(null) }
    AppSheet(onDismiss, title = stringResource(if (recovery == null) R.string.settings_backup_password else R.string.settings_recovery_key)) { closer ->
        when (val key = recovery) {
            null -> PasswordForm(on, backup, { recovery = it; onChange(true) }, { onChange(false); closer.close { } }, toDrive)
            else -> RecoveryKeyCard(key) { closer.close { } }
        }
    }
}

@Composable
internal fun PasswordForm(on: Boolean, backup: BackupRepository, onSet: (recoveryKey: String) -> Unit, onRemoved: () -> Unit, toDrive: Boolean = false) {
    val scope = rememberCoroutineScope()
    val writes = remember(scope) { SafeWrites(scope) }
    var removing by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<PasswordResult?>(null) }
    val context = LocalContext.current
    val ready = text.isNotEmpty() && again.isNotEmpty() && !busy
    /** A full phone cannot store the password, or that there is none any more. */
    fun work(block: suspend () -> Unit) {
        busy = true
        writes.write(tell = false, onFull = { problem = PasswordResult.NotSaved; busy = false }) { block(); busy = false }
    }
    // Making the keys takes about a second. The form stays until the key is there.
    fun save() = work {
        when (val result = backup.setPassword(text, again)) {
            is PasswordResult.Saved -> onSet(result.recoveryKey)
            else -> problem = result
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PasswordField(text, { text = it; problem = null }, stringResource(if (on) R.string.settings_new_password else R.string.settings_password), ImeAction.Next, error = problem == PasswordResult.TooShort)
        PasswordField(again, { again = it; problem = null }, stringResource(R.string.settings_password_again), ImeAction.Done, { if (ready) save() }, error = problem == PasswordResult.NotTheSame)
        AppText(
            when (problem) {
                PasswordResult.NotTheSame -> stringResource(R.string.settings_password_differs)
                PasswordResult.NotSaved -> stringResource(DesignR.string.design_phone_full)
                else -> pluralStringResource(R.plurals.settings_password_short, MIN_PASSWORD, MIN_PASSWORD)
            },
            Modifier.padding(horizontal = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }, AppTheme.type.value, if (problem == null) AppTheme.colors.inkSoft else AppTheme.colors.error,
        )
        if (problem == PasswordResult.NotSaved) AppButton(stringResource(R.string.settings_free_up), { context.openStorage() }, Modifier.fillMaxWidth(), ButtonKind.Soft)
        AppButton(stringResource(if (on) DesignR.string.common_save else R.string.settings_turn_on), ::save, Modifier.fillMaxWidth(), enabled = ready)
        if (on) AppButton(stringResource(R.string.settings_password_remove), { removing = true }, Modifier.fillMaxWidth(), ButtonKind.Quiet, enabled = !busy)
    }
    if (removing) AppDialog(
        stringResource(R.string.settings_password_remove_ask), { removing = false }, stringResource(R.string.settings_remove),
        { removing = false; work { backup.removePassword(); onRemoved() } },
        text = listOfNotNull(R.string.settings_password_remove_drive.takeIf { toDrive }, R.string.settings_password_remove_what).map { stringResource(it) }.joinToString(" "),
        cancel = stringResource(DesignR.string.common_cancel), danger = true,
    )
}

/** Shown once, so the way out opens only after the key was copied or saved. */
@Composable
internal fun RecoveryKeyCard(key: String, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    var filed by remember { mutableStateOf<Boolean?>(null) }
    val file = rememberLauncherForActivityResult(CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch { filed = context.writeText(uri, key) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppText(stringResource(R.string.settings_recovery_why), Modifier.padding(horizontal = 4.dp))
        AppCard {
            // Two groups of four in a line, so it is easy to copy by hand.
            SelectionContainer {
                AppText(
                    key.split('-').chunked(2).joinToString("\n") { it.joinToString(" – ") },
                    Modifier.fillMaxWidth().padding(vertical = 18.dp), AppTheme.type.figureSmall, align = TextAlign.Center,
                )
            }
        }
        val copy = @Composable { place: Modifier ->
            AppButton(stringResource(if (copied) DesignR.string.common_copied else DesignR.string.common_copy), { context.copySecret(key); copied = true }, place, ButtonKind.Soft, if (copied) LineIcons.Check else LineIcons.Copy)
        }
        val save = @Composable { place: Modifier ->
            val done = filed == true
            AppButton(stringResource(if (done) R.string.settings_exported else R.string.settings_save_file), { file.launch("messages-recovery-key.txt") }, place, ButtonKind.Soft, if (done) LineIcons.Check else LineIcons.SaveToPhone)
        }
        if (AppTheme.bigText) { copy(Modifier.fillMaxWidth()); save(Modifier.fillMaxWidth()) }
        else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { copy(Modifier.weight(1f)); save(Modifier.weight(1f)) }
        if (filed == false) AppText(stringResource(R.string.settings_not_saved), Modifier.padding(horizontal = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = AppTheme.colors.error)
        AppButton(stringResource(R.string.settings_recovery_saved), onDone, Modifier.fillMaxWidth(), enabled = copied || filed == true)
    }
}

/** False = the file could not be written. */
private suspend fun Context.writeText(uri: Uri, text: String): Boolean = withContext(Dispatchers.IO) {
    runCatching { contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) } }.isSuccess
}

/** Copies without showing the text in the phone's clipboard preview. */
private fun Context.copySecret(text: String) {
    val clip = ClipData.newPlainText("", text)
    val sensitive = if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE"
    clip.description.extras = PersistableBundle().apply { putBoolean(sensitive, true) }
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}

@Composable
internal fun RestoreSources(folder: String?, onFile: () -> Unit, onDrive: (() -> Unit)?, driveAt: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppCard {
            LinkRow(TileIcon.BackupRestore.ref, stringResource(R.string.settings_file_on_phone), onFile, first = true)
            if (onDrive != null) LinkRow(TileIcon.ConnectGoogleDrive.ref, stringResource(DesignR.string.common_google_drive), onDrive, driveAt)
        }
        // The app may not know about files of an earlier installation, so it never says that there are none.
        if (!folder.isNullOrEmpty()) Note(stringResource(R.string.settings_restore_where, folder.replace("/", " > ")))
        Note(stringResource(R.string.settings_not_doubled))
    }
}

@Composable
internal fun ImportChoices(onMessages: () -> Unit, onSettings: () -> Unit) {
    AppCard {
        LinkRow(LineIcons.Message.ref, stringResource(R.string.settings_import_messages), onMessages, color = TileTint.Sky, first = true)
        LinkRow(LineIcons.Gear.ref, stringResource(R.string.settings_settings_file), onSettings)
    }
}

@Composable
internal fun ExportChoices(onXml: () -> Unit, onCsv: () -> Unit, onSettings: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppCard {
            LinkRow(LineIcons.Message.ref, stringResource(R.string.settings_export_xml), onXml, color = TileTint.Sky, first = true)
            LinkRow(LineIcons.Message.ref, stringResource(R.string.settings_export_csv), onCsv, color = TileTint.Teal)
            LinkRow(LineIcons.Gear.ref, stringResource(R.string.settings_settings_file), onSettings)
        }
        Note(stringResource(R.string.settings_export_open))
    }
}

/** Reads the backup, asks for its password when it has one, and shows what is in it. [onPrepare] comes just before the reading: from then on an older restore is gone. Nothing is read without the SMS role, and nothing is written before the tap. */
@Composable
internal fun RestoreBody(
    uri: String, backup: BackupRepository, times: Times, now: Long,
    isDefault: Boolean, askDefault: () -> Unit, onPrepare: () -> Unit = {}, choice: MutableState<Boolean> = remember { mutableStateOf(true) },
    wifiOnly: Boolean = false, onRestore: (withSettings: Boolean) -> Unit,
) {
    var secret by remember { mutableStateOf<String?>(null) }
    var typed by remember { mutableStateOf("") }
    var reading by remember { mutableStateOf(true) }
    var preview by remember { mutableStateOf<RestorePreview?>(null) }
    var error by remember { mutableStateOf<BackupError?>(null) }
    var withSettings by choice
    val progress by backup.state.collectAsStateWithLifecycle()
    var round by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    // Back from Android's settings, where the access may be on now.
    LifecycleResumeEffect(Unit) {
        if (error == BackupError.SMS_ACCESS_OFF) round++
        onPauseOrDispose { }
    }
    LaunchedEffect(uri, secret, isDefault, round) {
        if (!isDefault) return@LaunchedEffect
        reading = true
        onPrepare()
        preview = backup.prepareRestore(uri, secret)
        error = if (preview == null) backup.state.value.error ?: BackupError.OTHER else null
        reading = false
    }
    val locked = error == BackupError.PASSWORD_NEEDED || error == BackupError.WRONG_PASSWORD
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val seen = preview
        when {
            !isDefault -> AppButton(stringResource(DesignR.string.common_set_default_app), askDefault, Modifier.fillMaxWidth())
            reading -> ProgressPill(stringResource(DesignR.string.common_reading_the_file), progress.running?.done ?: 0, progress.running?.total ?: 0)
            locked -> {
                fun unlock() { if (typed.isNotEmpty()) secret = typed }
                AppText(stringResource(if (error == BackupError.WRONG_PASSWORD) R.string.settings_error_password else DesignR.string.common_backup_has_password), Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = if (error == BackupError.WRONG_PASSWORD) AppTheme.colors.error else AppTheme.colors.ink)
                PasswordField(typed, { typed = it }, stringResource(DesignR.string.common_password_or_recovery_key), onDone = ::unlock, error = error == BackupError.WRONG_PASSWORD)
                AppButton(stringResource(DesignR.string.common_unlock_file), ::unlock, Modifier.fillMaxWidth(), enabled = typed.isNotEmpty() && typed != secret)
            }
            seen == null -> {
                AppText(
                    stringResource(
                        if (error == BackupError.NO_NETWORK && wifiOnly && uri.startsWith(DriveCopy.URI_START)) DesignR.string.common_no_wifi_connection
                        else (error ?: BackupError.OTHER).words(),
                    ),
                    Modifier.padding(horizontal = 4.dp, vertical = 8.dp), color = AppTheme.colors.error,
                )
                if (error == BackupError.SMS_ACCESS_OFF) AppButton(stringResource(DesignR.string.common_open_settings), { context.openPermissions() }, Modifier.fillMaxWidth())
            }
            else -> {
                Facts(seen, times, now)
                if (seen.incompletePictures > 0) Note(stringResource(R.string.settings_restore_incomplete))
                AppCard { ToggleRow(stringResource(DesignR.string.common_also_restore_my_look_and_settings), withSettings, { withSettings = it }) }
                if (seen.hasLock && withSettings) NoScreenLock(Modifier.padding(horizontal = 4.dp))
                if (seen.new < seen.messages) Note(stringResource(R.string.settings_not_doubled))
                AppButton(stringResource(DesignR.string.common_restore), { onRestore(withSettings) }, Modifier.fillMaxWidth(), enabled = seen.brings(withSettings))
            }
        }
    }
}

@Composable
private fun Facts(seen: RestorePreview, times: Times, now: Long) {
    val first = seen.firstDate
    val last = seen.lastDate
    val leftOut = stringResource(R.string.settings_not_in_backup)
    val rows = buildList<Pair<Int, String>> {
        add(R.string.settings_fact_made to times.nearTime(seen.createdAt, now))
        if (seen.device.isNotEmpty()) add(R.string.settings_fact_phone to seen.device)
        add(DesignR.string.common_messages to count(seen.messages))
        add(R.string.settings_fact_new to count(seen.new))
        if (seen.picturesLeftOut) add(R.string.settings_pictures to leftOut)
        else if (seen.pictures > 0) add(R.string.settings_pictures to count(seen.pictures))
        if (seen.picturesToAdd > 0) add(R.string.settings_fact_pictures to count(seen.picturesToAdd))
        if (first != null && last != null) add(R.string.settings_fact_dates to "${times.near(first, now)} – ${times.near(last, now)}")
    }
    AppCard { rows.forEachIndexed { i, (name, value) -> SettingRow(stringResource(name), value = value, divider = i > 0) } }
}

/** Indian grouping: 1,25,000. */
internal fun count(n: Int): String = android.icu.text.NumberFormat.getIntegerInstance(java.util.Locale.forLanguageTag("en-IN")).format(n)

@Composable
internal fun ImportSummary(result: ImportResult, onDaily: (() -> Unit)? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Counts(result)
        if (result.incompletePictures > 0) Note(stringResource(R.string.settings_restore_incomplete))
        if (onDaily != null) AppButton(stringResource(R.string.settings_back_up_daily), onDaily, Modifier.fillMaxWidth(), icon = LineIcons.Clock)
    }
}

@Composable
private fun Counts(result: ImportResult) {
    AppCard {
        SettingRow(stringResource(R.string.settings_import_added), leading = { RowTile(LineIcons.Check.ref, TileTint.Green) }, value = count(result.added))
        SettingRow(stringResource(DesignR.string.common_already_here), leading = { RowTile(LineIcons.Message.ref, TileTint.Sky) }, value = count(result.alreadyThere), divider = true)
        if (result.filled > 0) SettingRow(stringResource(R.string.settings_import_pictures), leading = { RowTile(LineIcons.Image.ref, TileTint.Pink) }, value = count(result.filled), divider = true)
        if (result.failed > 0) SettingRow(stringResource(R.string.settings_import_failed), leading = { RowTile(LineIcons.Alert.ref, TileTint.Red) }, value = count(result.failed), divider = true)
    }
}
