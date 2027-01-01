package com.dhananjaytech.messages.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.ChoiceChip
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.design.icon.icon
import com.dhananjaytech.messages.design.icon.label
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.settings.CleanUpRule
import com.dhananjaytech.messages.model.settings.OtpAutoDelete
import kotlinx.coroutines.flow.emptyFlow

private val AGES = listOf(7, 30, 90, 180, 365)
/** Money and bills are needed for the tax and for complaints, so they stay for at least a year. The tabs of spending categories hold payments too. */
private fun agesFor(category: CategoryId) = if (category == CategoryId.MONEY || category == CategoryId.BILLS || category.value.startsWith("spend-")) listOf(365) else AGES

/** What people write is never deleted by a rule. */
private val Category.mayBeCleaned get() = holdsMessages && id != CategoryId.PERSONAL

private val BIN_DAYS = listOf(7, 15, 30, 60)

@Composable
internal fun CleanUpPage(graph: AppGraph, back: () -> Unit, modifier: Modifier, openBin: (() -> Unit)?) {
    val page = rememberPageState(graph)
    val settings = graph.settingsNow()
    val categories by graph.categories.categories.collectAsStateWithLifecycle(emptyList())
    var editing by remember { mutableStateOf<CleanUpRule?>(null) }
    var binOff by remember { mutableStateOf(false) }
    val rules = settings.cleanUp.rules
    val binned by remember(graph) { graph.conversations.count(ConversationFilter(Folder.BIN)) }.collectAsStateWithLifecycle(0)
    fun rules(edit: (List<CleanUpRule>) -> List<CleanUpRule>) = page.change { it.copy(cleanUp = it.cleanUp.copy(rules = edit(it.cleanUp.rules))) }

    SettingsPage(stringResource(R.string.settings_clean_up), back, modifier, page.toast) {
        ChoiceCard(
            stringResource(R.string.settings_codes_after), OtpAutoDelete.entries - OtpAutoDelete.NEVER + OtpAutoDelete.NEVER, settings.otp.autoDelete,
            { it.title() }, { pick -> page.change { it.copy(otp = it.otp.copy(autoDelete = pick)) } },
        )
        AppCard {
            SwitchRow(
                LineIcons.Tag.ref, stringResource(R.string.settings_offers_expired), settings.cleanUp.deleteExpiredOffers,
                { on -> page.change { it.copy(cleanUp = it.cleanUp.copy(deleteExpiredOffers = on)) } }, TileTint.Pink, first = true,
            )
            rules.forEach { rule ->
                val category = categories.firstOrNull { it.id == rule.category }
                LinkRow(
                    category?.icon ?: LineIcons.Trash.ref, category?.label() ?: rule.category.value, { editing = rule },
                    if (rule.on) after(rule.olderThanDays) else stringResource(DesignR.string.common_off),
                    category?.let { Color(it.colour) } ?: TileTint.Grey,
                )
            }
            val used = rules.map { it.category }.toSet()
            val free = categories.filter { it.mayBeCleaned && it.id !in used }
            val next = free.firstOrNull { it.id == CategoryId.OFFERS } ?: free.firstOrNull()
            if (next != null) LinkRow(LineIcons.Plus.ref, stringResource(R.string.settings_rule_add), {
                val ages = agesFor(next.id)
                editing = CleanUpRule("rule-${graph.clock.now()}", next.id, 30.takeIf { it in ages } ?: ages.first())
            }, color = TileTint.Grey)
        }
        if (rules.any { it.on } || settings.cleanUp.deleteExpiredOffers) {
            var refresh by remember { mutableStateOf(0) }
            val found = key(graph, settings.cleanUp, refresh) {
                remember { graph.cleanUp.preview(settings.cleanUp) }.collectAsStateWithLifecycle(0).value
            }
            AppButton(
                if (found == 0) stringResource(R.string.settings_run_now) else stringResource(R.string.settings_run_now_count, count(found)),
                { page.finish { if (graph.cleanUp.runNow(found) == 0) refresh++ } }, Modifier.fillMaxWidth(), ButtonKind.Soft, LineIcons.Trash, enabled = found > 0,
            )
        }
        val days = settings.bin.keepDays
        Note(if (settings.bin.on) pluralStringResource(R.plurals.settings_clean_note, days, days) else stringResource(R.string.settings_clean_note_no_bin))
        AppCard {
            SwitchRow(TileIcon.DeletedTransaction.ref, stringResource(DesignR.string.common_recycle_bin), settings.bin.on, { on -> if (on) page.change { it.copy(bin = it.bin.copy(on = true)) } else binOff = true }, first = true)
            Unfold(settings.bin.on) {
                Choice(
                    stringResource(R.string.settings_bin_days), (BIN_DAYS + settings.bin.keepDays).distinct().sorted(), settings.bin.keepDays, { it.toString() },
                    { days -> page.change { it.copy(bin = it.bin.copy(keepDays = days)) } },
                )
            }
            if (openBin != null) LinkRow(LineIcons.Trash.ref, stringResource(R.string.settings_bin_open), openBin, binned.takeIf { it > 0 }?.let { count(it) }, TileTint.Red)
        }
    }

    if (binOff) AppDialog(
        stringResource(R.string.settings_bin_off_ask), { binOff = false }, stringResource(R.string.settings_turn_off),
        { binOff = false; page.change { it.copy(bin = it.bin.copy(on = false)) } },
        text = stringResource(R.string.settings_bin_off_what), cancel = stringResource(DesignR.string.common_cancel), danger = true,
    )
    editing?.let { start ->
        val saved = rules.any { it.id == start.id }
        val taken = rules.filter { it.id != start.id }.map { it.category }.toSet()
        AppSheet({ editing = null }, title = stringResource(if (saved) R.string.settings_rule_edit else R.string.settings_rule_add)) { closer ->
            RuleEditor(
                graph, start, categories.filter { it.mayBeCleaned && it.id !in taken }, saved, settings.bin.on,
                onSave = { rule -> rules { list -> if (list.any { it.id == rule.id }) list.map { if (it.id == rule.id) rule else it } else list + rule }; closer.close { } },
                onDelete = { rules { list -> list.filter { it.id != start.id } }; closer.close { } },
            )
        }
    }
}

