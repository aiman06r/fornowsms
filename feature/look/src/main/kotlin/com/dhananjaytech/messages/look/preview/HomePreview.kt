package com.dhananjaytech.messages.look.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.CategoryRail
import com.dhananjaytech.messages.design.component.ChoiceChip
import com.dhananjaytech.messages.design.component.CodeTicket
import com.dhananjaytech.messages.design.component.HOME_SIM_TEXT
import com.dhananjaytech.messages.design.component.HomeHeader
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SectionBand
import com.dhananjaytech.messages.design.component.SimSwitch
import com.dhananjaytech.messages.design.component.TicketSize
import com.dhananjaytech.messages.design.component.UnreadBadge
import com.dhananjaytech.messages.design.component.cardSurface
import com.dhananjaytech.messages.design.component.chatBackdrop
import com.dhananjaytech.messages.design.component.sky
import com.dhananjaytech.messages.design.glass.glassBackdrop
import com.dhananjaytech.messages.design.glass.rememberGlassBackdrop
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.icon
import com.dhananjaytech.messages.design.icon.label
import com.dhananjaytech.messages.design.motion.entrance
import com.dhananjaytech.messages.design.motion.rememberEntrance
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.HomeShortcut
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.HomeSection
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.SectionSize

/** Where the small phone scrolls to: a section of Home or a [Part]. A new [turn] goes there again. */
internal data class Aim(val at: Any, val turn: Int = 0)

/** Home in small, with the user's sections. [focus] scrolls to a section and outlines it, [aim] only scrolls. A new [play] shows how Home arrives. */
@Composable
internal fun HomePreview(spec: DesignSpec, categories: List<Category>, options: PreviewOptions, modifier: Modifier = Modifier, focus: HomeSectionKind? = null, height: Dp = 276.dp, play: Int = 0, aim: Aim? = null) {
    val settings = options.settings
    MiniPhone(spec, stringResource(R.string.look_home_preview), modifier, height = height) {
        val scroll = rememberScrollState()
        val places = remember { mutableStateMapOf<Any, Int>() }
        val motion = AppTheme.motion
        val backdrop = rememberGlassBackdrop()
        LaunchedEffect(focus, aim, settings.home) {
            val y = places[focus ?: aim?.at ?: return@LaunchedEffect] ?: return@LaunchedEffect
            if (motion.full) scroll.animateScrollTo(y) else scroll.scrollTo(y)
        }
        Column(Modifier.fillMaxSize().glassBackdrop(backdrop).background(AppTheme.colors.background).sky().homePhoto(settings).verticalScroll(scroll).padding(bottom = 104.dp)) {
            val inbox = settings.screens.inbox
            Box(Modifier.part(Part.HEADER).onPlaced { places[Part.HEADER] = 0 }) {
                HomeHeader(
                    stringResource(DesignR.string.common_messages),
                    if (options.sims.size < 2) null else ({ SimSwitch(stringResource(DesignR.string.common_all), options.sims, 0, {}, maxText = HOME_SIM_TEXT) }),
                    if (!inbox.searchInHeader) null else ({ RoundButton(LineIcons.Search, stringResource(DesignR.string.common_search), {}) }),
                )
            }
            if (!inbox.tabsAtBottom) CategoryRail(railTabs(categories, options), { 0f }, {}, Modifier.fillMaxWidth().part(Part.TABS))
            val on = settings.home.sections.filter { settings.homeShows(it) }
            val lines = linesOf(on, settings.home.sectionsInOneRow)
            lines.forEachIndexed { index, line -> key(line.first().kind) {
                val place = Modifier.arrival(play, index).onGloballyPositioned { at -> line.forEach { places[it.kind] = at.positionInParent().y.toInt() } }.padding(bottom = 10.dp)
                if (line.size > 1 || line.first().let { it.kind.isCards && it.size != SectionSize.LARGE && settings.home.sectionsInOneRow }) CardStrip(line, options, focus, place)
                else MiniSection(line.first(), categories, options, focus, place)
            } }
            val pinned = on.firstOrNull { it.kind == HomeSectionKind.PINNED }?.let { Samples.pinned.take(it.count) }.orEmpty()
            val rows = Samples.inbox - pinned.toSet()
            SampleRows(
                rows.take(inbox.maxRows ?: rows.size), options, Modifier.onPlaced { places[Part.ROWS] = it.positionInParent().y.toInt() }.arrival(play, lines.size).padding(horizontal = HomeEdge).part(Part.ROWS),
                stringResource(DesignR.string.common_today).takeIf { inbox.dayHeadings },
            ) {}
        }
        if (settings.screens.inbox.tabsAtBottom) CategoryRail(
            railTabs(categories, options), { 0f }, {},
            Modifier.align(Alignment.BottomCenter).part(Part.TABS, AppTheme.shapes.pill).padding(horizontal = 12.dp).padding(bottom = 28.dp + settings.screens.bottomBar.height.dp).cardSurface(AppTheme.shapes.pill).clip(AppTheme.shapes.pill),
        )
        MiniDock(settings, backdrop, Modifier.align(Alignment.BottomCenter))
    }
}

