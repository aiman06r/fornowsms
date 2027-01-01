package com.dhananjaytech.messages.look.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.AppTextField
import com.dhananjaytech.messages.design.component.AppToggle
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.CategoryRail
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.TextAction
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.categoryIcon
import com.dhananjaytech.messages.design.icon.label
import com.dhananjaytech.messages.design.phone.TellWhenFull
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.toSpec
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.look.common.CategoryColours
import com.dhananjaytech.messages.look.common.Choice
import com.dhananjaytech.messages.look.common.ColourActions
import com.dhananjaytech.messages.look.common.ColourRow
import com.dhananjaytech.messages.look.common.ControlCard
import com.dhananjaytech.messages.look.common.GroupHead
import com.dhananjaytech.messages.look.common.SettingsPage
import com.dhananjaytech.messages.look.common.Tiles
import com.dhananjaytech.messages.look.preview.SampleRows
import com.dhananjaytech.messages.look.preview.Samples
import com.dhananjaytech.messages.look.preview.previewOptions
import com.dhananjaytech.messages.look.preview.railTab
import com.dhananjaytech.messages.look.preview.style
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryOrigin
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.hasCode
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.ListDensity
import com.dhananjaytech.messages.model.withCovered
import com.dhananjaytech.messages.model.withCoveredCode
import com.dhananjaytech.messages.model.withoutAmounts

@Composable
internal fun CategoryPage(graph: AppGraph, categoryId: CategoryId?, back: () -> Unit, modifier: Modifier) {
    val model = viewModel(key = "category-${categoryId?.value}") { CategoryModel(graph, categoryId) }
    val sims by graph.sims.sims.collectAsStateWithLifecycle()
    val toast = rememberToastState()
    TellWhenFull(model.writes, toast)
    var leaving by rememberSaveable { mutableStateOf(false) }
    val leave = { if (model.changed && !model.gone) leaving = true else back() }
    BackHandler(model.changed && !model.gone) { leaving = true }

    SettingsPage(stringResource(if (model.isNew) R.string.look_new_category else DesignR.string.common_category), leave, toast, modifier) {
        when {
            model.gone -> EmptyState(stringResource(R.string.look_category_gone), LineIcons.Tag.ref)
            !model.loading -> Form(graph, model, sims, back)
        }
    }

    if (leaving) AppDialog(
        stringResource(R.string.look_discard_title), { leaving = false }, stringResource(R.string.look_discard), { leaving = false; back() },
        cancel = stringResource(R.string.look_keep_editing), danger = true,
    )
}

