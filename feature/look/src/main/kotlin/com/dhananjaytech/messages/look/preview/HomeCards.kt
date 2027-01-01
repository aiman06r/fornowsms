package com.dhananjaytech.messages.look.preview

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.RouteLine
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.StepLine
import com.dhananjaytech.messages.design.component.cardSurface
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rowDivider
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.model.settings.HomeSection
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.SectionSize

/** An invented bill, trip, parcel, reminder or account, as Home shows it. */
@Immutable
private class HomeCard(
    @param:StringRes val title: Int,
    val sub: @Composable (PreviewOptions) -> String,
    val sample: Sample,
    /** The text of its button. */
    @param:StringRes val button: Int? = null,
    /** The seat. */
    @param:StringRes val seat: Int? = null,
    /** The large figure. */
    @param:StringRes val figure: Int? = null,
    /** The line under the name of the large card, where the figure already says the sum. */
    val more: @Composable (PreviewOptions) -> String = sub,
)

private fun text(@StringRes id: Int): @Composable (PreviewOptions) -> String = { stringResource(id) }

private val Power = HomeCard(R.string.look_s_power, text(R.string.look_s_power_due), Samples.Bill, DesignR.string.common_mark_paid, figure = R.string.look_s_power_sum, more = text(R.string.look_s_power_more))
private val Phone = HomeCard(R.string.look_s_phone_bill, text(R.string.look_s_phone_due), Samples.Bill, DesignR.string.common_mark_paid, figure = R.string.look_s_phone_sum, more = text(R.string.look_s_phone_more))
private val Trip = HomeCard(R.string.look_s_trip, { stringResource(R.string.look_s_trip_when, it.time(400)) }, Samples.Train, seat = R.string.look_s_seat)
private val Parcel = HomeCard(R.string.look_s_parcel, text(DesignR.string.common_today), Samples.Parcel)
private val Call = HomeCard(R.string.look_s_call, { it.time(735) }, Samples.Aai, DesignR.string.common_mark_done)
private val Meeting = HomeCard(R.string.look_s_school, { stringResource(R.string.look_s_meeting_when, it.time(600)) }, Samples.School, DesignR.string.common_mark_done)
private val Account = HomeCard(R.string.look_s_bank, text(R.string.look_s_balance), Samples.Salary, figure = R.string.look_s_balance, more = { stringResource(DesignR.string.common_as_of, it.time(560)) })
private val Savings = HomeCard(R.string.look_s_bank_2, text(R.string.look_s_balance_2), Samples.Salary, figure = R.string.look_s_balance_2, more = { stringResource(DesignR.string.common_as_of, it.time(380)) })

private val HomeSection.cards: List<HomeCard>
    get() = when (kind) {
        HomeSectionKind.BILLS -> listOf(Power, Phone)
        HomeSectionKind.TRIPS -> listOf(Trip)
        HomeSectionKind.PARCELS -> listOf(Parcel)
        HomeSectionKind.REMINDERS -> listOf(Call, Meeting)
        else -> listOf(Account, Savings)
    }.let { some -> List(count) { some[it % some.size] } }

internal val HomeSectionKind.isCards: Boolean
    get() = this in setOf(HomeSectionKind.BILLS, HomeSectionKind.TRIPS, HomeSectionKind.PARCELS, HomeSectionKind.REMINDERS, HomeSectionKind.BALANCES)

/** What stands on one line of Home: the cards of several sections in one strip, or one section. */
internal fun linesOf(sections: List<HomeSection>, oneRow: Boolean): List<List<HomeSection>> {
    val lines = mutableListOf<MutableList<HomeSection>>()
    fun HomeSection.strips() = oneRow && kind.isCards && size != SectionSize.LARGE
    for (section in sections) {
        val last = lines.lastOrNull()
        if (last != null && last.last().strips() && section.strips()) last += section else lines += mutableListOf(section)
    }
    return lines
}

/** Small and medium cards of all [sections] side by side. */
@Composable
internal fun CardStrip(sections: List<HomeSection>, options: PreviewOptions, focus: HomeSectionKind?, modifier: Modifier = Modifier) {
    val scroll = rememberScrollState()
    val places = remember { mutableStateMapOf<HomeSectionKind, Int>() }
    val motion = AppTheme.motion
    LaunchedEffect(focus, sections) {
        val x = places[focus ?: return@LaunchedEffect] ?: return@LaunchedEffect
        if (motion.full) scroll.animateScrollTo(x) else scroll.scrollTo(x)
    }
    Row(modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = HomeEdge), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        for (section in sections) {
            Row(
                Modifier.part(section.kind).onGloballyPositioned { places[section.kind] = it.positionInParent().x.toInt() }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
            ) {
                OwnTitle(section, Modifier.widthIn(max = 120.dp))
                for (card in section.cards) Row(
                    Modifier.homeCard(section, focus).heightIn(min = 56.dp).widthIn(max = 300.dp).padding(start = 11.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
                    Arrangement.spacedBy(11.dp), Alignment.CenterVertically,
                ) {
                    Picture(card, 32.dp)
                    Words(card, options, Modifier.weight(1f, fill = false))
                    if (section.size != SectionSize.SMALL) End(card)
                }
            }
        }
    }
}