@Composable
internal fun RuleEditor(graph: AppGraph, start: CleanUpRule, categories: List<Category>, saved: Boolean, bin: Boolean, onSave: (CleanUpRule) -> Unit, onDelete: () -> Unit) {
    var rule by remember(start.id) { mutableStateOf(start) }
    var asking by remember { mutableStateOf(false) }
    val ages = agesFor(rule.category)
    val matches = key(graph, rule.category, rule.olderThanDays, categories.isEmpty()) {
        remember { if (categories.isEmpty()) emptyFlow() else graph.cleanUp.preview(rule) }.collectAsStateWithLifecycle(null).value
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            categories.forEach { ChoiceChip(it.label(), it.id == rule.category, { rule = rule.copy(category = it.id, olderThanDays = rule.olderThanDays.takeIf { days -> days in agesFor(it.id) } ?: agesFor(it.id).last()) }, icon = it.icon) }
        }
        ControlLabel(stringResource(R.string.settings_older_than), Modifier.padding(top = 6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ages.forEach { days -> ChoiceChip(age(days), days == rule.olderThanDays, { rule = rule.copy(olderThanDays = days) }) }
        }
        AppText(
            matches?.let { pluralStringResource(R.plurals.settings_rule_count, it, count(it)) } ?: " ",
            Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, AppTheme.type.bodyStrong,
        )
        if (saved) AppCard { SwitchRow(LineIcons.Clock.ref, stringResource(R.string.settings_rule_on), rule.on, { rule = rule.copy(on = it) }, first = true) }
        AppButton(stringResource(DesignR.string.common_save), { if (rule.on && (matches ?: 0) > 0) asking = true else onSave(rule) }, Modifier.fillMaxWidth(), enabled = matches != null && categories.any { it.id == rule.category } && (ages === AGES || rule.olderThanDays in ages))
        if (saved) AppButton(stringResource(R.string.settings_rule_delete), onDelete, Modifier.fillMaxWidth(), ButtonKind.Quiet)
    }
    val found = matches ?: 0
    if (asking) AppDialog(
        pluralStringResource(if (bin) R.plurals.settings_rule_ask else R.plurals.settings_rule_ask_no_bin, found, count(found)), { asking = false }, stringResource(DesignR.string.common_save),
        { asking = false; onSave(rule) }, cancel = stringResource(DesignR.string.common_cancel), danger = !bin,
    )
}

@Composable
private fun age(days: Int): String =
    if (days >= 365) pluralStringResource(R.plurals.settings_years, days / 365, days / 365) else pluralStringResource(R.plurals.settings_days, days, days)

/** The whole sentence is one text, because "after" changes the form of the number's word in most languages. */
@Composable
private fun after(days: Int): String =
    if (days >= 365) pluralStringResource(R.plurals.settings_after_years, days / 365, days / 365) else pluralStringResource(R.plurals.settings_after_days, days, days)

@Composable
private fun OtpAutoDelete.title(): String {
    val hours = hours ?: return stringResource(DesignR.string.common_never)
    return if (hours <= 24) pluralStringResource(R.plurals.settings_hours, hours, hours) else pluralStringResource(R.plurals.settings_days, hours / 24, hours / 24)
}
