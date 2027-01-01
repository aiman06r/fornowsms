package com.dhananjaytech.messages.inbox.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.SegmentedSwitch
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.SolidTile
import com.dhananjaytech.messages.design.component.TextAction
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ToggleRow
import com.dhananjaytech.messages.design.component.WholeWords
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.inbox.InboxModel
import com.dhananjaytech.messages.inbox.InboxNav
import com.dhananjaytech.messages.inbox.R
import com.dhananjaytech.messages.inbox.common.Place
import com.dhananjaytech.messages.inbox.common.PlaceCounts
import com.dhananjaytech.messages.inbox.row.RowUi
import com.dhananjaytech.messages.inbox.row.LocalLocks
import com.dhananjaytech.messages.inbox.row.Locks
import com.dhananjaytech.messages.inbox.text.Words
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.MoneyEntry
import java.time.LocalTime

/** Tiles of tabs, three in a row, or two when the text is large or the screen narrow. */
@Composable
internal fun TabGrid(tabs: List<TabUi>, here: CategoryId?, counts: Boolean, onPick: (TabUi) -> Unit) {
    val columns = if (AppTheme.bigText || LocalConfiguration.current.screenWidthDp < 340) 2 else 3
    val colors = AppTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tabs.chunked(columns).forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                line.forEach { tab ->
                    val on = tab.id == here
                    val spoken = if (counts && tab.unread > 0) tab.name + ", " + pluralStringResource(DesignR.plurals.common_unread_count, tab.unread, tab.unread) else tab.name
                    Box(
                        Modifier.weight(1f).clip(AppTheme.shapes.field).tap(press = 0.96f) { onPick(tab) }.semantics(mergeDescendants = true) { selected = on; contentDescription = spoken }
                            .drawBehind { drawRect(if (on) colors.accentSoft else colors.track) }.heightIn(min = 80.dp).padding(if (AppTheme.bigText) 2.dp else 8.dp, 8.dp),
                        Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            IconTile(tab.icon, color = tab.color)
                            WholeWords(tab.name, AppTheme.type.buttonSmall.copy(textAlign = TextAlign.Center), { if (on) colors.onAccentSoft else colors.ink }, maxLines = 2)
                        }
                        if (counts && tab.unread > 0) com.dhananjaytech.messages.design.component.UnreadBadge(tab.unread, Modifier.align(Alignment.TopEnd))
                    }
                }
                repeat(columns - line.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * Where should these chats go? With one company the choice can be kept as a rule; it is never kept unasked. When the row is a
 * [payment], the same sheet also changes what the money was for: that is the category of the payment, not the place of the chat.
 */
@Composable
internal fun MoveSheet(
    rows: List<RowUi>, count: Int, tabs: List<TabUi>, onMove: (TabUi, Boolean) -> Unit,
    payment: MoneyEntry? = null, onSpend: (MoneyEntry, String, always: Boolean) -> Unit = { _, _, _ -> }, onDismiss: () -> Unit,
) {
    val one = rows.singleOrNull()?.takeIf { count == 1 }
    var always by rememberSaveable { mutableStateOf(false) }
    var part by rememberSaveable { mutableIntStateOf(0) }
    val spends = payment != null && part == 1
    val title = when {
        spends -> stringResource(DesignR.string.common_category)
        one != null -> stringResource(R.string.inbox_move_one, one.title)
        else -> pluralStringResource(R.plurals.inbox_move_many, count, count)
    }
    AppSheet(onDismiss, title = title) { closer ->
        if (payment != null) SegmentedSwitch(
            listOf(stringResource(DesignR.string.common_move), stringResource(DesignR.string.common_category)), part, { part = it; always = false }, Modifier.padding(bottom = 12.dp),
        )
        // The one chat of a person stays where it is put. Of a company the switch means the messages that come to this tab.
        val rule = if (spends) payment.counterparty?.takeIf { it.isNotBlank() && payment.teaches }
        else one?.takeIf { it.split }?.let { row -> listOfNotNull(row.title, tabs.firstOrNull { it.id == row.category }?.name).joinToString(" · ") }
        if (rule != null) AppCard(Modifier.padding(bottom = 12.dp)) { ToggleRow(stringResource(DesignR.string.common_always_for, rule), always, { always = it }) }
        val keep = always && rule != null
        if (spends) {
            val now = CategoryIcon.of(payment.spendCategory)
            TabGrid(CategoryIcon.entries.map { TabUi(CategoryId(it.key), stringResource(it.label), it.ref, Color.Unspecified) }, CategoryId(now.key), counts = false) { tab ->
                if (tab.id.value != now.key || keep) onSpend(payment, tab.id.value, keep)
                closer.close { }
            }
        } else {
            TabGrid(tabs.filter { it.id != CategoryId.ALL }, one?.category, counts = false) { tab ->
                if (tab.id != one?.category || keep) onMove(tab, keep)
                closer.close { }
            }
            // Without this line a code from a sender in Spam looks like a mistake.
            if (keep && tabs.any { it.id == CategoryId.SPAM }) {
                AppText(stringResource(R.string.inbox_spam_keeps), Modifier.fillMaxWidth().padding(top = 12.dp), AppTheme.type.meta, AppTheme.colors.inkSoft, align = TextAlign.Center)
            }
        }
    }
}

/** Every tab at once, the places that are not tabs, the size of the rows, and the way to change the tabs. */
@Composable
internal fun TabsSheet(
    tabs: List<TabUi>, here: CategoryId?, places: PlaceCounts, nav: InboxNav, oneLine: Boolean, onLine: (Boolean) -> Unit, onOpen: (TabUi) -> Unit, onDismiss: () -> Unit,
) {
    AppSheet(onDismiss, title = stringResource(R.string.inbox_all_tabs)) { closer ->
        TabGrid(tabs, here, counts = true) { tab -> onOpen(tab); closer.close { } }
        AppCard(Modifier.padding(top = 12.dp)) {
            Row(Modifier.padding(6.dp)) {
                Place(LineIcons.Star, stringResource(DesignR.string.common_starred_list), places.starred) { closer.act(nav.openStarred) }
                Place(LineIcons.Archive, stringResource(DesignR.string.common_archive_place), places.archive) { closer.act(nav.openArchive) }
                Place(LineIcons.Trash, stringResource(DesignR.string.common_bin), places.bin) { closer.act(nav.openBin) }
            }
            ToggleRow(stringResource(R.string.inbox_one_line_list), oneLine, onLine, divider = true)
        }
        AppButton(stringResource(R.string.inbox_edit_tabs), { closer.act(nav.openTabs) }, Modifier.fillMaxWidth().padding(top = 14.dp), ButtonKind.Quiet, LineIcons.Pencil)
    }
}

/** What the bar has no room for, for all picked chats at once. */
@Composable
internal fun MoreSheet(count: Int, pinned: Boolean, muted: Boolean, onAct: (ConversationAction) -> Unit, onDismiss: () -> Unit) {
    AppSheet(onDismiss, title = pluralStringResource(R.plurals.inbox_selected, count, count)) { closer ->
        @Composable
        fun Line(label: Int, icon: ImageVector, color: Color, action: ConversationAction, divider: Boolean = true) =
            SettingRow(stringResource(label), leading = { SolidTile(icon.ref, color = color) }, divider = divider, arrow = false, onClick = { onAct(action); closer.close { } })
        AppCard {
            if (pinned) Line(DesignR.string.common_unpin, LineIcons.PinFilled, TileTint.Brown, ConversationAction.UNPIN, divider = false)
            else Line(DesignR.string.common_pin, LineIcons.Pin, TileTint.Brown, ConversationAction.PIN, divider = false)
            if (muted) Line(DesignR.string.common_unmute, LineIcons.Bell, TileTint.Pink, ConversationAction.UNMUTE)
            else Line(DesignR.string.common_mute, LineIcons.Mute, TileTint.Grey, ConversationAction.MUTE)
            Line(DesignR.string.common_block, LineIcons.ShieldAlert, TileTint.Wine, ConversationAction.BLOCK)
            Line(DesignR.string.common_put_in_spam, LineIcons.Alert, TileTint.Wine, ConversationAction.SPAM)
        }
    }
}

/** A long press on a tab. */
@Composable
internal fun TabSheet(tab: TabUi, muted: Boolean, onRead: () -> Unit, onMute: (Boolean) -> Unit, onDismiss: () -> Unit) {
    AppSheet(onDismiss, title = tab.name) { closer ->
        AppCard {
            SettingRow(
                stringResource(DesignR.string.common_mark_all_read), leading = { SolidTile(LineIcons.MailOpen.ref, color = TileTint.DeepBlue) }, enabled = tab.unread > 0, arrow = false,
                onClick = { onRead(); closer.close { } },
            )
            // "All" is not a category, so it has no sound of its own.
            if (tab.id != CategoryId.ALL) SettingRow(
                stringResource(if (muted) DesignR.string.common_unmute else DesignR.string.common_mute), leading = { SolidTile((if (muted) LineIcons.Bell else LineIcons.Mute).ref, color = if (muted) TileTint.Pink else TileTint.Grey) },
                divider = true, arrow = false, onClick = { onMute(!muted); closer.close { } },
            )
        }
    }
}

/** A payment looks like this bill. Only the user knows. */
@Composable
internal fun PaidSheet(card: CardUi, onYes: () -> Unit, onNo: () -> Unit, onDismiss: () -> Unit) {
    AppSheet(onDismiss, title = stringResource(R.string.inbox_is_it_paid, card.title)) { closer ->
        AppButton(stringResource(R.string.inbox_yes_paid), { onYes(); closer.close { } }, Modifier.fillMaxWidth())
        AppButton(stringResource(DesignR.string.common_no), { onNo(); closer.close { } }, Modifier.fillMaxWidth().padding(top = 8.dp), ButtonKind.Quiet)
    }
}

/** A long press on a card of Home. */
@Composable
internal fun SectionSheet(name: String, canMove: Boolean, onHide: () -> Unit, onMove: () -> Unit, onEdit: (() -> Unit)?, onDismiss: () -> Unit) {
    AppSheet(onDismiss, title = name) { closer ->
        AppCard {
            SettingRow(stringResource(R.string.inbox_hide), leading = { SolidTile(LineIcons.EyeOff.ref, color = TileTint.Grey) }, arrow = false, onClick = { onHide(); closer.close { } })
            if (canMove) SettingRow(stringResource(DesignR.string.common_move), leading = { SolidTile(LineIcons.Swap.ref, color = TileTint.Purple) }, divider = true, arrow = false, onClick = { onMove(); closer.close { } })
            if (onEdit != null) SettingRow(stringResource(R.string.inbox_edit_home), leading = { SolidTile(LineIcons.Gear.ref) }, divider = true, onClick = { closer.act(onEdit) })
        }
    }
}

/** Moves a card up and down in place, so the user sees where it lands. */
@Composable
internal fun MoveBar(name: String, onUp: () -> Unit, onDown: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    val up = stringResource(DesignR.string.common_move_up)
    val down = stringResource(DesignR.string.common_move_down)
    Row(
        modifier.padding(horizontal = 12.dp).fillMaxWidth().dropShadow(AppTheme.shapes.pill, Shadow(24.dp, Color.Black.copy(alpha = 0.26f), offset = DpOffset(0.dp, 10.dp)))
            .drawBehind { drawRoundRect(colors.toast, cornerRadius = CornerRadius(size.height / 2)) }.heightIn(min = 60.dp).padding(start = 22.dp, end = 6.dp),
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
    ) {
        AppText(name, Modifier.weight(1f), AppTheme.type.bodyStrong, colors.onToast, maxLines = 1)
        Box(Modifier.size(48.dp).clip(AppTheme.shapes.pill).tap(onClick = onUp).semantics { contentDescription = up }, Alignment.Center) { AppIcon(LineIcons.Up1, tint = colors.onToast) }
        Box(Modifier.size(48.dp).clip(AppTheme.shapes.pill).tap(onClick = onDown).semantics { contentDescription = down }, Alignment.Center) { AppIcon(LineIcons.Dn1, tint = colors.onToast) }
        TextAction(stringResource(DesignR.string.common_done), onDone, color = colors.toastAction)
    }
}

/** Remind me about this chat: three quick times. */
@Composable
internal fun RemindSheet(row: RowUi, now: Long, words: Words, onPick: (Long) -> Unit, onOther: () -> Unit, onDismiss: () -> Unit) {
    val choices = remember(row.id, now) { remindTimes(now, words) }
    AppSheet(onDismiss, title = stringResource(R.string.inbox_remind_about, row.title)) { closer ->
        AppCard {
            choices.forEachIndexed { index, (label, at) ->
                SettingRow(stringResource(label), value = words.time(at), divider = index > 0, arrow = false, onClick = { onPick(at); closer.close { } })
            }
            SettingRow(stringResource(R.string.inbox_other_time), divider = true, onClick = { closer.act(onOther) })
        }
    }
}

/** In an hour; this evening while it is still ahead; tomorrow morning. */
internal fun remindTimes(now: Long, words: Words): List<Pair<Int, Long>> {
    val today = words.date(now)
    fun at(days: Long, hour: Int) = today.plusDays(days).atTime(LocalTime.of(hour, 0)).atZone(words.zone).toInstant().toEpochMilli()
    val evening = at(0, 18)
    return listOfNotNull(
        R.string.inbox_in_an_hour to now + 3_600_000,
        (R.string.inbox_this_evening to evening).takeIf { evening > now + 3_600_000 },
        R.string.inbox_tomorrow_morning to at(1, 9),
    )
}

/** Messages that wait for their time. A tap opens the chat, where they can be changed. */
@Composable
internal fun ScheduledSheet(model: InboxModel, words: Words, onOpen: (ConversationId) -> Unit, onDismiss: () -> Unit) {
    val waiting by model.scheduled.collectAsStateWithLifecycle(null)
    val maker = model.maker.collectAsStateWithLifecycle().value
    val today = maker?.today
    val locks = LocalLocks.current
    AppSheet(onDismiss, title = stringResource(DesignR.string.common_scheduled_list)) { closer ->
        val list = waiting ?: return@AppSheet
        if (list.isEmpty()) EmptyState(stringResource(R.string.inbox_nothing_scheduled), LineIcons.Clock.ref)
        else AppCard {
            list.forEachIndexed { n, message ->
                val at = message.sendAt ?: message.at
                val text = if (locks == Locks(word = locks.word)) message.body.trim() else maker?.let { locks.text(message, it) } ?: locks.word
                val time = if (today == null) words.time(at) else words.get(DesignR.string.common_pair, words.near(words.date(at), today), words.time(at))
                SettingRow(text, value = time, divider = n > 0, onClick = { closer.act { onOpen(message.conversationId) } })
            }
        }
    }
}
