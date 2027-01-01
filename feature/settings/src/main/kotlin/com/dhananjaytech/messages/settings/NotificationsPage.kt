package com.dhananjaytech.messages.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.RadioRow
import com.dhananjaytech.messages.design.component.ReorderGrip
import com.dhananjaytech.messages.design.component.ReorderList
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.design.icon.icon
import com.dhananjaytech.messages.design.icon.label
import com.dhananjaytech.messages.design.text.rememberTimes
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CodeBlock
import com.dhananjaytech.messages.model.CodeBlocked
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.model.settings.NotificationButton
import com.dhananjaytech.messages.model.settings.NotificationSettings
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.model.settings.QuietNight
import kotlinx.coroutines.launch
import java.time.LocalTime

internal const val MAX_BUTTONS = 3

@Composable
internal fun NotificationsPage(graph: AppGraph, back: () -> Unit, modifier: Modifier) {
    val page = rememberPageState(graph)
    val settings = graph.settingsNow()
    val now = settings.notifications
    val times = rememberTimes(graph.clock, settings.language.use24Hour)
    val categories by graph.categories.categories.collectAsStateWithLifecycle(emptyList())
    val context = LocalContext.current
    var asking by remember { mutableStateOf<CategoryId?>(null) }
    var buttons by remember { mutableStateOf(false) }
    var wider by remember { mutableStateOf(false) }
    fun change(edit: (NotificationSettings) -> NotificationSettings) = page.change { it.copy(notifications = edit(it.notifications)) }

    SettingsPage(stringResource(R.string.settings_notifications), back, modifier, page.toast) {
        Sample(now)
        AppCard {
            val always = settings.showsCodes()
            SwitchRow(LineIcons.Lock.ref, stringResource(R.string.settings_codes_always), always, { on -> if (on && settings.hidesMessages()) wider = true else page.change { it.alwaysShowCodes(on) } }, TileTint.Green, first = true)
            if (always) codesBlocked(graph).forEach { blocked ->
                LinkRow(LineIcons.Alert.ref, stringResource(blocked.by.title()), { context.openFirst(context.pagesFor(blocked)) }, color = TileTint.Orange)
            }
        }
        ChoiceCard(stringResource(R.string.settings_lock_text), LockScreenText.entries, now.lockScreen, { stringResource(it.title()) }, { pick -> change { it.copy(lockScreen = pick) } })
        AppCard {
            LinkRow(
                LineIcons.Grid.ref, stringResource(R.string.settings_buttons), { buttons = true },
                now.buttons.map { it.label() }.joinToString().ifEmpty { stringResource(R.string.settings_none) }, TileTint.Violet, first = true,
            )
            SwitchRow(TileIcon.NewSmsAlerts.ref, stringResource(R.string.settings_preview), now.preview, { on -> change { it.copy(preview = on) } })
            SwitchRow(LineIcons.Pin.ref, stringResource(R.string.settings_sticky), settings.otp.sticky, { on -> page.change { it.copy(otp = it.otp.copy(sticky = on)) } }, TileTint.Gold)
            SwitchRow(LineIcons.Swipe.ref, stringResource(R.string.settings_vibrate), now.vibrate, { on -> change { it.copy(vibrate = on) } }, TileTint.Teal)
            LinkRow(TileIcon.SystemNotificationSettings.ref, stringResource(R.string.settings_sounds), { context.openFirst(context.pagesFor(com.dhananjaytech.messages.model.HealthFix.NOTIFICATION_SETTINGS)) })
        }
        val night = stringResource(R.string.settings_quiet_hours, times.shortTime(LocalTime.of(QuietNight.FROM_HOUR, 0)), times.shortTime(LocalTime.of(QuietNight.UNTIL_HOUR, 0)))
        ChoiceCard(stringResource(R.string.settings_quiet), listOf(false, true), now.quietAtNight, { if (it) night else stringResource(DesignR.string.common_off) }, { on -> change { it.copy(quietAtNight = on) } })
        if (now.quietAtNight) Note(stringResource(R.string.settings_quiet_note))
        val listed = categories.filter { it.holdsMessages }
        if (listed.isNotEmpty()) AppCard {
            listed.forEachIndexed { i, category ->
                LinkRow(category.icon, category.label(), { asking = category.id }, now.modeOf(category.id).label(), androidx.compose.ui.graphics.Color(category.colour), first = i == 0)
            }
        }
    }

    categories.firstOrNull { it.id == asking }?.let { category ->
        ModeSheet(category, now.modeOf(category.id), { mode -> change { it.copy(categories = it.categories + (category.id to mode)) } }) { asking = null }
    }
    if (wider) AppDialog(
        stringResource(R.string.settings_codes_wider), { wider = false }, stringResource(DesignR.string.common_show),
        { wider = false; page.change { it.alwaysShowCodes(true, wider = true) } }, cancel = stringResource(DesignR.string.common_cancel),
    )
    if (buttons) ButtonsSheet(now.buttons, { next -> change { it.copy(buttons = next) } }) { buttons = false }
}

/** Everything here that a code needs to be seen on the lock screen and above other apps. */
internal fun AppSettings.showsCodes() = otp.sticky && notifications.preview && notifications.lockScreen == LockScreenText.ALL && notifications.modeOf(CategoryId.OTP) == NotifyMode.SOUND

