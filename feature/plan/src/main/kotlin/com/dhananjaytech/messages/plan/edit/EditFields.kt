package com.dhananjaytech.messages.plan.edit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.AppTextField
import com.dhananjaytech.messages.design.component.ChoiceChip
import com.dhananjaytech.messages.design.component.DateSheet
import com.dhananjaytech.messages.design.component.TimeSheet
import com.dhananjaytech.messages.design.component.WhenSheet
import com.dhananjaytech.messages.design.component.cardSurface
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.Repeat
import com.dhananjaytech.messages.plan.R
import com.dhananjaytech.messages.plan.common.moneyLocked
import com.dhananjaytech.messages.plan.common.rememberMoneyKey
import com.dhananjaytech.messages.plan.text.Dates
import com.dhananjaytech.messages.plan.text.HIDDEN_AMOUNT
import com.dhananjaytech.messages.plan.text.cleanAmountInput
import com.dhananjaytech.messages.plan.text.currencySign
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** Everything that can be changed on a reminder. The same in the sheet and on the page. */
@Composable
internal fun EditFields(graph: AppGraph, form: EditForm, now: Long, clock: () -> Long, dates: Dates, openMessage: ((MessageId) -> Unit)?) {
    val today = remember(now) { dates.date(now) }
    val start = form.start
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    if (!start.isNew) SourceSms(graph, start, dates, openMessage)
    Field(stringResource(R.string.plan_title)) {
        val hint = stringResource(R.string.plan_title)
        AppTextField(
            form.title, { form.title = it.take(120) }, stringResource(R.string.plan_title_hint), Modifier.fillMaxWidth().semantics { contentDescription = hint },
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
    }
    if (start.isNew || start.reminder.amount != null || start.reminder.kind in Payable) Field(stringResource(DesignR.string.common_amount)) {
        val hint = stringResource(DesignR.string.common_amount)
        // An amount that was there before stays covered while Money is locked. A new one may be typed.
        if (start.reminder.amount != null && moneyLocked(graph)) {
            val unlock = stringResource(DesignR.string.common_unlock_money)
            FieldButton(LineIcons.Lock, HIDDEN_AMOUNT, rememberMoneyKey(graph), Modifier.semantics { contentDescription = unlock })
        } else AppTextField(
            form.amount, { form.amount = cleanAmountInput(it) }, "0", Modifier.fillMaxWidth().semantics { contentDescription = hint },
            error = form.amountWrong, keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            leading = { AppText(currencySign(form.currency), style = AppTheme.type.field) },
        )
    }
    Field(stringResource(if (form.amount.isNotBlank()) DesignR.string.common_due else DesignR.string.common_date)) {
        DateStepper(form.date, today, dates, { form.date = it }) { asking = "date" }
    }
    Field(stringResource(DesignR.string.common_time)) {
        FieldButton(LineIcons.Clock, form.time?.let(dates::time) ?: stringResource(R.string.plan_any_time), { asking = "time" }) {
            if (form.time != null) {
                val clear = stringResource(R.string.plan_any_time)
                Box(Modifier.smallTap(clear) { form.chooseTime(null) }.size(40.dp).semantics { contentDescription = clear }, Alignment.Center) { AppIcon(LineIcons.Close, size = 18.dp) }
            }
        }
    }
    Field(stringResource(R.string.plan_alert)) {
        Chips {
            // Hours before mean nothing without an hour.
            if (form.time != null) (setOf(60, 180) + form.early).sorted().forEach { minutes ->
                ChoiceChip(hoursBefore(minutes), minutes in form.early, { form.toggleEarly(minutes) }, many = true)
            }
            (listOf(0, 1, 3, 7) + start.reminder.alerts.filter { it.minutesBefore == null }.map { it.daysBefore }).distinct().sorted().forEach { days ->
                AlertChip(days, days in form.alerts, { form.toggleAlert(days) })
            }
        }
        if (form.alerts.isNotEmpty()) FieldButton(LineIcons.Bell, dates.time(LocalTime.of(form.alertMinute / 60, form.alertMinute % 60)), { asking = "alert" }, Modifier.padding(top = 8.dp))
    }
    Field(stringResource(R.string.plan_repeat)) {
        Chips { Repeat.entries.forEach { each -> ChoiceChip(stringResource(each.label()), form.repeat == each, { form.repeat = each }) } }
    }
    if (!start.isNew && !start.reminder.done) Field(stringResource(R.string.plan_snooze)) {
        // "1 hour" counts from the tap: the form can be open for long.
        var from by remember { mutableLongStateOf(now) }
        val choices = snoozes(from, dates)
        Chips {
            val other = form.snooze?.takeIf { it > from && choices.none { (_, at) -> at == it } }
            if (other != null) ChoiceChip(dates.dayAndTime(other, today), true, { form.snooze = null }, many = true)
            choices.forEach { (name, at) ->
                ChoiceChip(stringResource(name), form.snooze == at, {
                    if (form.snooze == at) form.snooze = null
                    else {
                        from = clock()
                        form.snooze = snoozes(from, dates).firstOrNull { it.first == name }?.second ?: at.takeIf { it > from }
                    }
                }, many = true)
            }
            ChoiceChip(stringResource(R.string.plan_other_time), false, { asking = "snooze" }, icon = LineIcons.Clock.ref, many = true)
        }
    }

    when (asking) {
        "date" -> DateSheet(stringResource(DesignR.string.common_date), form.date ?: today, today, { form.date = it }, { asking = null })
        "time" -> TimeSheet(stringResource(DesignR.string.common_time), form.time ?: LocalTime.of(9, 0), { form.chooseTime(it); if (form.date == null) form.date = today }, { asking = null }, dates.is24Hour)
        "alert" -> TimeSheet(stringResource(R.string.plan_alert), LocalTime.of(form.alertMinute / 60, form.alertMinute % 60), { form.setAlertTime(it.hour * 60 + it.minute) }, { asking = null }, dates.is24Hour)
        "snooze" -> {
            val until = stringResource(R.string.plan_snooze_until)
            WhenSheet(stringResource(R.string.plan_snooze), form.snooze ?: (clock() + 3_600_000), clock, { until.format(it) }, { form.snooze = it }, { asking = null }, dates.zone, dates.is24Hour)
        }
    }
}

private val Payable = setOf(ReminderKind.BILL, ReminderKind.CARD, ReminderKind.INSURANCE, ReminderKind.OWN)

/** "1 hour before", "3 hours before"; "90 min before" when it is no whole hour. */
@Composable
private fun hoursBefore(minutes: Int): String =
    if (minutes % 60 == 0) pluralStringResource(R.plurals.plan_hours_before, minutes / 60, minutes / 60) else pluralStringResource(R.plurals.plan_minutes_before, minutes, minutes)

private fun Repeat.label() = when (this) {
    Repeat.NONE -> DesignR.string.common_never
    Repeat.DAILY -> DesignR.string.common_daily
    Repeat.WEEKLY -> DesignR.string.common_weekly
    Repeat.MONTHLY -> DesignR.string.common_monthly
    Repeat.YEARLY -> R.string.plan_yearly
    Repeat.EVERY_28_DAYS -> R.string.plan_every_28_days
    Repeat.EVERY_84_DAYS -> R.string.plan_every_84_days
}

/** In an hour, tonight at 7 while it is still early enough, tomorrow and next week at 9. */
internal fun snoozes(now: Long, dates: Dates): List<Pair<Int, Long>> {
    val time = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), dates.zone)
    fun at(days: Long, hour: Int) = time.toLocalDate().plusDays(days).atTime(hour, 0).atZone(dates.zone).toInstant().toEpochMilli()
    return buildList {
        add(R.string.plan_hour to now + 3_600_000)
        if (time.hour < 18) add(R.string.plan_tonight to at(0, 19))
        add(DesignR.string.common_tomorrow to at(1, 9))
        add(R.string.plan_next_week to at(7, 9))
    }
}

