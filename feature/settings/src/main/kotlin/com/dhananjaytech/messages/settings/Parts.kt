package com.dhananjaytech.messages.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.PageHeader
import com.dhananjaytech.messages.design.component.RadioRow
import com.dhananjaytech.messages.design.component.SegmentedSwitch
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.SolidTile
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.ToastState
import com.dhananjaytech.messages.design.component.ToggleRow
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.component.rowDivider
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.phone.SafeWrites
import com.dhananjaytech.messages.design.phone.rememberOwnerCheck
import com.dhananjaytech.messages.design.phone.rememberSafeWrites
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope

/** What every page needs: the settings, one way to change them and one toast. */
internal class PageState(private val graph: AppGraph, val writes: SafeWrites, val toast: ToastState) {
    fun change(edit: (AppSettings) -> AppSettings) = finish { graph.settings.update(edit) }

    /** Runs [block] to its end, also when the user leaves the page. What does not fit on a full phone stays as it was, and the user is told. */
    fun finish(block: suspend () -> Unit) { writes.write(block = block) }
}

@Composable
internal fun rememberPageState(graph: AppGraph): PageState {
    val toast = rememberToastState()
    val writes = rememberSafeWrites(toast)
    return remember(graph, writes, toast) { PageState(graph, writes, toast) }
}

/**
 * Runs what shows, saves or replaces private data. While any lock is on, the phone first asks for its owner, so nobody
 * gets round a lock with the phone open in the hand. Without a screen lock there is nothing to ask for: taking it away
 * has already asked for the PIN.
 */
@Composable
internal fun rememberOwnerGate(graph: AppGraph): (then: () -> Unit) -> Unit {
    val check = rememberOwnerCheck()
    val title = stringResource(DesignR.string.common_confirm_it_is_you)
    return { then ->
        if (graph.settings.settings.value.lock.scope == LockScope.OFF || !check.ready) then()
        else check.ask(title) { passed -> if (passed) then() }
    }
}

@Composable
internal fun AppGraph.settingsNow(): AppSettings {
    val now by settings.settings.collectAsStateWithLifecycle()
    return now
}

/** Side gutters that also keep clear of a camera hole or the navigation buttons in landscape. */
@Composable
internal fun Modifier.gutters(): Modifier {
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    return padding(start = safe.calculateStartPadding(direction), end = safe.calculateEndPadding(direction))
}

@Composable
internal fun topInset() = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()

/** The place of the picture at the start of a settings row. */
internal val TILE = 32.dp

/** The cards of a page on a wide screen. The title starts at the same line. */
internal val WIDEST = 640.dp

/** A detail page of cards that scrolls as one column. */
@Composable
internal fun SettingsPage(
    title: String,
    back: () -> Unit,
    modifier: Modifier = Modifier,
    toast: ToastState? = null,
    extra: PaddingValues = PaddingValues(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val bottom = maxOf(WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding(), extra.calculateBottomPadding())
    Page(modifier) {
        Column(Modifier.fillMaxSize().gutters().padding(top = topInset()).imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            PageHeader(title, Modifier.widthIn(max = WIDEST + 24.dp), onBack = back)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)
                    .padding(top = 2.dp, bottom = bottom + 24.dp).wrapContentWidth().widthIn(max = WIDEST).fillMaxWidth(),
                Arrangement.spacedBy(12.dp),
                content = content,
            )
        }
        if (toast != null) ToastHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + 12.dp))
    }
}

/** Two lines beside a tile, for a text that a person wrote. It never takes more than [lines]. */
@Composable
internal fun TextRow(icon: IconRef, color: Color, title: String, text: String, divider: Boolean, lines: Int = 2, onClick: () -> Unit) =
    TwoLines({ RowTile(icon, color) }, title, text, divider, lines, onClick = onClick)

/** A row whose second text stands under the first one, because both are long. */
@Composable
internal fun TwoLines(leading: @Composable () -> Unit, title: String, text: String, divider: Boolean, lines: Int = 2, arrow: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().rowDivider(divider, 58.dp).tap(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 6.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        leading()
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            AppText(title, style = AppTheme.type.bodyMedium, maxLines = lines)
            AppText(text, style = AppTheme.type.value, color = AppTheme.colors.inkSoft, maxLines = lines)
        }
        if (arrow) AppIcon(LineIcons.ChevronRight, size = 17.dp, tint = AppTheme.colors.inkSoft)
    }
}

/** The 32 dp tile of a settings row. A line icon gets a solid tile, art keeps its own. */
@Composable
internal fun RowTile(icon: IconRef, color: Color = AppTheme.colors.accentTone) {
    if (icon is IconRef.Line) SolidTile(icon, color = color) else IconTile(icon, color = color, size = TILE)
}

@Composable
internal fun LinkRow(icon: IconRef, title: String, onClick: () -> Unit, value: String? = null, color: Color = AppTheme.colors.accentTone, first: Boolean = false, enabled: Boolean = true) =
    SettingRow(title, value = value, leading = { RowTile(icon, color) }, onClick = onClick, divider = !first, enabled = enabled)

@Composable
internal fun SwitchRow(icon: IconRef, title: String, on: Boolean, onChange: (Boolean) -> Unit, color: Color = AppTheme.colors.accentTone, first: Boolean = false, enabled: Boolean = true) =
    ToggleRow(title, on, onChange, leading = { RowTile(icon, color) }, divider = !first, enabled = enabled)

/** The name of the control below it, inside a card. */
@Composable
internal fun ControlLabel(text: String, modifier: Modifier = Modifier) =
    AppText(text, modifier.semantics { heading() }, AppTheme.type.label)

/** One question and its answers. Side by side while they fit; one below the other when the text is large. */
@Composable
internal fun <T> ChoiceCard(title: String, options: List<T>, selected: T, name: @Composable (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    AppCard(modifier) { Choice(title, options, selected, name, onSelect) }
}

@Composable
internal fun <T> Choice(title: String?, options: List<T>, selected: T, name: @Composable (T) -> String, onSelect: (T) -> Unit) {
    val names = options.map { name(it) }
    if (AppTheme.bigText || names.any { it.length > 60 / options.size }) {
        if (title != null) ControlLabel(title, Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 2.dp))
        options.forEachIndexed { i, option -> RadioRow(names[i], option == selected, { onSelect(option) }, divider = i > 0) }
    } else {
        Column(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp)) {
            if (title != null) ControlLabel(title)
            SegmentedSwitch(names, options.indexOf(selected), { onSelect(options[it]) })
        }
    }
}

/** Shows or hides a part of a card. It can turn round in the middle. */
@Composable
internal fun Unfold(open: Boolean, content: @Composable () -> Unit) {
    val motion = AppTheme.motion
    AnimatedVisibility(
        open,
        enter = expandVertically(motion.tween(180), Alignment.Top) + fadeIn(motion.fade()),
        exit = shrinkVertically(motion.tween(180), Alignment.Top) + fadeOut(motion.fade()),
    ) { Column { content() } }
}

/** One plain sentence under a card. Only for facts that prevent a mistake. */
@Composable
internal fun Note(text: String, modifier: Modifier = Modifier) =
    AppText(text, modifier.padding(horizontal = 6.dp), AppTheme.type.value, AppTheme.colors.inkSoft)
