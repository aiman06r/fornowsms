package com.dhananjaytech.messages.look.screen

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.AppToggle
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.RadioRow
import com.dhananjaytech.messages.design.component.ReorderGrip
import com.dhananjaytech.messages.design.component.ReorderList
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.ToggleRow
import com.dhananjaytech.messages.design.component.UnreadBadge
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.component.rowDivider
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.icon
import com.dhananjaytech.messages.design.icon.label
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.look.common.Choice
import com.dhananjaytech.messages.look.common.ControlCard
import com.dhananjaytech.messages.look.common.Editor
import com.dhananjaytech.messages.look.common.GroupHead
import com.dhananjaytech.messages.look.common.SettingsPage
import com.dhananjaytech.messages.look.common.Tiles
import com.dhananjaytech.messages.look.common.rememberEditor
import com.dhananjaytech.messages.look.preview.icon
import com.dhananjaytech.messages.look.preview.label
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryOrigin
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BottomTab
import com.dhananjaytech.messages.model.settings.TabStyle

@Composable
internal fun TabsPage(graph: AppGraph, back: () -> Unit, openCategory: (CategoryId?) -> Unit, modifier: Modifier) {
    val toast = rememberToastState()
    val editor = rememberEditor(graph, toast)
    // Counts orders that could not be stored: the list then goes back to the old one.
    var failed by remember { mutableIntStateOf(0) }
    val categories by graph.categories.categories.collectAsStateWithLifecycle(emptyList())
    val unread by remember(graph) { graph.categories.unreadCounts() }.collectAsStateWithLifecycle(emptyMap())
    var adding by rememberSaveable { mutableStateOf(false) }
    var starting by rememberSaveable { mutableStateOf(false) }

    fun show(category: Category, on: Boolean) {
        // The inbox must never open on a tab that is gone.
        if (!on && editor.value.tabs.start == category.id) editor.change { it.copy(tabs = it.tabs.copy(start = CategoryId.ALL)) }
        editor.writes.write { graph.categories.save(category.copy(hidden = !on)) }
    }

    SettingsPage(stringResource(DesignR.string.common_tabs_and_categories), back, toast, modifier) {
        AppCard {
            // "All" is always the first tab.
            val all = categories.firstOrNull { it.id == CategoryId.ALL }
            if (all != null) TabRow(all, unread[all.id] ?: 0, null, false, { openCategory(all.id) }, null)
            key(failed) {
                ReorderList(categories.filter { it.id != CategoryId.ALL }, { it.id }, { rows ->
                    editor.writes.write(onFull = { failed++ }) { graph.categories.reorder(listOfNotNull(all?.id) + rows.map { it.id }) }
                }) { category, handle, _ ->
                    TabRow(category, unread[category.id] ?: 0, handle, true, { openCategory(category.id) }) { show(category, it) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.spacedBy(10.dp)) {
            AppButton(stringResource(R.string.look_new_category), { openCategory(null) }, Modifier.weight(1f), ButtonKind.Quiet)
            AppButton(stringResource(R.string.look_add_tab), { adding = true }, Modifier.weight(1f), icon = LineIcons.Plus)
        }
        val shown = categories.filter { !it.hidden }
        val start = shown.firstOrNull { it.id == editor.value.tabs.start } ?: shown.firstOrNull()
        AppCard {
            SettingRow(
                stringResource(R.string.look_open_on), onClick = { starting = true },
                value = if (editor.value.tabs.rememberLast) stringResource(R.string.look_open_last) else start?.label().orEmpty(),
            )
            ToggleRow(stringResource(R.string.look_tab_counts), editor.value.screens.inbox.unreadCountOnTabs, { on ->
                editor.screens { it.copy(inbox = it.inbox.copy(unreadCountOnTabs = on)) }
            }, divider = true)
        }
        ControlCard(stringResource(R.string.look_tab_style), Modifier.padding(top = 10.dp)) { TabStyleChoice(editor) }
        GroupHead(stringResource(R.string.look_bottom_bar))
        BottomBarCard(editor)
    }

    if (adding) AddTabSheet(
        categories, { adding = false },
        onAdd = { icon -> editor.writes.write { graph.categories.save(icon.asTab()) } },
        onOpen = openCategory,
    )
    if (starting) StartSheet(editor.value, categories.filter { !it.hidden }, { starting = false }) { id ->
        editor.change { it.copy(tabs = if (id == null) it.tabs.copy(rememberLast = true) else it.tabs.copy(start = id, rememberLast = false)) }
    }
}

@Composable
private fun TabRow(category: Category, unread: Int, handle: Modifier?, divider: Boolean, onOpen: () -> Unit, onShow: ((Boolean) -> Unit)?) {
    val name = category.label()
    // A tab that comes or goes grows into its place.
    val motion = AppTheme.motion
    val size = remember { Animatable(1f) }
    val before = remember { mutableStateOf(category.hidden) }
    LaunchedEffect(category.hidden) {
        if (before.value == category.hidden) return@LaunchedEffect
        before.value = category.hidden
        if (motion.full) size.snapTo(0.94f)
        size.animateTo(1f, motion.spring(Springs.Press))
    }
    val shown = animateFloatAsState(if (category.hidden) 0.5f else 1f, motion.fade(140), label = "shown")
    Row(
        Modifier.fillMaxWidth().rowDivider(divider, 100.dp).tap(onClick = onOpen).heightIn(min = 52.dp).padding(end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (handle != null) ReorderGrip(handle) else Box(Modifier.size(44.dp))
        Row(
            Modifier.weight(1f).graphicsLayer { scaleX = size.value; scaleY = size.value }.padding(vertical = 6.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            IconTile(category.icon, Modifier.graphicsLayer { alpha = shown.value }, color = if (category.id == CategoryId.ALL) AppTheme.colors.accentTone else Color(category.colour))
            AppText(name, Modifier.weight(1f), AppTheme.type.bodyMedium, if (category.hidden) AppTheme.colors.inkSoft else AppTheme.colors.ink, maxLines = 2)
            if (unread > 0) UnreadBadge(unread)
        }
        if (onShow != null) {
            val label = stringResource(R.string.look_show_one, name)
            AppToggle(!category.hidden, onShow, Modifier.padding(horizontal = 6.dp).semantics { contentDescription = label })
        }
    }
}

@Composable
internal fun TabStyleChoice(editor: Editor, modifier: Modifier = Modifier, onTouch: () -> Unit = {}) = Choice(
    listOf(
        TabStyle.TEXT to stringResource(R.string.look_tab_style_text), TabStyle.ICON to stringResource(R.string.look_tab_style_icon),
        TabStyle.ICON_AND_TEXT to stringResource(R.string.look_tab_style_both),
    ),
    editor.value.screens.inbox.tabStyle, { style -> onTouch(); editor.screens { it.copy(inbox = it.inbox.copy(tabStyle = style)) } }, modifier,
)

/** Order and choice of the bottom bar. Messages and Settings can move but not go. */
@Composable
internal fun BottomBarCard(editor: Editor) {
    val shown = editor.value.tabs.bottomBar
    fun save(tabs: List<BottomTab>) = editor.change { it.copy(tabs = it.tabs.copy(bottomBar = tabs)) }
    AppCard {
        // A hidden tab waits at the end; its place comes back with the switch.
        val tabs = shown + (BottomTab.entries - shown.toSet())
        ReorderList(tabs, { it }, { rows -> save(rows.filter { it in shown }) }) { tab, handle, _ ->
            val on = tab in shown
            val stays = tab == BottomTab.MESSAGES || tab == BottomTab.SETTINGS
            val name = stringResource(tab.label)
            Row(Modifier.fillMaxWidth().rowDivider(tab != tabs.first(), 88.dp).heightIn(min = 52.dp).padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                ReorderGrip(handle)
                Row(
                    Modifier.weight(1f).heightIn(min = 52.dp).then(
                        if (stays) Modifier else Modifier.tap(role = Role.Switch) { save(if (on) shown - tab else shown.withTab(tab)) }
                            .semantics { toggleableState = ToggleableState(on) },
                    ),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    AppIcon(tab.icon, Modifier.alpha(if (on) 1f else 0.5f), 24.dp, AppTheme.colors.accentTone)
                    AppText(name, Modifier.weight(1f), AppTheme.type.bodyMedium)
                    if (stays) AppIcon(LineIcons.Lock, size = 18.dp, tint = AppTheme.colors.inkSoft) else AppToggle(on, null)
                }
            }
        }
    }
}

/** Puts a tab back in front of Settings when Settings is last, otherwise at the end. */
internal fun List<BottomTab>.withTab(tab: BottomTab): List<BottomTab> =
    if (lastOrNull() == BottomTab.SETTINGS) dropLast(1) + tab + BottomTab.SETTINGS else this + tab

internal fun CategoryIcon.asTab() = Category(
    CategoryId("spend-$key"), origin = CategoryOrigin.SPENDING, colour = color.toArgb(), iconKey = key, spendCategory = key,
)

@Composable
private fun AddTabSheet(categories: List<Category>, onDismiss: () -> Unit, onAdd: (CategoryIcon) -> Unit, onOpen: (CategoryId) -> Unit) {
    val added = categories.filter { it.spendCategory != null }.associateBy { it.spendCategory }
    AppSheet(onDismiss, title = stringResource(R.string.look_add_tab)) { closer ->
        Tiles(76.dp, Modifier.padding(bottom = 16.dp), maxColumns = 8) {
            for (icon in CategoryIcon.entries) {
                val mine = added[icon.key]
                IconChoice(icon, mine != null, stringResource(icon.label)) { if (mine == null) onAdd(icon) else closer.act { onOpen(mine.id) } }
            }
        }
    }
}

/** One icon with an outline that fills while it is chosen. */
@Composable
internal fun IconChoice(icon: CategoryIcon, selected: Boolean, label: String?, spoken: String = label.orEmpty(), color: Color = icon.color, onClick: () -> Unit) {
    val colors = AppTheme.colors
    val haptics = AppTheme.haptics
    val line = animateFloatAsState(if (selected) 1f else 0f, AppTheme.motion.fade(140), label = "outline")
    Column(
        Modifier.tap(label = null, role = Role.Checkbox, haptic = false, press = 0.95f) { haptics.tick(); onClick() }
            .semantics(mergeDescendants = true) {
                this.selected = selected
                if (label == null) this[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription] = listOf(spoken)
            }
            .padding(vertical = 5.dp),
        Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(48.dp).drawBehind {
                if (line.value > 0f) drawRoundRect(colors.accent, cornerRadius = CornerRadius(16.dp.toPx()), style = Stroke(2.dp.toPx()), alpha = line.value)
            },
            Alignment.Center,
        ) {
            IconTile(icon.ref, color = color)
            if (selected && label != null) Box(Modifier.align(Alignment.BottomEnd).size(18.dp).drawBehind { drawCircle(colors.accent) }, Alignment.Center) {
                AppIcon(LineIcons.Check, size = 13.dp, tint = colors.onAccent)
            }
        }
        if (label != null) AppText(label, style = AppTheme.type.meta, color = if (selected) colors.ink else colors.inkSoft, maxLines = 2, align = TextAlign.Center)
    }
}

@Composable
private fun StartSheet(settings: AppSettings, shown: List<Category>, onDismiss: () -> Unit, onPick: (CategoryId?) -> Unit) =
    AppSheet(onDismiss, title = stringResource(R.string.look_open_on)) { closer ->
        val last = settings.tabs.rememberLast
        AppCard(Modifier.padding(bottom = 16.dp)) {
            RadioRow(stringResource(R.string.look_open_last), last, { onPick(null); closer.close {} })
            for (category in shown) RadioRow(category.label(), !last && category.id == settings.tabs.start, { onPick(category.id); closer.close {} }, divider = true)
        }
    }
