package com.dhananjaytech.messages.plan.money

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.RadioRow
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.WholeWords
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.initials
import com.dhananjaytech.messages.design.component.personColor
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rowDivider
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.Springs
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.intel.Detail.Transaction.Status
import com.dhananjaytech.messages.model.About
import com.dhananjaytech.messages.model.AccountKind
import com.dhananjaytech.messages.model.Figure
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.figure
import com.dhananjaytech.messages.plan.R
import com.dhananjaytech.messages.plan.common.AmountText
import com.dhananjaytech.messages.plan.common.spendPicture
import com.dhananjaytech.messages.plan.text.Dates
import com.dhananjaytech.messages.plan.text.signed
import com.dhananjaytech.messages.plan.text.text
import java.time.LocalDate
import java.time.LocalTime

internal val AccountKind.label: Int
    get() = when (this) {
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
internal fun MoneyAccount.kindAndEnding(): String = stringResource(kind.label).let { name -> ending?.let { "$name $it" } ?: name }

/** The first letters of a bank in a ring, never its logo. */
@Composable
internal fun BankMark(name: String, size: Dp = 34.dp) {
    val colors = AppTheme.colors
    val color = personColor(name)
    // "HDFC Bank" is HD, not HB.
    val letters = remember(name) { name.filter { it.isLetter() }.take(2).uppercase().ifEmpty { initials(name).orEmpty() } }
    Box(
        Modifier.size(size).drawBehind {
            val line = 1.5.dp.toPx()
            drawCircle(colors.tones(color).line, this.size.minDimension / 2 - line / 2, style = Stroke(line))
        }.clearAndSetSemantics { },
        Alignment.Center,
    ) { AppText(letters, { colors.tones(color).ink }, style = (if (size > 40.dp) AppTheme.type.cardTitle else AppTheme.type.section).capped(1f), maxLines = 1) }
}

/** One account: what the messages last said about it, and when. Holding it changes its type. */
@Composable
internal fun AccountRow(account: MoneyAccount, due: CardDue?, hidden: Boolean, balances: Boolean, dates: Dates, today: LocalDate, divider: Boolean, onClick: () -> Unit, onKind: () -> Unit, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    val type = AppTheme.type
    val figure = if (balances) account.figure(due, dates, today) else null
    val sum: @Composable (Alignment.Horizontal) -> Unit = { side ->
        if (figure != null) Column(horizontalAlignment = side, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            AmountText(figure.amount, hidden, style = type.amount, rolls = true)
            figure.words(dates, today)?.let { WholeWords(it, type.small, { if (figure.about == About.LATE) colors.error else colors.inkSoft }) }
        }
    }
    Row(
        modifier.fillMaxWidth().rowDivider(divider, start = 74.dp)
            .tap(stringResource(R.string.plan_statement), onLongClick = onKind, longLabel = stringResource(R.string.plan_change_type), onClick = onClick)
            .heightIn(min = 74.dp).padding(horizontal = 14.dp, vertical = 13.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        BankMark(account.name, 48.dp)
        Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) {
            AppText(account.name, style = type.cardTitle, maxLines = 2)
            AppText(account.kindAndEnding(), style = type.sub, color = { colors.inkSoft }, maxLines = if (AppTheme.bigText) 2 else 1)
            if (AppTheme.bigText) Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) { sum(Alignment.End) }
        }
        if (!AppTheme.bigText) sum(Alignment.End)
    }
}

internal fun MoneyAccount.figure(due: CardDue?, dates: Dates, today: LocalDate): Figure? = figure(due?.at, due?.paid == true, today, dates::date)

@Composable
internal fun Figure.words(dates: Dates, today: LocalDate): String? {
    val day = at?.let { dates.day(dates.date(it), today) }
    return when (about) {
        About.BALANCE -> at?.let { dates.near(dates.date(it), today) }
        About.DUE, About.LATE -> day?.let { stringResource(DesignR.string.common_due_on, it) } ?: stringResource(DesignR.string.common_due)
        About.PAID -> day?.let { stringResource(R.string.plan_paid_on, it) } ?: stringResource(R.string.plan_paid)
        About.AVAILABLE -> stringResource(DesignR.string.common_available)
    }
}

/** The sorts a user can choose. [AccountKind.OTHER] is what the app says when it does not know. */
private val Kinds = AccountKind.entries - AccountKind.OTHER

/** The type of an account: what the messages say, or the user's own choice. */
@Composable
internal fun KindSheet(account: MoneyAccount, onDismiss: () -> Unit, onChoose: (AccountKind?) -> Unit) {
    AppSheet(onDismiss, title = stringResource(R.string.plan_change_type)) { closer ->
        val found = if (account.foundKind == AccountKind.OTHER) stringResource(R.string.plan_type_unknown) else stringResource(account.foundKind.label)
        RadioRow(stringResource(R.string.plan_automatic, found), !account.kindByUser, { closer.act { onChoose(null) } })
        for (kind in Kinds) RadioRow(stringResource(kind.label), account.kindByUser && account.kind == kind, { closer.act { onChoose(kind) } }, divider = true)
    }
}

