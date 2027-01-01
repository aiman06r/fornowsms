package com.dhananjaytech.messages.look.preview

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.CategoryRail
import com.dhananjaytech.messages.design.component.CodeTicket
import com.dhananjaytech.messages.design.component.RailTab
import com.dhananjaytech.messages.design.component.SectionBand
import com.dhananjaytech.messages.design.component.cardSlice
import com.dhananjaytech.messages.design.icon.icon
import com.dhananjaytech.messages.design.icon.label
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.settings.TabStyle

/** The tabs as the user has them now, over invented messages. */
@Composable
internal fun railTabs(categories: List<Category>, options: PreviewOptions): List<RailTab> {
    val accent = AppTheme.colors.accentTone
    return categories.filter { !it.hidden }.map { category ->
        railTab(category, category.label(), options, if (category.id == CategoryId.ALL) accent else Color(category.colour))
    }
}

/** One tab as the user has them: with its name, its icon or both. */
internal fun railTab(category: Category, name: String, options: PreviewOptions, colour: Color): RailTab {
    val inbox = options.settings.screens.inbox
    return RailTab(
        category.id.value,
        if (inbox.tabStyle == TabStyle.ICON) "" else name,
        colour,
        // Like in the inbox: "All" needs no picture beside its name, and the bottom bar already counts all messages.
        category.icon.takeIf { inbox.tabStyle == TabStyle.ICON || (inbox.tabStyle == TabStyle.ICON_AND_TEXT && category.id != CategoryId.ALL) },
        if (inbox.unreadCountOnTabs && category.id != CategoryId.ALL) Samples.inbox.filter { it.category == category.id }.sumOf { it.unread } else 0,
    )
}

@Composable
internal fun InboxSample(categories: List<Category>, options: PreviewOptions, onOpen: (Sample) -> Unit, modifier: Modifier = Modifier, compact: Boolean = false) {
    val tabs = if (compact) emptyList() else railTabs(categories, options)
    var at by rememberSaveable { mutableStateOf(CategoryId.ALL.value) }
    val index = tabs.indexOfFirst { it.id == at }.coerceAtLeast(0)
    val position = animateFloatAsState(index.toFloat(), AppTheme.motion.spring(Springs.Settle), label = "tab")
    val rows = Samples.inbox.filter { tabs.getOrNull(index)?.id.let { id -> id == CategoryId.ALL.value || id == it.category.value } }
    Column(modifier.homePhoto(options.settings)) {
        val bottom = options.settings.screens.inbox.tabsAtBottom
        val rail = @Composable { if (tabs.isNotEmpty()) CategoryRail(tabs, { position.value }, { at = tabs[it].id }, Modifier.fillMaxWidth()) }
        if (!bottom) rail()
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 20.dp)) {
            val today = stringResource(DesignR.string.common_today).takeIf { !compact && options.settings.screens.inbox.dayHeadings }
            SampleRows(rows.ifEmpty { listOf(Samples.School) }, options, Modifier.padding(top = 8.dp), today, onOpen)
        }
        if (bottom) rail()
    }
}

/** Rows in one card, in cards of their own or in none, under a [heading] like in the inbox. */
@Composable
internal fun SampleRows(rows: List<Sample>, options: PreviewOptions, modifier: Modifier = Modifier, heading: String? = null, onOpen: (Sample) -> Unit) = Column(modifier.fillMaxWidth()) {
    if (heading != null) SectionBand(heading, Modifier.cardSlice(first = true, last = false, band = true)) {}
    rows.forEachIndexed { i, sample ->
        key(sample.name) { SampleRow(sample, options, { onOpen(sample) }, Modifier.cardSlice(i == 0 && heading == null, i == rows.lastIndex), divider = i > 0) }
    }
}

@Composable
internal fun CodeSample(options: PreviewOptions, onOpen: (Sample) -> Unit, modifier: Modifier = Modifier) {
    var copied by rememberSaveable { mutableStateOf(false) }
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 14.dp)) {
        if (options.settings.ticketShown) CodeTicket(
            purpose = stringResource(R.string.look_s_code_for), code = options.listCode(),
            meta = stringResource(R.string.look_s_code_meta), onCopy = { copied = !copied },
            modifier = Modifier.part(Part.TICKET).padding(bottom = 12.dp), timeLeft = 0.7f, copied = copied, onOpen = { onOpen(Samples.Code) },
        )
        SampleRows(listOf(Samples.Code, Samples.Spent), options, onOpen = onOpen)
    }
}