/** The cards of one section under each other: compact rows, a card each, two columns, or large cards. */
@Composable
internal fun CardStack(section: HomeSection, options: PreviewOptions, focus: HomeSectionKind?, modifier: Modifier = Modifier) = Column(modifier, Arrangement.spacedBy(8.dp)) {
    OwnTitle(section, Modifier.padding(start = 6.dp))
    when {
        section.size == SectionSize.LARGE -> section.cards.forEach { LargeCard(it, section, options, focus) }
        options.settings.home.columns > 1 && !AppTheme.bigText -> section.cards.chunked(2).forEach { pair ->
            // A card without a neighbour takes the whole width.
            if (pair.size == 1) RowCard(pair[0], section, options, focus) else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (card in pair) Column(Modifier.weight(1f).homeCard(section, focus).heightIn(min = 76.dp).padding(12.dp), Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Picture(card, 32.dp)
                        Words(card, options, Modifier.weight(1f), lines = 2)
                    }
                    if (section.size != SectionSize.SMALL) End(card)
                }
            }
        }
        section.size == SectionSize.SMALL -> AppCard(edge = section.edge(focus)) {
            section.cards.forEachIndexed { i, card ->
                Row(Modifier.fillMaxWidth().rowDivider(i > 0, 54.dp).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Picture(card, 28.dp)
                    AppText(stringResource(card.title), Modifier.weight(1f), maxLines = 1)
                    AppText(card.sub(options), style = AppTheme.type.meta, color = AppTheme.colors.inkSoft, maxLines = 1)
                }
            }
        }
        else -> for (card in section.cards) RowCard(card, section, options, focus)
    }
}

@Composable
private fun RowCard(card: HomeCard, section: HomeSection, options: PreviewOptions, focus: HomeSectionKind?) = Row(
    Modifier.fillMaxWidth().homeCard(section, focus).heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Picture(card, 40.dp)
    Words(card, options, Modifier.weight(1f), lines = 2)
    End(card)
}

@Composable
private fun LargeCard(card: HomeCard, section: HomeSection, options: PreviewOptions, focus: HomeSectionKind?) {
    val type = AppTheme.type
    Column(Modifier.fillMaxWidth().homeCard(section, focus).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Picture(card, 44.dp)
            Column(Modifier.weight(1f)) {
                AppText(stringResource(card.title), style = type.bodyStrong)
                AppText(card.more(options), style = type.value, color = AppTheme.colors.inkSoft)
            }
            if (card.seat != null) AppText(stringResource(card.seat), style = type.amount)
        }
        when {
            card === Trip -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                AppText(options.time(400), style = type.figureSmall)
                RouteLine(LineIcons.Train, section.colour?.let(::Color) ?: card.sample.colour, Modifier.weight(1f))
                AppText(options.time(605), style = type.figureSmall)
            }
            card === Parcel -> StepLine(
                listOf(DesignR.string.common_parcel_ordered, DesignR.string.common_parcel_shipped, DesignR.string.common_parcel_out, DesignR.string.common_parcel_delivered).map { stringResource(it) }, 2, rider = card.sample.icon,
            )
            card.figure != null -> AppText(stringResource(card.figure), style = type.figure, maxLines = 1)
        }
        if (card.button != null) AppButton(stringResource(card.button), {}, Modifier.fillMaxWidth(), ButtonKind.Soft)
    }
}

@Composable
private fun Picture(card: HomeCard, size: Dp) =
    if (card.sample.icon == null) IconTile(LineIcons.Bell.ref, color = AppTheme.colors.accentTone, size = size)
    else IconTile(card.sample.icon, color = card.sample.colour, size = size)

@Composable
private fun Words(card: HomeCard, options: PreviewOptions, modifier: Modifier, lines: Int = 1) = Column(modifier) {
    AppText(stringResource(card.title), style = AppTheme.type.cardTitle, maxLines = 1)
    AppText(card.sub(options), style = AppTheme.type.meta, color = AppTheme.colors.inkSoft, maxLines = lines)
}

/** The one useful thing of a card. */
@Composable
private fun End(card: HomeCard) = when {
    card.button != null -> SmallButton(stringResource(card.button), {})
    card.seat != null -> AppText(stringResource(card.seat), style = AppTheme.type.amount, maxLines = 1)
    else -> Unit
}

/** Sections have no heading until the user writes one. */
@Composable
private fun OwnTitle(section: HomeSection, modifier: Modifier) {
    val colors = AppTheme.colors
    if (section.title != null) AppText(section.title.orEmpty(), { section.colour?.let { colors.tones(Color(it)).ink } ?: colors.inkSoft }, modifier, AppTheme.type.section, maxLines = 2)
}

@Composable
private fun HomeSection.edge(focus: HomeSectionKind?): Color =
    if (focus == kind) AppTheme.colors.accent else colour?.let { AppTheme.colors.tones(Color(it)).line } ?: Color.Unspecified

@Composable
private fun Modifier.homeCard(section: HomeSection, focus: HomeSectionKind?): Modifier = cardSurface(AppTheme.shapes.card, edge = section.edge(focus))