/** Tomorrow's payment is more than the account last had. Only facts from the messages, with the day of the balance. */
@Composable
internal fun LowBalanceCard(low: LowBalance, dates: Dates, today: LocalDate, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    val name = low.entry.counterparty?.takeIf { it.isNotBlank() } ?: stringResource(spendPicture(low.entry.spendCategory).label)
    AppCard(modifier, fill = colors.warnSoft) {
        Row(
            Modifier.fillMaxWidth().tap(stringResource(R.string.plan_open_message), onClick = onOpen).padding(14.dp),
            Arrangement.spacedBy(11.dp), Alignment.CenterVertically,
        ) {
            AppIcon(LineIcons.Alert, { colors.warn }, size = 22.dp)
            AppText(
                stringResource(
                    if (dates.date(low.entry.at) == today) R.string.plan_low_today else R.string.plan_low_tomorrow,
                    name, low.entry.amount.text(), low.account.name, low.balance.text(), dates.day(dates.date(low.asOf), today),
                ),
                Modifier.weight(1f), AppTheme.type.value,
            )
        }
    }
}

/** One payment. The picture changes the category, the rest opens the message. When the message did not say which way the money went, the user says it with [onDirection]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EntryRow(
    entry: MoneyEntry, hidden: Boolean, dates: Dates, today: LocalDate, divider: Boolean,
    onOpen: () -> Unit, onCategory: () -> Unit, onDirection: (incoming: Boolean) -> Unit, modifier: Modifier = Modifier,
    /** The list has a heading for each day. */
    byDay: Boolean = false,
) {
    val colors = AppTheme.colors
    val category = spendPicture(entry.spendCategory)
    val label = stringResource(category.label)
    val title = entry.counterparty?.takeIf { it.isNotBlank() } ?: label
    val status = when (entry.status) {
        Status.DONE -> null
        Status.FAILED -> DesignR.string.common_payment_failed
        Status.PENDING -> DesignR.string.common_payment_pending
        Status.UPCOMING -> DesignR.string.common_payment_upcoming
    }?.let { stringResource(it) }
    val failed = entry.status == Status.FAILED
    // "Salary" under "Salary" says nothing.
    val rest = listOfNotNull(label.takeIf { !it.equals(title, ignoreCase = true) })
    val timed = dates.localTime(entry.at) != LocalTime.MIDNIGHT
    val moment = if (!byDay) dates.near(dates.date(entry.at), today) else if (timed) dates.time(entry.at) else null
    val sub = buildAnnotatedString {
        if (status != null) {
            if (failed) withStyle(SpanStyle(color = colors.error, fontWeight = FontWeight(650))) { append(status) } else append(status)
            if (rest.isNotEmpty()) append(", ")
        }
        append(rest.joinToString(", "))
    }
    val sure = entry.directionSure
    val direction = if (sure && entry.status == Status.DONE) stringResource(if (entry.incoming) DesignR.string.common_received else DesignR.string.common_paid) else null
    // Red and green mean money that has moved.
    val ink = { if (hidden || !sure) colors.ink else if (entry.status != Status.DONE) colors.inkSoft else if (entry.incoming) colors.moneyIn else colors.moneyOut }
    val amount: @Composable (Alignment.Horizontal) -> Unit = { side ->
        Column(horizontalAlignment = side, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        AmountText(
            entry.amount, hidden, color = ink, text = if (failed || !sure) entry.amount.text() else entry.amount.signed(entry.incoming),
            style = if (failed && !hidden) AppTheme.type.amount.copy(textDecoration = TextDecoration.LineThrough) else AppTheme.type.amount,
        )
        if (moment != null) AppText(moment, { colors.inkSoft }, style = AppTheme.type.small, maxLines = 1)
        }
    }
    val change = stringResource(R.string.plan_change_category)
    val spoken = stringResource(R.string.plan_change_category_of, title, label)
    Row(
        modifier.fillMaxWidth().rowDivider(divider, start = 74.dp).tap(stringResource(R.string.plan_open_message), onLongClick = onCategory, longLabel = change, onClick = onOpen)
            .semantics { if (direction != null) stateDescription = direction }
            .heightIn(min = 74.dp).padding(horizontal = 14.dp, vertical = 13.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.smallTap(change, shape = RoundedCornerShape(14.dp), onClick = onCategory).semantics { contentDescription = spoken }) { CategoryTile(category) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) {
            AppText(title, style = AppTheme.type.cardTitle, maxLines = 2)
            if (sub.isNotEmpty()) AppText(sub, style = AppTheme.type.sub, color = { colors.inkSoft })
            // Large text: a line of its own, still at the edge where all amounts end.
            if (AppTheme.bigText) Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) { amount(Alignment.End) }
            if (!sure) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallButton(stringResource(R.string.plan_paid), { onDirection(false) }, spoken = if (hidden) null else stringResource(R.string.plan_paid_amount, entry.amount.text()))
                SmallButton(stringResource(DesignR.string.common_received), { onDirection(true) }, spoken = if (hidden) null else stringResource(R.string.plan_received_amount, entry.amount.text()))
            }
        }
        if (!AppTheme.bigText) amount(Alignment.End)
    }
}

/** A newly chosen category lands on its tile. The first one is simply there. */
@Composable
private fun CategoryTile(category: CategoryIcon) {
    val motion = AppTheme.motion
    val size = remember { Animatable(1f) }
    var last by remember { mutableStateOf(category) }
    LaunchedEffect(category) {
        if (last == category) return@LaunchedEffect
        last = category
        size.snapTo(if (motion.full) 0.9f else 1f)
        size.animateTo(1f, motion.spring(Springs.Press))
    }
    IconTile(category.ref, Modifier.graphicsLayer { scaleX = size.value; scaleY = size.value }, size = 48.dp)
}