/** The user's own photo, behind everything on Home. */
@Composable
internal fun Modifier.homePhoto(settings: AppSettings): Modifier = settings.look.homePhoto?.let { chatBackdrop(it) } ?: this

/** The design module's entrance, played again for every new [play] and never by itself. */
@Composable
private fun Modifier.arrival(play: Int, index: Int): Modifier =
    if (play == 0) this else key(play) { entrance(rememberEntrance(), index) }

/** Whether the user can give the section other words, a colour or a number of items. Home has no place for the rest. */
internal val HomeSection.takesTitle: Boolean
    get() = kind.isCards || (kind == HomeSectionKind.PINNED && size == SectionSize.MEDIUM) || (kind == HomeSectionKind.UNREAD && size != SectionSize.SMALL)

internal val HomeSection.takesColour: Boolean get() = kind.isCards || kind == HomeSectionKind.CODE_TICKET || kind == HomeSectionKind.SHORTCUTS

internal val HomeSection.takesCount: Boolean get() = kind != HomeSectionKind.CODE_TICKET && !(kind == HomeSectionKind.UNREAD && size == SectionSize.SMALL)

internal val HomeSection.name: String @Composable @ReadOnlyComposable get() = title ?: stringResource(kind.label)

/** The space at both sides of Home. */
internal val HomeEdge = 12.dp

@Composable
private fun MiniSection(section: HomeSection, categories: List<Category>, options: PreviewOptions, focus: HomeSectionKind?, modifier: Modifier) {
    val outline = if (focus == section.kind) Modifier.border(2.dp, AppTheme.colors.accent, AppTheme.shapes.card) else Modifier
    val row = modifier.part(section.kind)
    val place = modifier.padding(horizontal = HomeEdge).part(section.kind)
    when (section.kind) {
        HomeSectionKind.CODE_TICKET -> CodeTicket(
            stringResource(R.string.look_s_code_for), options.listCode(), stringResource(R.string.look_s_code_meta), {}, place, timeLeft = 0.7f,
            color = section.colour?.let(::Color) ?: Color.Unspecified,
            size = when (section.size) {
                SectionSize.SMALL -> TicketSize.Small
                SectionSize.MEDIUM -> TicketSize.Medium
                SectionSize.LARGE -> TicketSize.Large
            },
        )
        HomeSectionKind.PINNED -> Pinned(section, options, row, outline)
        HomeSectionKind.UNREAD -> if (section.size == SectionSize.SMALL) Row(row.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = HomeEdge), Arrangement.spacedBy(8.dp)) {
            for (category in categories) {
                val unread = Samples.inbox.filter { category.id == CategoryId.ALL || it.category == category.id }.sumOf { it.unread }
                if (unread > 0 && !category.hidden) ChoiceChip("${category.label()}  $unread", false, {}, icon = category.icon)
            }
        } else AppCard(place.then(outline)) {
            val rows = Samples.inbox.take(if (section.size == SectionSize.MEDIUM) section.count.coerceAtMost(3) else section.count)
            SectionBand("${section.name}  ${rows.size}", action = stringResource(DesignR.string.common_mark_all_read))
            rows.forEachIndexed { i, sample -> SampleRow(sample.copy(unread = sample.unread.coerceAtLeast(1)), options, {}, divider = i > 0) }
        }
        HomeSectionKind.SHORTCUTS -> MiniShortcuts(section, place.then(outline))
        else -> CardStack(section, options, focus, place)
    }
}

