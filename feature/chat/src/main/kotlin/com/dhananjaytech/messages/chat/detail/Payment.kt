package com.dhananjaytech.messages.chat.detail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.chat.text.consumerNumber
import com.dhananjaytech.messages.chat.text.daysFrom
import com.dhananjaytech.messages.chat.text.happened
import com.dhananjaytech.messages.chat.text.placeOfDay
import com.dhananjaytech.messages.chat.text.text
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.Avatar
import com.dhananjaytech.messages.design.component.DetailHeader
import com.dhananjaytech.messages.design.component.HeaderStub
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.Tag
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.spendIcon
import com.dhananjaytech.messages.design.motion.Stamp
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AccountKind
import com.dhananjaytech.messages.model.placeOf

/** The amount as the user wants to see it: with "Hide amounts" on, dots until one of them is tapped. */
@Composable
private fun DetailUi.amount(amount: Money?): String =
    if (amount == null) stringResource(R.string.chat_no_amount) else if (hides) stringResource(R.string.chat_hidden_amount) else amount.text()

/** A tap opens a covered amount. An open one shows where the SMS says it. */
@Composable
private fun Modifier.amount(ui: DetailUi, amount: Money?): Modifier =
    if (ui.hides && amount != null) smallTap(stringResource(R.string.chat_show_amount), shape = RoundedCornerShape(8.dp), onClick = ui.reveal)
    else pointsTo(ui, remember(ui.text, amount) { amount?.let(ui.text::placeOf) })

/** An amount in a row of its own, such as the balance. */
@Composable
internal fun amountFact(ui: DetailUi, icon: IconRef, color: Color, title: String, amount: Money): Fact {
    val place = remember(ui.text, amount) { ui.text.placeOf(amount) }
    return Fact(icon, color, title, ui.amount(amount), arrow = false, onClick = if (ui.hides) ui.reveal else place?.let { { ui.point(it) } })
}

@Composable
internal fun PaymentTop(ui: DetailUi, detail: Detail.Transaction) {
    val colors = AppTheme.colors
    val time = LocalTimeText.current
    val done = detail.status == Detail.Transaction.Status.DONE
    val sure = !done || detail.directionSure
    val ink = if (!done) colors.warn else if (!sure) ui.tint else if (detail.incoming) colors.moneyIn else colors.moneyOut
    val icon = spendIcon(detail.spendCategory) ?: CategoryIcon.Other
    val at = time.happened(detail.at, ui.message.at)
    val state = when (detail.status) {
        Detail.Transaction.Status.DONE -> if (detail.incoming) R.string.chat_income else R.string.chat_expense
        Detail.Transaction.Status.FAILED -> DesignR.string.common_payment_failed
        Detail.Transaction.Status.PENDING -> DesignR.string.common_payment_pending
        Detail.Transaction.Status.UPCOMING -> DesignR.string.common_payment_upcoming
    }
    // A message that does not say which way the money went gets no sign, no colour and no word for it.
    val tag: @Composable () -> Unit = {
        Tag(stringResource(state), ink, icon = if (detail.status == Detail.Transaction.Status.FAILED) LineIcons.Close else if (!done) LineIcons.Clock else if (detail.incoming) LineIcons.Dn1 else LineIcons.Up1)
    }
    DetailHeader(
        ui.amount(detail.amount), detail.counterparty ?: ui.title, ink,
        HeaderStub(time.day(at, ui.today), if (time.isDayOnly(at)) time.weekday(time.date(at)) else time.time(at), icon.ref, stringResource(icon.label)) { ui.show(DetailOver.Spending) },
        Modifier.amount(ui, detail.amount), heroColor = if (done && sure) ink else Color.Unspecified, tag = tag.takeIf { sure },
    )
    AccountCard(ui)
    Facts(
        listOfNotNull(
            detail.balance?.let { amountFact(ui, LineIcons.Wallet.ref, TileTint.Teal, stringResource(R.string.chat_balance_after), it) },
            detail.reference?.let { copyFact(ui, stringResource(R.string.chat_reference), it) },
            similarFact(ui), correctFact(ui),
        ),
    )
}

/** What is in an account. Nothing came or went: no sign, no colour of a payment, and nothing to pay, to sort or to correct. */
@Composable
internal fun BalanceTop(ui: DetailUi, detail: Detail.Balance) {
    val time = LocalTimeText.current
    val at = time.happened(detail.at, ui.message.at)
    val day = time.day(at, ui.today)
    val hour = if (time.isDayOnly(at)) time.weekday(time.date(at)) else time.time(at)
    val name = stringResource(DesignR.string.common_balance)
    // One sentence, with the digits of the account one by one.
    val spoken = listOfNotNull(
        name, if (ui.hides) stringResource(DesignR.string.common_amount_hidden) else ui.amount(detail.balance), ui.title,
        detail.accountEnding?.let { stringResource(DesignR.string.common_account) + " " + it.toList().joinToString(" ") }, day, hour,
    ).joinToString(", ")
    DetailHeader(
        ui.amount(detail.balance), ui.title, TileTint.Teal,
        HeaderStub(day, hour, LineIcons.Wallet.ref, detail.accountEnding?.let { stringResource(R.string.chat_account, it) } ?: name),
        Modifier.amount(ui, detail.balance).clearAndSetSemantics { contentDescription = spoken },
    )
}

