package com.dhananjaytech.messages.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.AppTextField
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.ReorderGrip
import com.dhananjaytech.messages.design.component.ReorderList
import com.dhananjaytech.messages.design.component.SectionBand
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.WhenSheet
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.text.Times
import com.dhananjaytech.messages.design.text.rememberTimes
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.settings.SendSettings
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

private val DELAYS = listOf(0, 3, 5, 10)

@Composable
internal fun SendingPage(graph: AppGraph, back: () -> Unit, modifier: Modifier = Modifier, extra: PaddingValues = PaddingValues()) {
    val page = rememberPageState(graph)
    val settings = graph.settingsNow()
    val now = settings.sending
    val scheduled by remember(graph) { graph.scheduledWithNames() }.collectAsStateWithLifecycle(emptyList())
    val times = rememberTimes(graph.clock, settings.language.use24Hour)
    var signature by remember { mutableStateOf(false) }
    var reply by remember { mutableStateOf<String?>(null) } // "" = a new one
    var open by remember { mutableStateOf<MessageId?>(null) }
    fun change(edit: (SendSettings) -> SendSettings) = page.change { it.copy(sending = edit(it.sending)) }

    SettingsPage(stringResource(R.string.settings_sending), back, modifier, page.toast, extra) {
        if (scheduled.isNotEmpty()) AppCard {
            SectionBand(stringResource(R.string.settings_scheduled))
            scheduled.forEachIndexed { i, (message, name) ->
                val time = message.sendAt?.let { times.nearTime(it, graph.clock.now()) }
                TextRow(LineIcons.Clock.ref, TileTint.Violet, name, listOfNotNull(time, message.body.ifEmpty { null }).joinToString(" · "), i > 0) { open = message.id }
            }
        }
        ChoiceCard(
            stringResource(R.string.settings_delay), (DELAYS + now.delaySeconds).distinct().sorted(), now.delaySeconds,
            { if (it == 0) stringResource(DesignR.string.common_off) else pluralStringResource(R.plurals.settings_seconds, it, it) }, { pick -> change { it.copy(delaySeconds = pick) } },
        )
        AppCard {
            val written = now.signature.ifEmpty { stringResource(R.string.settings_none) }
            if (AppTheme.bigText) TextRow(LineIcons.Pencil.ref, TileTint.Brown, stringResource(R.string.settings_signature), written, divider = false) { signature = true }
            else LinkRow(LineIcons.Pencil.ref, stringResource(R.string.settings_signature), { signature = true }, written, TileTint.Brown, first = true)
            SwitchRow(LineIcons.Send.ref, stringResource(DesignR.string.common_enter_key_sends), settings.screens.chat.enterSends, { on -> page.change { it.copy(screens = it.screens.copy(chat = it.screens.chat.copy(enterSends = on))) } }, TileTint.Teal)
            SwitchRow(LineIcons.Check.ref, stringResource(R.string.settings_delivery), now.deliveryReports, { on -> change { it.copy(deliveryReports = on) } }, TileTint.Green)
            SwitchRow(LineIcons.Users.ref, stringResource(R.string.settings_group_mms), now.groupAsMms, { on -> change { it.copy(groupAsMms = on) } }, TileTint.Sky)
            SwitchRow(LineIcons.Image.ref, stringResource(R.string.settings_mms_download), now.autoDownloadMms, { on -> change { it.copy(autoDownloadMms = on) } }, TileTint.Pink)
            Unfold(now.autoDownloadMms) {
                SwitchRow(LineIcons.Plane.ref, stringResource(R.string.settings_mms_roaming), now.autoDownloadWhenRoaming, { on -> change { it.copy(autoDownloadWhenRoaming = on) } }, TileTint.Orange)
            }
        }
        AppCard {
            val add = stringResource(R.string.settings_quick_add)
            SettingRow(
                stringResource(R.string.settings_quick_replies), Modifier.semantics { onClick(add) { reply = ""; true } }, leading = { RowTile(LineIcons.Reply.ref, TileTint.Teal) },
                onClick = { reply = "" }, arrow = false, trailing = { AppIcon(LineIcons.Plus, size = 20.dp, tint = AppTheme.colors.inkSoft) },
            )
            ReorderList(now.quickReplies, key = { it }, onMove = { next -> change { it.copy(quickReplies = next) } }) { text, handle, _ ->
                SettingRow(text, onClick = { reply = text }, arrow = false, divider = true, trailing = { ReorderGrip(handle) })
            }
        }
    }

    if (signature) TextSheet(stringResource(R.string.settings_signature), now.signature, null, { signature = false }, { text -> change { it.copy(signature = text) } }, mayBeEmpty = true)
    reply?.let { old ->
        TextSheet(
            stringResource(R.string.settings_quick_reply), old, now.quickReplies - old, { reply = null },
            { text -> change { s -> s.copy(quickReplies = if (old.isEmpty()) s.quickReplies + text else s.quickReplies.map { if (it == old) text else it }) } },
            onDelete = if (old.isEmpty()) null else ({ change { it.copy(quickReplies = it.quickReplies - old) } }),
        )
    }
    scheduled.firstOrNull { it.first.id == open }?.let { (message, name) ->
        ScheduledSheet(
            message, name, graph.clock::now, ZoneId.of(graph.clock.zone), settings.language.use24Hour, times, { open = null },
            onMove = { at -> page.finish { graph.composer.reschedule(message.id, at) } },
            onCancel = { page.finish { graph.composer.cancel(message.id) } },
        )
    }
}