@Composable
private fun Pinned(section: HomeSection, options: PreviewOptions, modifier: Modifier, outline: Modifier) {
    val pinned = Samples.pinned.take(section.count)
    val type = AppTheme.type
    when (section.size) {
        SectionSize.SMALL -> Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp).then(outline), Arrangement.spacedBy(2.dp)) {
            for (sample in pinned) Column(Modifier.width(74.dp).padding(vertical = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                SamplePicture(sample, size = 54.dp)
                AppText(stringResource(sample.name).let { if (sample.icon == null) it.substringBefore(' ') else it }, Modifier.padding(horizontal = 3.dp), type.buttonSmall, maxLines = 1, align = TextAlign.Center)
            }
        }
        SectionSize.MEDIUM -> SampleRows(pinned, options, modifier.padding(horizontal = HomeEdge).then(outline), section.title ?: stringResource(DesignR.string.common_pinned)) {}
        SectionSize.LARGE -> Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = HomeEdge), Arrangement.spacedBy(10.dp)) {
            for (sample in pinned) Column(Modifier.width(196.dp).cardSurface().then(outline).padding(14.dp), Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    SamplePicture(sample, size = 40.dp)
                    Column(Modifier.weight(1f)) {
                        AppText(stringResource(sample.name), style = type.bodyStrong, maxLines = 1)
                        AppText(options.rowTime(sample), style = type.meta, color = AppTheme.colors.inkSoft, maxLines = 1)
                    }
                    UnreadBadge(sample.unread)
                }
                AppText(stringResource(sample.text), Modifier.heightIn(min = 38.dp), type.snippet, AppTheme.colors.inkSoft, maxLines = 2)
            }
        }
    }
}

/** Icons alone, icons with names, or two columns of rows. */
@Composable
private fun MiniShortcuts(section: HomeSection, modifier: Modifier) {
    val colors = AppTheme.colors
    val tint = section.colour?.let { colors.tones(Color(it)).ink } ?: colors.inkSoft
    val columns = if (section.size == SectionSize.LARGE) 2 else 4
    AppCard(modifier) {
        Column(Modifier.padding(if (section.size == SectionSize.SMALL) 2.dp else 6.dp)) {
            for (line in HomeShortcut.entries.take(section.count).chunked(columns)) Row(Modifier.fillMaxWidth()) {
                for (shortcut in line) {
                    val (icon, name) = shortcut.look
                    when (section.size) {
                        SectionSize.SMALL -> Box(Modifier.weight(1f).heightIn(min = 48.dp), Alignment.Center) { AppIcon(icon, size = 22.dp, tint = tint) }
                        SectionSize.MEDIUM -> Column(Modifier.weight(1f).heightIn(min = 76.dp).padding(vertical = 8.dp, horizontal = 2.dp), Arrangement.spacedBy(5.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                            AppIcon(icon, size = 22.dp, tint = tint)
                            AppText(stringResource(name), style = AppTheme.type.nav, color = colors.inkSoft, maxLines = 2, align = TextAlign.Center)
                        }
                        SectionSize.LARGE -> Row(Modifier.weight(1f).heightIn(min = 54.dp).padding(horizontal = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            AppIcon(icon, size = 21.dp, tint = tint)
                            AppText(stringResource(name), Modifier.weight(1f), AppTheme.type.value, maxLines = 2)
                        }
                    }
                }
                repeat(columns - line.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

private val HomeShortcut.look: Pair<ImageVector, Int>
    get() = when (this) {
        HomeShortcut.NEW_MESSAGE -> LineIcons.Pencil to DesignR.string.common_new_message
        HomeShortcut.SEARCH -> LineIcons.Search to DesignR.string.common_search
        HomeShortcut.STARRED -> LineIcons.Star to DesignR.string.common_starred_list
        HomeShortcut.ARCHIVE -> LineIcons.Archive to DesignR.string.common_archive_place
        HomeShortcut.BIN -> LineIcons.Trash to DesignR.string.common_bin
        HomeShortcut.SCHEDULED -> LineIcons.Clock to DesignR.string.common_scheduled_list
        HomeShortcut.NEW_REMINDER -> LineIcons.Bell to DesignR.string.common_new_reminder
        HomeShortcut.MARK_ALL_READ -> LineIcons.MailOpen to DesignR.string.common_mark_all_read
    }
