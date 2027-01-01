package com.dhananjaytech.messages.inbox.home

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ChoiceChip
import com.dhananjaytech.messages.design.component.SectionBand
import com.dhananjaytech.messages.design.component.SelectCircle
import com.dhananjaytech.messages.design.component.TextAction
import com.dhananjaytech.messages.design.component.UnreadBadge
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.edgeFade
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.component.withText
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.shared
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.inbox.R
import com.dhananjaytech.messages.inbox.row.PictureTile
import com.dhananjaytech.messages.inbox.row.RowUi
import com.dhananjaytech.messages.model.HomeShortcut
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.SectionSize

/** The band over a day. "Select" stands in the first one of a page, where [onPick] is given; while picking, a mark takes the whole day. */
@Composable
internal fun Band(title: String, modifier: Modifier = Modifier, picking: Boolean = false, count: Int = 0, picked: Boolean = false, onPick: (() -> Unit)? = null) {
    val colors = AppTheme.colors
    if (onPick == null) return SectionBand(title, modifier)
    SectionBand(title, modifier) {
        if (picking) {
            val pickAll = stringResource(R.string.inbox_pick_group, title)
            Row(
                Modifier.smallTap(role = Role.Checkbox, press = 1f, ink = false, onClick = onPick)
                    .semantics(mergeDescendants = true) { toggleableState = ToggleableState(picked); contentDescription = pickAll }.fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppText(if (count > 0) count.toString() else "", style = AppTheme.type.section, color = colors.inkSoft)
                SelectCircle(picked, place = 44.dp)
            }
        } else {
            val select = stringResource(DesignR.string.common_select)
            TextAction(select, onPick, Modifier.fillMaxHeight().semantics { contentDescription = "$select, $title" }, AppTheme.type.section)
        }
    }
}

/** Pinned chats as round faces in a row. */
@Composable
internal fun PinnedFaces(rows: List<RowUi>, edge: Dp, onOpen: (RowUi) -> Unit, onHold: () -> Unit, modifier: Modifier = Modifier) {
    val options = stringResource(R.string.inbox_card_options)
    val scroll = rememberScrollState()
    Row(modifier.fillMaxWidth().edgeFade(scroll).horizontalScroll(scroll).padding(horizontal = edge - 6.dp), Arrangement.spacedBy(2.dp)) {
        rows.forEach { row ->
            Column(
                Modifier.width(74.dp.withText(1.4f)).clip(AppTheme.shapes.menu).tap(press = 0.96f, ink = false, onLongClick = onHold, longLabel = options) { onOpen(row) }
                    .semantics(mergeDescendants = true) { contentDescription = row.spoken }.padding(vertical = 4.dp),
                Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
            ) {
                Box {
                    PictureTile(row.picture, 54.dp, Modifier.shared("avatar-" + row.id.value))
                    if (row.unread > 0) UnreadBadge(row.unread, Modifier.align(Alignment.TopEnd))
                }
                AppText(if (row.company) row.title else row.title.substringBefore(' '), Modifier.plate().padding(horizontal = 3.dp), AppTheme.type.buttonSmall, maxLines = 1, align = TextAlign.Center)
            }
        }
    }
}

/** The smallest Unread section: one chip per tab with unread messages. */
@Composable
internal fun UnreadChips(tabs: List<TabUi>, edge: Dp, onOpen: (TabUi) -> Unit, modifier: Modifier = Modifier) {
    val scroll = rememberScrollState()
    Row(modifier.fillMaxWidth().edgeFade(scroll).horizontalScroll(scroll).padding(horizontal = edge), Arrangement.spacedBy(8.dp)) {
        tabs.forEach { tab -> ChoiceChip(tab.name + "  " + tab.unread, false, { onOpen(tab) }, icon = tab.icon) }
    }
}