@Composable
private fun AccountCard(ui: DetailUi) {
    val account = ui.state.account ?: return
    AppCard {
        SettingRow(
            account.ending?.let { "${account.name} ••$it" } ?: account.name, value = stringResource(account.kind.words()),
            leading = { Avatar(account.name, size = 32.dp) }, onClick = { ui.nav.openAccount(account.id) },
        )
    }
}

private fun AccountKind.words(): Int = when (this) {
    AccountKind.SAVINGS -> DesignR.string.common_account_savings
    AccountKind.SALARY -> DesignR.string.common_category_salary
    AccountKind.CURRENT -> DesignR.string.common_account_current
    AccountKind.CREDIT_CARD -> DesignR.string.common_account_credit_card
    AccountKind.DEBIT_CARD -> DesignR.string.common_account_debit_card
    AccountKind.WALLET -> DesignR.string.common_account_wallet
    AccountKind.LOAN -> DesignR.string.common_account_loan
    AccountKind.OTHER -> DesignR.string.common_account
}

@Composable
internal fun BillTop(ui: DetailUi, detail: Detail.Bill) {
    val colors = AppTheme.colors
    val haptics = AppTheme.haptics
    val time = LocalTimeText.current
    val due = detail.dueAt
    val days = due?.let { time.daysFrom(ui.today, it) }
    val ink = if (detail.paid) colors.moneyIn else if (days != null && days < 0) colors.error else TileTint.Orange
    val icon = spendIcon(detail.spendCategory) ?: CategoryIcon.Other
    val paid = stringResource(DesignR.string.common_paid)
    val state = when {
        days == null -> stringResource(DesignR.string.common_to_pay)
        days < 0 -> stringResource(R.string.chat_overdue)
        days == 0 -> stringResource(R.string.chat_due_today)
        days == 1 -> stringResource(R.string.chat_due_tomorrow)
        else -> pluralStringResource(R.plurals.chat_due_in, days, days)
    }
    val shownDay = (if (detail.paid) ui.state.reminder?.doneAt ?: due else due) ?: ui.message.at
    val dueWords = remember(ui.text, due) { due?.let { ui.text.placeOfDay(time.dateTime(it), time.dateTime(ui.message.at)) } }
    // The stamp and the tile already say "Paid".
    val tag: @Composable () -> Unit = { Tag(state, ink, if (dueWords == null) Modifier else Modifier.smallTap(stringResource(R.string.chat_show_in_sms)) { ui.point(dueWords) }, LineIcons.Clock) }
    Box(contentAlignment = Alignment.BottomEnd) {
        DetailHeader(
            ui.amount(detail.amount), detail.biller ?: ui.title, ink,
            HeaderStub(if (detail.paid) paid else stringResource(DesignR.string.common_due), time.day(shownDay, ui.today), icon.ref, stringResource(icon.label)) { ui.show(DetailOver.Spending) },
            Modifier.amount(ui, detail.amount), struck = detail.paid, tag = tag.takeIf { !detail.paid },
        )
        Stamp(paid, detail.paid, Modifier.padding(end = 130.dp, bottom = 36.dp), colors.moneyIn)
    }
    if (!detail.paid) {
        AppButton(stringResource(DesignR.string.common_mark_paid), { haptics.confirm(); ui.model.done(true) }, Modifier.fillMaxWidth(), height = 52.dp)
    }
    AccountCard(ui)
    val consumer = remember(ui.message.body) { consumerNumber(ui.message.body) }
    Facts(
        listOfNotNull(
            detail.minimumDue?.takeIf { !detail.paid }?.let { amountFact(ui, LineIcons.Card.ref, colors.accentTone, stringResource(R.string.chat_minimum_due), it) },
            consumer?.let { copyFact(ui, stringResource(R.string.chat_copy_consumer), it) },
            if (detail.paid) null else remindFact(ui),
            if (detail.paid && ui.state.reminder?.settled == true) Fact(LineIcons.Reset.ref, TileTint.Orange, stringResource(R.string.chat_not_paid)) { ui.model.done(false) } else null,
            similarFact(ui), correctFact(ui),
        ),
    )
}
