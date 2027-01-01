package com.dhananjaytech.messages.look.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.AppTextField
import com.dhananjaytech.messages.design.component.ReorderGrip
import com.dhananjaytech.messages.design.component.ReorderList
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.ToggleRow
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.component.rowDivider
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.FoldAway
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.toSpec
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.look.common.CategoryColours
import com.dhananjaytech.messages.look.common.Choice
import com.dhananjaytech.messages.look.common.ColourActions
import com.dhananjaytech.messages.look.common.ColourRow
import com.dhananjaytech.messages.look.common.ControlCard
import com.dhananjaytech.messages.look.common.Labelled
import com.dhananjaytech.messages.look.common.SettingsPage
import com.dhananjaytech.messages.look.common.Stepper
import com.dhananjaytech.messages.look.common.rememberEditor
import com.dhananjaytech.messages.look.preview.HomePreview
import com.dhananjaytech.messages.look.preview.PartsOpen
import com.dhananjaytech.messages.look.preview.counts
import com.dhananjaytech.messages.look.preview.homeShows
import com.dhananjaytech.messages.look.preview.icon
import com.dhananjaytech.messages.look.preview.label
import com.dhananjaytech.messages.look.preview.name
import com.dhananjaytech.messages.look.preview.previewOptions
import com.dhananjaytech.messages.look.preview.showOnHome
import com.dhananjaytech.messages.look.preview.takesColour
import com.dhananjaytech.messages.look.preview.takesCount
import com.dhananjaytech.messages.look.preview.takesTitle
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.HomeLayoutSettings
import com.dhananjaytech.messages.model.settings.HomeSection
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.SectionSize

/** What this page can change, so Reset touches nothing else. */
private fun AppSettings.withHome(from: AppSettings) = copy(
    home = from.home,
    otp = otp.copy(codeTicket = from.otp.codeTicket),
    screens = screens.copy(inbox = screens.inbox.copy(maxRows = from.screens.inbox.maxRows, dayHeadings = from.screens.inbox.dayHeadings)),
)

@Composable
internal fun HomeLayoutPage(graph: AppGraph, back: () -> Unit, modifier: Modifier) {
    val toast = rememberToastState()
    val editor = rememberEditor(graph, toast)
    val categories by graph.categories.categories.collectAsStateWithLifecycle(emptyList())
    val sims by graph.sims.sims.collectAsStateWithLifecycle()
    val settings = editor.value
    val home = settings.home
    var open by rememberSaveable { mutableStateOf<HomeSectionKind?>(null) }
    // The row of a section that was tapped in the small phone comes into sight.
    var asked by remember { mutableIntStateOf(0) }
    val row = remember { BringIntoViewRequester() }
    LaunchedEffect(asked) {
        if (asked == 0) return@LaunchedEffect
        withFrameNanos { }
        row.bringIntoView()
    }
    val undo = stringResource(DesignR.string.common_undo)
    val done = stringResource(R.string.look_reset_done)

    fun edit(change: (HomeLayoutSettings) -> HomeLayoutSettings) = editor.change { it.copy(home = change(it.home)) }
    fun AppSettings.with(kind: HomeSectionKind, change: (HomeSection) -> HomeSection) =
        copy(home = this.home.copy(sections = this.home.sections.map { if (it.kind == kind) change(it) else it }))
    fun section(kind: HomeSectionKind, change: (HomeSection) -> HomeSection) = editor.change { it.with(kind, change) }

    SettingsPage(
        stringResource(DesignR.string.common_home_layout), back, toast, modifier,
        actions = {
            if (settings.withHome(AppSettings()) != settings) RoundButton(LineIcons.Reset, stringResource(DesignR.string.common_reset), {
                editor.change({ toast.show(done, undo) { editor.change { it.withHome(settings) } } }) { it.withHome(AppSettings()) }
            })
        },
        pinned = {
            // A tap on a section of the small phone opens its row.
            PartsOpen(HomeSectionKind.entries.associateWith { "" }, { open = it as? HomeSectionKind; asked++ }) {
                HomePreview(settings.look.toSpec(settings.screens.bottomBar.height), categories, previewOptions(editor, sims), focus = open)
            }
        },
    ) {
        AppCard(Modifier.padding(bottom = 10.dp)) {
            ReorderList(home.sections, { it.kind }, { rows -> edit { it.copy(sections = rows) } }) { one, handle, _ ->
                SectionRow(
                    one.copy(on = settings.homeShows(one)), handle, one != home.sections.first(), open == one.kind, { open = if (open == one.kind) null else one.kind },
                    { on -> open = if (on) one.kind else open.takeIf { it != one.kind }; editor.change { it.showOnHome(one.kind, on) } },
                    { change -> section(one.kind, change) }, { change -> editor.hold { it.with(one.kind, change) } }, editor::release,
                    if (open == one.kind) Modifier.bringIntoViewRequester(row) else Modifier,
                )
            }
        }
        ControlCard(stringResource(R.string.look_home_messages)) {
            val counts = listOf(3, 5, 8)
            Choice(counts.map { it to it.toString() } + (null to stringResource(DesignR.string.common_all)), settings.screens.inbox.maxRows, { n ->
                editor.screens { it.copy(inbox = it.inbox.copy(maxRows = n)) }
            })
        }
        AppCard {
            ToggleRow(stringResource(R.string.look_home_one_row), home.sectionsInOneRow, { on -> edit { it.copy(sectionsInOneRow = on) } })
            if (!home.sectionsInOneRow) ToggleRow(stringResource(R.string.look_home_columns), home.columns > 1, { on -> edit { it.copy(columns = if (on) 2 else 1) } }, divider = true)
            ToggleRow(stringResource(R.string.look_day_headings), settings.screens.inbox.dayHeadings, { on ->
                editor.screens { it.copy(inbox = it.inbox.copy(dayHeadings = on)) }
            }, divider = true)
        }
    }
}

