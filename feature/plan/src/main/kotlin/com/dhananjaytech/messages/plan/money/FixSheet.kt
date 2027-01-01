package com.dhananjaytech.messages.plan.money

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.AppTextField
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.ChoiceChip
import com.dhananjaytech.messages.design.component.SegmentedSwitch
import com.dhananjaytech.messages.design.component.ToggleRow
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.NotRecognised
import com.dhananjaytech.messages.plan.R
import com.dhananjaytech.messages.plan.edit.Chips
import com.dhananjaytech.messages.plan.edit.Field
import com.dhananjaytech.messages.plan.text.cleanAmountInput
import com.dhananjaytech.messages.plan.text.currencySign
import com.dhananjaytech.messages.plan.text.guess
import com.dhananjaytech.messages.plan.text.homeCurrency
import com.dhananjaytech.messages.plan.text.parseAmount
import com.dhananjaytech.messages.plan.text.plain
import com.dhananjaytech.messages.plan.text.words

/** Paid or Received. Null = nobody knows yet, and neither is marked. */
@Composable
internal fun Direction(incoming: Boolean?, onChange: (Boolean) -> Unit) = Field(stringResource(R.string.plan_direction)) {
    SegmentedSwitch(
        listOf(stringResource(R.string.plan_paid), stringResource(DesignR.string.common_received)), when (incoming) { null -> -1; true -> 1; false -> 0 }, { onChange(it == 1) }, Modifier.fillMaxWidth(),
        listOf(LineIcons.ArrowUpRight.ref, LineIcons.ArrowDownLeft.ref),
    )
}

/** Tap the amount in the message itself, say which way it went, done. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FixSheet(item: NotRecognised, onDismiss: () -> Unit, onSave: (Correction) -> Unit) {
    val body = item.message.body
    val words = remember(body) { words(body) }
    val start = remember(body) { guess(body) }
    var picked by rememberSaveable { mutableIntStateOf(if (start == null) -1 else words.indexOfFirst { it.amount == start.amount }) }
    var incoming by rememberSaveable { mutableStateOf(start?.incoming ?: false) }
    var typed by rememberSaveable { mutableStateOf("") }
    val typing = words.none { it.amount != null }
    val context = LocalContext.current
    val home = remember(context) { homeCurrency(context) }
    val amount = if (typing) parseAmount(typed, home) else words.getOrNull(picked)?.amount
    AppSheet(onDismiss, title = stringResource(R.string.plan_which_amount), scrolls = false) { closer ->
        val colors = AppTheme.colors
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            FlowRow(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).drawBehind { drawRect(colors.track) }.padding(14.dp).selectableGroup(),
                Arrangement.spacedBy(7.dp), Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                words.forEachIndexed { i, word ->
                    if (word.amount == null) AppText(word.text, style = AppTheme.type.body) else NumberChip(word.text, picked == i) { picked = i }
                }
            }
            if (typing) Field(stringResource(DesignR.string.common_amount)) { AmountField(typed, home) { typed = it } }
            Direction(incoming) { incoming = it }
        }
        AppButton(
            stringResource(DesignR.string.common_save), { closer.close { }; onSave(Correction(amount = amount, incoming = incoming)) },
            Modifier.fillMaxWidth().padding(top = 16.dp), enabled = amount != null,
        )
    }
}

@Composable
private fun AmountField(value: String, currency: String, error: Boolean = false, onChange: (String) -> Unit) {
    val label = stringResource(DesignR.string.common_amount)
    AppTextField(
        value, { onChange(cleanAmountInput(it)) }, "0", Modifier.fillMaxWidth().semantics { contentDescription = label }, error = error,
        keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal), leading = { AppText(currencySign(currency), style = AppTheme.type.field) },
    )
}

@Composable
private fun NumberChip(text: String, on: Boolean, onClick: () -> Unit) {
    val colors = AppTheme.colors
    Box(
        Modifier.smallTap(role = Role.RadioButton, shape = RoundedCornerShape(12.dp), onClick = onClick).semantics { selected = on }
            .heightIn(min = 40.dp).widthIn(min = 44.dp).drawBehind {
                val line = 1.25.dp.toPx()
                val r = CornerRadius(12.dp.toPx())
                drawRoundRect(if (on) colors.accent else colors.card, cornerRadius = r)
                if (!on) drawRoundRect(
                    colors.accent, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), r,
                    Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
                )
            }.padding(horizontal = 14.dp, vertical = 8.dp),
        Alignment.Center,
    ) { AppText(text, style = AppTheme.type.bodyStrong, color = if (on) colors.onAccent else colors.onAccentSoft) }
}

/** Every value of a payment the app read wrongly. */
@Composable
internal fun CorrectSheet(entry: MoneyEntry, accounts: List<MoneyAccount>, onDismiss: () -> Unit, onSave: (Correction, Boolean) -> Unit) {
    var name by rememberSaveable { mutableStateOf(entry.counterparty.orEmpty()) }
    var amount by rememberSaveable { mutableStateOf(entry.amount.plain()) }
    var incoming by rememberSaveable { mutableStateOf(entry.incoming.takeIf { entry.directionSure }) }
    var remember by rememberSaveable { mutableStateOf(true) }
    var account by rememberSaveable { mutableStateOf(entry.accountId?.value) }
    val money = parseAmount(amount, entry.amount.currency)
    // The name as the messages write it. Without one there is nothing to know later payments by.
    val before = entry.counterparty?.takeIf { it.isNotBlank() && entry.teaches }
    val renamed = name.trim().takeIf { it.isNotEmpty() && it != entry.counterparty }
    AppSheet(onDismiss, title = stringResource(DesignR.string.common_correct_the_details), scrolls = false) { closer ->
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Field(stringResource(DesignR.string.common_name)) {
                val label = stringResource(DesignR.string.common_name)
                AppTextField(name, { name = it.take(80) }, label, Modifier.fillMaxWidth().semantics { contentDescription = label })
            }
            Field(stringResource(DesignR.string.common_amount)) { AmountField(amount, entry.amount.currency, error = money == null) { amount = it } }
            Direction(incoming) { incoming = it }
            if (accounts.isNotEmpty()) Field(stringResource(DesignR.string.common_account)) {
                Chips { accounts.forEach { each -> ChoiceChip(listOfNotNull(each.name, each.ending).joinToString(" "), account == each.id.value, { account = each.id.value }) } }
            }
            if (renamed != null && before != null) AppCard(Modifier.padding(top = 14.dp)) { ToggleRow(stringResource(R.string.plan_remember_for, before), remember, { remember = it }) }
        }
        Column(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp)) {
            AppButton(
                stringResource(DesignR.string.common_save),
                {
                    val fix = Correction(
                        amount = money.takeIf { it != entry.amount }, incoming = incoming.takeIf { it != entry.incoming || !entry.directionSure },
                        accountId = accounts.firstOrNull { it.id.value == account }?.id.takeIf { it != entry.accountId },
                        counterparty = renamed,
                    )
                    closer.close { }
                    if (fix != Correction()) onSave(fix, remember && renamed != null && before != null)
                },
                Modifier.fillMaxWidth(), enabled = money != null,
            )
            AppButton(stringResource(R.string.plan_not_money), { closer.close { }; onSave(Correction(notMoney = true), false) }, Modifier.fillMaxWidth(), ButtonKind.Quiet)
        }
    }
}