/** Each waiting message with the name of its chat, as in the inbox: the same words can wait for two people. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun AppGraph.scheduledWithNames(): Flow<List<Pair<Message, String>>> = composer.scheduled().flatMapLatest { list ->
    if (list.isEmpty()) flowOf(emptyList())
    else combine(list.map { conversations.conversation(it.conversationId) }) { chats -> list.mapIndexed { i, message -> message to (chats[i]?.title ?: message.address) } }
}

/** One text to write. [taken] texts are refused, because a list may hold each only once. */
@Composable
private fun TextSheet(
    title: String, start: String, taken: List<String>?, onDismiss: () -> Unit, onSave: (String) -> Unit, mayBeEmpty: Boolean = false, onDelete: (() -> Unit)? = null,
) {
    AppSheet(onDismiss, title = title) { closer ->
        var text by remember { mutableStateOf(start) }
        val value = text.trim()
        val ready = (mayBeEmpty || value.isNotEmpty()) && taken?.contains(value) != true
        fun save() { onSave(value); closer.close { } }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AppTextField(
                text, { text = it.take(300) }, title, singleLine = false,
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), actions = KeyboardActions(onDone = { if (ready) save() }),
            )
            AppButton(stringResource(DesignR.string.common_save), ::save, Modifier.fillMaxWidth(), enabled = ready)
            if (onDelete != null) AppButton(stringResource(DesignR.string.common_delete), { onDelete(); closer.close { } }, Modifier.fillMaxWidth(), ButtonKind.Quiet)
        }
    }
}

@Composable
private fun ScheduledSheet(
    message: Message, name: String, now: () -> Long, zone: ZoneId, use24Hour: Boolean?, times: Times, onDismiss: () -> Unit, onMove: (Long) -> Unit, onCancel: () -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    AppSheet(onDismiss, title = name) { closer ->
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            message.sendAt?.let { AppText(times.nearTime(it, now()), Modifier.padding(horizontal = 4.dp), AppTheme.type.label, AppTheme.colors.inkSoft) }
            if (message.body.isNotEmpty()) AppText(message.body, Modifier.padding(horizontal = 4.dp))
            AppButton(stringResource(R.string.settings_change_time), { picking = true }, Modifier.fillMaxWidth())
            AppButton(stringResource(R.string.settings_cancel_send), { onCancel(); closer.close { } }, Modifier.fillMaxWidth(), ButtonKind.Quiet)
        }
        if (picking) WhenSheet(stringResource(R.string.settings_change_time), message.sendAt ?: now(), now, { it }, onMove, { picking = false }, zone, use24Hour)
    }
}