private val SectionSize.label: Int
    get() = when (this) {
        SectionSize.SMALL -> R.string.look_size_small
        SectionSize.MEDIUM -> R.string.look_size_medium
        SectionSize.LARGE -> R.string.look_size_large
    }

@Composable
private fun SectionRow(
    section: HomeSection, handle: Modifier, divider: Boolean, open: Boolean, onOpen: () -> Unit, onShow: (Boolean) -> Unit,
    onChange: ((HomeSection) -> HomeSection) -> Unit, onHold: ((HomeSection) -> HomeSection) -> Unit, onRelease: () -> Unit, modifier: Modifier,
) {
    val name = section.name
    val size = stringResource(section.size.label)
    val opened = stringResource(if (open) R.string.look_opened else R.string.look_closed)
    Column(modifier.fillMaxWidth().rowDivider(divider, 90.dp)) {
        Row(
            Modifier.fillMaxWidth().tap(onClick = onOpen).semantics { stateDescription = opened }.heightIn(min = 52.dp).padding(end = 6.dp),
            Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
        ) {
            ReorderGrip(handle)
            Row(Modifier.weight(1f).padding(vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Box(Modifier.alpha(if (section.on) 1f else 0.5f)) { RowIcon(section.kind.icon) }
                AppText(name, Modifier.weight(1f), AppTheme.type.bodyMedium, if (section.on) AppTheme.colors.ink else AppTheme.colors.inkSoft)
                if (section.on && !AppTheme.bigText) AppText(if (section.takesCount) pluralStringResource(R.plurals.look_size_items, section.count, size, section.count) else size, style = AppTheme.type.value, color = AppTheme.colors.inkSoft, maxLines = 1)
            }
            RoundButton(
                if (section.on) LineIcons.Eye else LineIcons.EyeOff, stringResource(if (section.on) R.string.look_hide_one else R.string.look_show_one, name),
                { onShow(!section.on) }, filled = false, tint = if (section.on) AppTheme.colors.accent else AppTheme.colors.inkSoft,
            )
        }
        FoldAway(open) {
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
                Choice(SectionSize.entries.map { it to stringResource(it.label) }, section.size, { s -> onChange { it.copy(size = s) } })
                if (section.takesCount) Labelled(stringResource(R.string.look_home_count), below = false) {
                    val spoken = pluralStringResource(R.plurals.look_items, section.count, section.count)
                    Row(it, Arrangement.End) {
                        Stepper(
                            section.count, section.kind.counts, stringResource(R.string.look_home_count), stringResource(R.string.look_less), stringResource(R.string.look_more),
                            { n -> onChange { s -> s.copy(count = n) } }, Modifier.semantics { stateDescription = spoken },
                        )
                    }
                }
                if (section.takesTitle) OwnTitle(section, onChange)
                if (section.takesColour) ColourRow(
                    CategoryColours.take(6), section.colour, ColourActions({ c, _ -> onChange { it.copy(colour = c) } }, { c -> onHold { it.copy(colour = c) } }, onRelease),
                    auto = stringResource(DesignR.string.common_auto), onAuto = { onChange { it.copy(colour = null) } },
                )
            }
        }
    }
}

/** The user's own words for a section. */
@Composable
private fun OwnTitle(section: HomeSection, onChange: ((HomeSection) -> HomeSection) -> Unit) {
    var title by rememberSaveable(section.title == null) { mutableStateOf(section.title.orEmpty()) }
    AppTextField(
        title,
        { text ->
            title = text.take(24)
            onChange { it.copy(title = title.trim().ifEmpty { null }) }
        },
        stringResource(section.kind.label), Modifier.fillMaxWidth(), keyboard = KeyboardOptions(KeyboardCapitalization.Sentences),
    )
}