@Composable
private fun Form(graph: AppGraph, model: CategoryModel, sims: List<Sim>, back: () -> Unit) {
    val category = model.category
    val builtInName = category.copy(name = null).takeIf { category.origin != CategoryOrigin.OWN }?.label()
    val taken = model.others.map { it.label() }.any { it.equals(category.name?.trim(), ignoreCase = true) }
    CategorySample(graph, model, category.name?.trim()?.ifEmpty { null } ?: builtInName ?: stringResource(R.string.look_new_category))
    AppTextField(
        category.name.orEmpty(), { model.edit(name = it.take(24)) }, builtInName ?: stringResource(DesignR.string.common_name), Modifier.fillMaxWidth().padding(vertical = 12.dp),
        error = taken, keyboard = KeyboardOptions(KeyboardCapitalization.Sentences),
    )
    if (taken) AppText(
        stringResource(R.string.look_name_taken), Modifier.padding(start = 14.dp, bottom = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
        AppTheme.type.value, AppTheme.colors.error,
    )
    ControlCard(stringResource(R.string.look_colour)) {
        ColourRow(CategoryColours, category.colour, ColourActions({ c, _ -> model.edit(colour = c) }, { model.edit(colour = it) }, {}))
    }
    IconCard(model)
    ControlCard(stringResource(R.string.look_density)) {
        Choice(
            listOf(null to stringResource(DesignR.string.common_auto)) + ListDensity.entries.map { it to stringResource(it.label) },
            model.density, { model.density = it },
        )
    }
    if (category.id != CategoryId.ALL) {
        GroupHead(stringResource(R.string.look_rules))
        val settings by graph.settings.settings.collectAsStateWithLifecycle()
        for (rule in model.rules) key(rule.id) { RuleCard(model, rule, sims, settings) { model.rules.remove(rule) } }
        AppButton(stringResource(R.string.look_add_rule), { model.addRule(sims.firstOrNull()?.id) }, Modifier.fillMaxWidth().padding(bottom = 16.dp), ButtonKind.Outline, LineIcons.Plus)
    }
    AppButton(stringResource(DesignR.string.common_save), { model.save(back) }, Modifier.fillMaxWidth(), enabled = model.canSave && !taken)
    if (!model.isNew && category.origin != CategoryOrigin.BUILT_IN) AppButton(
        stringResource(R.string.look_delete_category), { model.delete(back) }, Modifier.fillMaxWidth().padding(top = 24.dp), ButtonKind.Danger, LineIcons.Trash, enabled = !model.saving,
    )
}

/** The finished tab and one message in it, in the row size of this tab. */
@Composable
private fun CategorySample(graph: AppGraph, model: CategoryModel, name: String) {
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val sims by graph.sims.sims.collectAsStateWithLifecycle()
    val category = model.category
    val options = previewOptions(graph.clock, settings, sims)
    val colour = if (category.id == CategoryId.ALL) AppTheme.colors.accentTone else Color(category.colour)
    // The page around it has the user's text size already.
    val look = settings.look.let { it.copy(density = model.density ?: it.density, textScale = 1f) }
    AppTheme(look.toSpec(settings.screens.bottomBar.height)) {
        Column(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
            CategoryRail(listOf(railTab(category, name, options, colour)), { 0f }, {}, Modifier.fillMaxWidth())
            SampleRows(listOf(Samples.School.copy(icon = categoryIcon(category.iconKey), colour = colour)), options, Modifier.padding(top = 4.dp)) {}
        }
    }
}

private const val FewIcons = 12

@Composable
private fun IconCard(model: CategoryModel) {
    var all by rememberSaveable { mutableStateOf(false) }
    val key = model.category.iconKey
    val color = Color(model.category.colour)
    // The chosen icon is always in sight, also when it comes from the long list.
    val first = remember { CategoryIcon.entries.sortedByDescending { it.key == key }.take(FewIcons) }
    ControlCard(
        stringResource(R.string.look_icon),
        action = { TextAction(stringResource(if (all) R.string.look_fewer else R.string.look_all_icons), { all = !all }, style = AppTheme.type.label) },
    ) {
        Tiles(52.dp, maxColumns = 10, words = false) {
            for (icon in if (all) CategoryIcon.entries else first) key(icon) {
                IconChoice(icon, icon.key == key, null, stringResource(icon.label), color) { model.edit(icon = icon.key) }
            }
        }
    }
}

@Composable
private fun RuleCard(model: CategoryModel, rule: RuleDraft, sims: List<Sim>, settings: AppSettings, onRemove: () -> Unit) {
    val preview by remember(model, rule) { model.preview(rule) }.collectAsStateWithLifecycle(null)
    val colors = AppTheme.colors
    ControlCard(null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (rule.fixed == null) {
                val kinds = buildList {
                    add(RuleKind.SENDER to stringResource(DesignR.string.common_sender))
                    add(RuleKind.WORDS to stringResource(R.string.look_rule_words))
                    if (sims.size > 1 || rule.kind == RuleKind.SIM) add(RuleKind.SIM to stringResource(DesignR.string.common_sim))
                }
                Choice(kinds, rule.kind, { rule.kind = it; if (rule.sim == null) rule.sim = sims.firstOrNull()?.id }, Modifier.weight(1f))
            } else AppText(rule.fixed.map { it.words(sims, model.others + model.category) }.joinToString(" · "), Modifier.weight(1f), AppTheme.type.bodyStrong)
            val use = stringResource(R.string.look_rule_on)
            AppToggle(rule.enabled, { rule.enabled = it }, Modifier.semantics { contentDescription = use })
            RoundButton(LineIcons.Close, stringResource(R.string.look_remove_rule), onRemove, filled = false)
        }
        if (rule.fixed == null) when (rule.kind) {
            RuleKind.SIM -> Choice(sims.map { it.id to it.style.name }, rule.sim, { rule.sim = it })
            else -> AppTextField(
                rule.text, { rule.text = it.take(60) },
                stringResource(if (rule.kind == RuleKind.SENDER) R.string.look_rule_sender_hint else R.string.look_rule_words_hint), Modifier.fillMaxWidth(),
                error = rule.isBroken(model.id),
            )
        }
        if (rule.fixed == null && rule.kind == RuleKind.WORDS) Row(
            Modifier.fillMaxWidth().toggleable(rule.whole, role = Role.Switch) { rule.whole = it }.heightIn(min = 48.dp).padding(horizontal = 2.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            AppText(stringResource(R.string.look_whole_words), Modifier.weight(1f))
            AppToggle(rule.whole, null)
        }
        val found = preview ?: return@ControlCard
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
            AppText(
                if (found.messageCount == 0) stringResource(R.string.look_no_match)
                else pluralStringResource(R.plurals.look_matches, found.messageCount, found.messageCount),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }, AppTheme.type.label, if (found.messageCount == 0) colors.inkSoft else colors.onAccentSoft,
            )
            for (message in found.samples.take(3)) key(message.id) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppText(message.senderName ?: message.address, Modifier.weight(0.34f), AppTheme.type.section, maxLines = 1)
                    AppText(message.sample(settings), Modifier.weight(0.66f), AppTheme.type.meta, colors.inkSoft, maxLines = 1)
                }
            }
        }
    }
}