@Composable
internal fun Field(title: String, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
    AppText(title, Modifier.padding(start = 4.dp, bottom = 8.dp).semantics { heading() }, AppTheme.type.label)
    content()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Chips(content: @Composable () -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

/** A field that opens something. */
@Composable
internal fun FieldButton(icon: ImageVector, text: String, onClick: () -> Unit, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    val colors = AppTheme.colors
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).drawBehind { drawRect(colors.track) }.tap(onClick = onClick)
            .heightIn(min = 52.dp).padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        AppIcon(icon, size = 20.dp)
        AppText(text, Modifier.weight(1f), AppTheme.type.bodyStrong)
        trailing()
    }
}

/** One day back, the calendar, one day on. */
@Composable
private fun DateStepper(date: LocalDate?, today: LocalDate, dates: Dates, onDate: (LocalDate) -> Unit, onOpen: () -> Unit) {
    val colors = AppTheme.colors
    val back = stringResource(R.string.plan_day_earlier)
    val on = stringResource(R.string.plan_day_later)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).drawBehind { drawRect(colors.track) }.padding(2.dp), verticalAlignment = Alignment.CenterVertically) {
        Step(back, forward = false) { onDate((date ?: today).minusDays(1)) }
        Row(
            Modifier.weight(1f).cardSurface(RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).tap(stringResource(R.string.plan_choose_date), onClick = onOpen)
                .heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 6.dp),
            Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
        ) {
            AppIcon(LineIcons.Calendar, size = 20.dp)
            AppText(date?.let(dates::weekdayAndDay) ?: stringResource(DesignR.string.common_no_date), style = AppTheme.type.bodyStrong)
        }
        Step(on, forward = true) { onDate((date ?: today.minusDays(1)).plusDays(1)) }
    }
}

@Composable
private fun Step(label: String, forward: Boolean, onClick: () -> Unit) =
    Box(Modifier.size(52.dp, 48.dp).clip(RoundedCornerShape(16.dp)).tap(label, onClick = onClick).semantics { contentDescription = label }, Alignment.Center) {
        AppIcon(LineIcons.Back, Modifier.graphicsLayer { if (forward) scaleX = -1f }, 20.dp, AppTheme.colors.inkSoft)
    }
