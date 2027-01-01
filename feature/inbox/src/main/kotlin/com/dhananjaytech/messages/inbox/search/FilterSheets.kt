package com.dhananjaytech.messages.inbox.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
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
import com.dhananjaytech.messages.design.component.ChoiceChip
import com.dhananjaytech.messages.design.component.GroupTitle
import com.dhananjaytech.messages.design.component.SearchField
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.SolidTile
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.inbox.R
import com.dhananjaytech.messages.inbox.home.TabGrid
import com.dhananjaytech.messages.inbox.home.TabUi
import com.dhananjaytech.messages.inbox.row.LocalLocks
import com.dhananjaytech.messages.inbox.row.PictureTile
import com.dhananjaytech.messages.inbox.text.Words
import com.dhananjaytech.messages.inbox.text.text
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimFilter
import java.time.LocalDate

@Composable
internal fun PersonSheet(model: SearchModel, onDismiss: () -> Unit) {
    val people by model.people.collectAsStateWithLifecycle()
    var name by rememberSaveable { mutableStateOf("") }
    AppSheet({ model.ask(""); onDismiss() }, title = stringResource(R.string.inbox_filter_person), scrolls = false) { closer ->
        SearchField(name, { name = it; model.ask(it) }, stringResource(DesignR.string.common_name_or_number), Modifier.fillMaxWidth().padding(bottom = 10.dp))
        AppCard(Modifier.weight(1f, fill = false)) {
            LazyColumn {
                items(people.size, { people[it].row.id.value }) { n ->
                    val person = people[n]
                    val row = LocalLocks.current.row(person.row)
                    SettingRow(row.title, leading = { PictureTile(row.picture, 36.dp) }, divider = n > 0, arrow = false, onClick = { model.change { it.copy(person = PersonFilter(row.id, row.title, person.groupKey)) }; closer.close { } })
                }
                if (people.isEmpty()) item { AppText(stringResource(DesignR.string.common_nothing_found), Modifier.padding(18.dp), AppTheme.type.body, AppTheme.colors.inkSoft) }
            }
        }
    }
}

@Composable
internal fun AmountRange.label(): String = when {
    from == null && to != null -> stringResource(R.string.inbox_under, Money(to * 100).text())
    to == null && from != null -> stringResource(R.string.inbox_over, Money(from * 100).text())
    from != null && to != null -> stringResource(R.string.inbox_range, Money(from * 100).text(), Money(to * 100).text())
    else -> stringResource(DesignR.string.common_amount)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AmountSheet(now: AmountRange?, onPick: (AmountRange?) -> Unit, onDismiss: () -> Unit) {
    var from by rememberSaveable { mutableStateOf(now?.from?.toString().orEmpty()) }
    var to by rememberSaveable { mutableStateOf(now?.to?.toString().orEmpty()) }
    AppSheet(onDismiss, title = stringResource(DesignR.string.common_amount)) { closer ->
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            amountChoices.forEach { range -> ChoiceChip(range.label(), now == range, { onPick(range); closer.close { } }) }
        }
        val low = from.toLongOrNull()
        val high = to.toLongOrNull()
        val wrong = low != null && high != null && low > high
        val apply = { if (!wrong) { onPick(AmountRange(low, high).takeIf { low != null || high != null }); closer.close { } } }
        Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(10.dp)) {
            val rupee = @Composable { AppText("₹", style = AppTheme.type.field, color = AppTheme.colors.inkSoft) }
            AppTextField(from, { from = it.filter(Char::isDigit).take(9) }, stringResource(R.string.inbox_from), Modifier.weight(1f), error = wrong, keyboard = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next), leading = rupee)
            AppTextField(to, { to = it.filter(Char::isDigit).take(9) }, stringResource(R.string.inbox_to), Modifier.weight(1f), error = wrong, keyboard = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), actions = KeyboardActions(onDone = { apply() }), leading = rupee)
        }
        AppButton(stringResource(R.string.inbox_show_messages), apply, Modifier.fillMaxWidth().padding(top = 14.dp), enabled = !wrong && (low != null || high != null))
    }
}

@Composable
internal fun DayRange.label(today: LocalDate, words: Words): String {
    val (days, months) = remember(today) { dayChoices(today) }
    return when (this) {
        days[0] -> stringResource(DesignR.string.common_today)
        days[1] -> stringResource(R.string.inbox_last_7)
        days[2] -> stringResource(R.string.inbox_last_30)
        else -> months.firstOrNull { it.range() == this }?.let { words.month(it.atDay(1), today) } ?: stringResource(R.string.inbox_range, words.day(from, today), words.day(to, today))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DateSheet(now: DayRange?, today: LocalDate, words: Words, onPick: (DayRange) -> Unit, onDismiss: () -> Unit) {
    val (days, months) = remember(today) { dayChoices(today) }
    AppSheet(onDismiss, title = stringResource(DesignR.string.common_date)) { closer ->
        @Composable
        fun chips(ranges: List<DayRange>) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ranges.forEach { range -> ChoiceChip(range.label(today, words), now == range, { onPick(range); closer.close { } }) }
        }
        chips(days)
        GroupTitle(stringResource(R.string.inbox_months))
        chips(months.map { it.range() })
    }
}

@Composable
internal fun SimSheet(sims: List<Sim>, now: SimFilter, onPick: (SimFilter) -> Unit, onDismiss: () -> Unit) {
    AppSheet(onDismiss, title = stringResource(DesignR.string.common_sim)) { closer ->
        AppCard {
            sims.forEachIndexed { n, sim ->
                SettingRow(
                    sim.label ?: sim.carrier, leading = { SolidTile(LineIcons.Sim.ref, color = Color(sim.colour)) }, divider = n > 0, arrow = false,
                    trailing = if (now == SimFilter.One(sim.id)) ({ AppIcon(LineIcons.Check, tint = AppTheme.colors.accentTone) }) else null, onClick = { onPick(SimFilter.One(sim.id)); closer.close { } },
                )
            }
            SettingRow(stringResource(R.string.inbox_unknown_sim), leading = { SolidTile(LineIcons.Sim.ref, color = TileTint.Grey) }, divider = sims.isNotEmpty(), arrow = false,
                trailing = if (now == SimFilter.Unknown) ({ AppIcon(LineIcons.Check, tint = AppTheme.colors.accentTone) }) else null, onClick = { onPick(SimFilter.Unknown); closer.close { } })
        }
    }
}

@Composable
internal fun CategorySheet(tabs: List<TabUi>, now: CategoryId?, onPick: (CategoryId) -> Unit, onDismiss: () -> Unit) {
    AppSheet(onDismiss, title = stringResource(DesignR.string.common_category)) { closer -> TabGrid(tabs, now, counts = false) { tab -> onPick(tab.id); closer.close { } } }
}