internal fun HomeShortcut.label(): Int = when (this) {
    HomeShortcut.NEW_MESSAGE -> DesignR.string.common_new_message
    HomeShortcut.SEARCH -> DesignR.string.common_search
    HomeShortcut.STARRED -> DesignR.string.common_starred_list
    HomeShortcut.ARCHIVE -> DesignR.string.common_archive_place
    HomeShortcut.BIN -> DesignR.string.common_recycle_bin
    HomeShortcut.SCHEDULED -> DesignR.string.common_scheduled_list
    HomeShortcut.NEW_REMINDER -> DesignR.string.common_new_reminder
    HomeShortcut.MARK_ALL_READ -> DesignR.string.common_mark_all_read
}

internal fun HomeShortcut.icon(): ImageVector = when (this) {
    HomeShortcut.NEW_MESSAGE -> LineIcons.Pencil
    HomeShortcut.SEARCH -> LineIcons.Search
    HomeShortcut.STARRED -> LineIcons.Star
    HomeShortcut.ARCHIVE -> LineIcons.Archive
    HomeShortcut.BIN -> LineIcons.Trash
    HomeShortcut.SCHEDULED -> LineIcons.Clock
    HomeShortcut.NEW_REMINDER -> LineIcons.Bell
    HomeShortcut.MARK_ALL_READ -> LineIcons.MailOpen
}

/** Icons alone, icons with names and counts, or two columns of rows. */
@Composable
internal fun Shortcuts(section: ShortcutsUi, moving: Boolean, onOpen: (HomeShortcut) -> Unit, onHold: () -> Unit, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    val size = section.size
    val options = stringResource(R.string.inbox_card_options)
    val tint = section.color?.let { colors.tones(it).ink } ?: colors.inkSoft
    val columns = if (size == SectionSize.LARGE || (AppTheme.bigText && size != SectionSize.SMALL)) 2 else 4
    AppCard(modifier, edge = if (moving) colors.accent else androidx.compose.ui.graphics.Color.Unspecified) {
        Column(Modifier.padding(if (size == SectionSize.SMALL) 2.dp else 6.dp)) {
            section.items.chunked(columns).forEach { line ->
                Row(Modifier.fillMaxWidth()) {
                    line.forEach { (shortcut, count) ->
                        val name = stringResource(shortcut.label())
                        val cell = Modifier.weight(1f).clip(AppTheme.shapes.field).tap(press = 0.97f, onLongClick = onHold, longLabel = options) { onOpen(shortcut) }
                            .semantics(mergeDescendants = true) { contentDescription = if (count > 0) "$name, $count" else name }
                        when {
                            size == SectionSize.SMALL -> Box(cell.heightIn(min = 48.dp), Alignment.Center) { AppIcon(shortcut.icon(), size = 22.dp, tint = tint) }
                            columns == 2 -> Row(cell.heightIn(min = 54.dp).padding(horizontal = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                                AppIcon(shortcut.icon(), size = 21.dp, tint = tint)
                                AppText(name, Modifier.weight(1f), AppTheme.type.value, maxLines = 2)
                                if (count > 0) AppText(count.toString(), style = AppTheme.type.section)
                            }
                            else -> Column(cell.heightIn(min = 76.dp).padding(vertical = 8.dp, horizontal = 2.dp), Arrangement.spacedBy(5.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                                AppIcon(shortcut.icon(), size = 22.dp, tint = tint)
                                AppText(name, style = AppTheme.type.nav.capped(1.2f), color = colors.inkSoft, maxLines = 2, align = TextAlign.Center)
                                if (count > 0) AppText(count.toString(), style = AppTheme.type.section)
                            }
                        }
                    }
                    repeat(columns - line.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
}

internal fun HomeSectionKind.isCards(): Boolean = when (this) {
    HomeSectionKind.BILLS, HomeSectionKind.TRIPS, HomeSectionKind.PARCELS, HomeSectionKind.REMINDERS, HomeSectionKind.BALANCES -> true
    else -> false
}