/** The words of the other messages are hidden too, and [alwaysShowCodes] would show them. */
internal fun AppSettings.hidesMessages() = !notifications.preview || notifications.lockScreen == LockScreenText.HIDE_ALL

/**
 * Off = as it is at first: a code comes like any other message. What is hidden is chosen below. [wider] = the user agreed that
 * the other messages show their text too. The page may have asked an older version of the settings.
 */
internal fun AppSettings.alwaysShowCodes(on: Boolean, wider: Boolean = false) = if (!on) copy(otp = otp.copy(sticky = false)) else if (hidesMessages() && !wider) this else copy(
    otp = otp.copy(sticky = true),
    notifications = notifications.copy(preview = true, lockScreen = LockScreenText.ALL, categories = notifications.categories + (CategoryId.OTP to NotifyMode.SOUND)),
)

/** Asked again each time the page comes to the front: the user repairs it in Android's settings. */
@Composable
private fun codesBlocked(graph: AppGraph): List<CodeBlocked> {
    var found by remember(graph) { mutableStateOf(emptyList<CodeBlocked>()) }
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(graph) {
        val job = scope.launch { found = graph.system.codesBlocked() }
        onPauseOrDispose { job.cancel() }
    }
    return found
}

private fun CodeBlock.title() = when (this) {
    CodeBlock.NOTIFICATIONS -> R.string.settings_codes_notifications
    CodeBlock.CHANNEL -> R.string.settings_codes_channel
    CodeBlock.LOCK_SCREEN -> R.string.settings_codes_lock
    CodeBlock.BANNERS -> R.string.settings_codes_banners
    CodeBlock.DO_NOT_DISTURB -> R.string.settings_codes_dnd
}

internal fun LockScreenText.title() = when (this) {
    LockScreenText.ALL -> R.string.settings_lock_text_all
    LockScreenText.HIDE_CODES -> R.string.settings_lock_text_codes
    LockScreenText.HIDE_ALL -> R.string.settings_lock_text_none
}

@Composable
private fun ModeSheet(category: Category, mode: NotifyMode, onPick: (NotifyMode) -> Unit, onDismiss: () -> Unit) {
    AppSheet(onDismiss, title = category.label()) { closer ->
        AppCard {
            NotifyMode.entries.forEachIndexed { i, option ->
                RadioRow(
                    option.label(), option == mode, { onPick(option); closer.close { } }, divider = i > 0,
                    leading = {
                        when (option) {
                            NotifyMode.SOUND -> RowTile(LineIcons.Bell.ref, TileTint.Green)
                            NotifyMode.SILENT -> RowTile(LineIcons.Mute.ref, TileTint.Gold)
                            NotifyMode.NONE -> RowTile(LineIcons.Close.ref, TileTint.Grey)
                        }
                    },
                )
            }
        }
    }
}

/** Chosen buttons on top in their order, the rest below. */
@Composable
private fun ButtonsSheet(chosen: List<NotificationButton>, onChange: (List<NotificationButton>) -> Unit, onDismiss: () -> Unit) {
    AppSheet(onDismiss, title = stringResource(R.string.settings_buttons_title)) { ButtonsEditor(chosen, onChange) }
}

@Composable
internal fun ButtonsEditor(chosen: List<NotificationButton>, onChange: (List<NotificationButton>) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (chosen.isNotEmpty()) AppCard {
            ReorderList(chosen, key = { it.name }, onMove = onChange) { item, handle, _ ->
                SettingRow(
                    item.label(), leading = { RowTile(item.icon().ref) },
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RoundButton(LineIcons.Close, stringResource(DesignR.string.common_remove_named, item.label()), { onChange(chosen - item) }, filled = false)
                            ReorderGrip(handle)
                        }
                    },
                )
            }
        }
        val full = chosen.size >= MAX_BUTTONS
        AppCard {
            (NotificationButton.entries - chosen.toSet()).forEachIndexed { i, item ->
                SettingRow(
                    item.label(), leading = { RowTile(item.icon().ref, TileTint.Grey) }, divider = i > 0, enabled = !full, arrow = false,
                    onClick = { onChange(chosen + item) }, trailing = { com.dhananjaytech.messages.design.component.AppIcon(LineIcons.Plus, size = 20.dp, tint = AppTheme.colors.inkSoft) },
                )
            }
        }
    }
}

/** A notification on the lock screen as these settings draw it. The message is invented. */
@Composable
private fun Sample(now: NotificationSettings) {
    val colors = AppTheme.colors
    val type = AppTheme.type
    AppCard(Modifier.semantics(mergeDescendants = true) { }) {
        Row(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(12.dp)) {
            RowTile(LineIcons.Message.ref)
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                AppText(stringResource(DesignR.string.app_name), style = type.meta, color = colors.inkSoft)
                val shown = now.preview && now.lockScreen != LockScreenText.HIDE_ALL
                AppText(stringResource(if (shown) R.string.settings_sample_sender else DesignR.string.common_new_message), style = type.bodyStrong)
                if (shown) {
                    val code = if (now.lockScreen == LockScreenText.HIDE_CODES) "••• •••" else "482 913"
                    AppText(stringResource(R.string.settings_sample_text, code))
                    FlowRow(Modifier.padding(top = 6.dp), Arrangement.spacedBy(18.dp)) {
                        now.buttons.forEach { AppText(it.label(), Modifier.heightIn(min = 24.dp), type.label, colors.onAccentSoft, maxLines = 1) }
                    }
                }
            }
        }
    }
}