/** As in the message list: without the codes and amounts that the user hides there. */
private fun Message.sample(settings: AppSettings): String {
    val code = (insight?.detail as? Detail.Otp)?.code ?: (insight?.detail as? Detail.Parcel)?.deliveryCode
    val text = if (!settings.otp.hideInList || !hasCode) body else (if (code.isNullOrEmpty()) body else body.withCovered(code, "•".repeat(code.length))).withCoveredCode()
    return if (settings.money.hideAmounts) text.withoutAmounts("₹ ••••", insight?.detail) else text
}

/** A condition that was made elsewhere, in short words. */
@Composable
private fun RuleCondition.words(sims: List<Sim>, tabs: List<Category>): String = when (this) {
    is RuleCondition.SenderContains -> text
    is RuleCondition.SenderIs -> key
    is RuleCondition.BodyContains -> "“$text”"
    is RuleCondition.KindIs -> stringResource(kind.label)
    is RuleCondition.OnSim -> sims.firstOrNull { it.id == simId }?.style?.name ?: stringResource(DesignR.string.common_sim)
    is RuleCondition.InTab -> tabs.firstOrNull { it.id == category }?.label() ?: category.value
}

/** The same words as the tabs, where a tab holds this kind of message. */
private val MessageKind.label: Int
    get() = when (this) {
        MessageKind.PERSONAL -> DesignR.string.common_category_personal
        MessageKind.TRANSACTION -> DesignR.string.common_category_transactions
        MessageKind.OTP -> DesignR.string.common_category_otp
        MessageKind.BILL -> DesignR.string.common_category_bills
        MessageKind.TRAVEL -> DesignR.string.common_category_travel
        MessageKind.ORDER -> DesignR.string.common_category_orders
        MessageKind.APPOINTMENT -> R.string.look_kind_appointments
        MessageKind.OFFER -> DesignR.string.common_category_offers
        MessageKind.SERVICE -> DesignR.string.common_category_services
        MessageKind.SPAM -> DesignR.string.common_category_spam
        MessageKind.SCAM -> R.string.look_kind_scams
    }
