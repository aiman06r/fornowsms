package com.dhananjaytech.messages.chat.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.chat.text.happened
import com.dhananjaytech.messages.chat.text.parseAmount
import com.dhananjaytech.messages.chat.text.typed
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.AppTextField
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.MonthCalendar
import com.dhananjaytech.messages.design.component.RadioRow
import com.dhananjaytech.messages.design.component.SegmentedSwitch
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.TimeSteps
import com.dhananjaytech.messages.design.component.ToggleRow
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.icon
import com.dhananjaytech.messages.design.icon.label
import com.dhananjaytech.messages.design.icon.spendIcon
import com.dhananjaytech.messages.design.text.Times
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.settings.OtpAutoDelete
import java.time.LocalDate
import java.time.LocalTime

/** Every spending category of SpendSense. One tap changes this payment, or with the switch also later ones. */
@Composable
internal fun SpendingSheet(ui: DetailUi, onDismiss: () -> Unit) {
    val detail = ui.state.detail
    val now = when (detail) {
        is Detail.Transaction -> spendIcon(detail.spendCategory)
        is Detail.Bill -> spendIcon(detail.spendCategory)
        else -> spendIcon(ui.state.spend ?: ui.message.insight?.topic) ?: CategoryIcon.Shopping
    } ?: CategoryIcon.Other
    // From the chat of a person nothing is learned.
    val payee = (detail as? Detail.Transaction)?.counterparty?.takeIf { ui.state.entry?.teaches != false }
    var always by rememberSaveable { mutableStateOf(false) }
    AppSheet(onDismiss, title = stringResource(DesignR.string.common_category), scrolls = false) { closer ->
        if (payee != null) AppCard(Modifier.padding(bottom = 10.dp)) { ToggleRow(stringResource(DesignR.string.common_always_for, payee), always, { always = it }) }
        LazyVerticalGrid(
            GridCells.Fixed(if (AppTheme.bigText) 2 else 4), Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(CategoryIcon.entries, key = { it.key }) { icon ->
                SpendingTile(icon, icon == now) { closer.act { if (icon != now || always) ui.model.spendCategory(icon.key, always) } }
            }
        }
    }
}

@Composable
private fun SpendingTile(icon: CategoryIcon, chosen: Boolean, onClick: () -> Unit) {
    val colors = AppTheme.colors
    Column(
        Modifier.clip(RoundedCornerShape(18.dp)).tap(role = Role.RadioButton, press = 0.96f, onClick = onClick).semantics { selected = chosen }.drawBehind {
            if (!chosen) return@drawBehind
            val line = 1.5.dp.toPx()
            drawRoundRect(colors.accentSoft, cornerRadius = CornerRadius(18.dp.toPx()))
            drawRoundRect(colors.accent, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(18.dp.toPx()), Stroke(line))
        }.fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = 2.dp, vertical = 8.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
    ) {
        IconTile(icon.ref, size = 52.dp)
        AppText(stringResource(icon.label), style = AppTheme.type.section.capped(1.6f), align = TextAlign.Center, maxLines = 2)
    }
}

@Composable
internal fun MoveSheet(ui: DetailUi, tabs: List<Category>, onDismiss: () -> Unit) {
    var always by rememberSaveable { mutableStateOf(false) }
    val chat = ui.state.chat
    AppSheet(onDismiss, title = stringResource(R.string.chat_move_to)) { closer ->
        // The one chat of a person stays where it is put. Of a company the switch means the messages that come to this tab.
        if (chat?.kind == ConversationKind.COMPANY && !chat.canReply) {
            AppCard { ToggleRow(stringResource(DesignR.string.common_always_for, listOfNotNull(ui.title, tabs.firstOrNull { it.id == chat.category }?.label()).joinToString(" · ")), always, { always = it }) }
            Spacer(Modifier.height(10.dp))
        }
        AppCard {
            tabs.filter { it.id != CategoryId.ALL }.forEachIndexed { i, tab ->
                val here = tab.id == chat?.category
                RadioRow(tab.label(), here, { closer.act { if (!here || always) ui.model.move(tab.id, always) } }, leading = { IconTile(tab.icon, color = Color(tab.colour), size = 32.dp) }, divider = i > 0)
            }
        }
    }
}

@Composable
internal fun AutoDeleteSheet(ui: DetailUi, onDismiss: () -> Unit) = AppSheet(onDismiss, title = stringResource(R.string.chat_delete_codes)) { closer ->
    AppCard {
        OtpAutoDelete.entries.forEachIndexed { i, choice ->
            RadioRow(choice.words(), choice == ui.settings.otp.autoDelete, { closer.act { ui.model.autoDelete(choice) } }, divider = i > 0)
        }
    }
}

/** A day and a time that can be corrected. [dayOnly]: the message names no time, so [at] has only a stand-in. */
private class Moment(val at: Long?, private val text: Times, private val dayOnly: Boolean = false) {
    var day: LocalDate? by mutableStateOf(at?.let { text.date(it) })
    var clock: LocalTime by mutableStateOf(at?.let { text.dateTime(it).toLocalTime().withSecond(0).withNano(0) } ?: LocalTime.of(9, 0))
        private set
    private val first = day to clock

    /** True until the user chooses a time. */
    var noTime: Boolean by mutableStateOf(dayOnly)
        private set
    val changed: Long? get() = if (day to clock == first) at else day?.atTime(clock)?.atZone(text.zone)?.toInstant()?.toEpochMilli()

    fun choose(time: LocalTime) { clock = time; noTime = false }
}

/** Fixes what the app read wrong. The message itself never changes. */
@Composable
internal fun CorrectSheet(ui: DetailUi, detail: Detail, onDismiss: () -> Unit) {
    val time = LocalTimeText.current
    val money = when (detail) {
        is Detail.Transaction -> detail.amount
        is Detail.Bill -> detail.amount
        else -> null
    }
    val hasAmount = detail is Detail.Transaction || detail is Detail.Bill
    val oldName = when (detail) {
        is Detail.Transaction -> detail.counterparty
        is Detail.Bill -> detail.biller
        is Detail.Parcel -> detail.item
        is Detail.Event -> detail.title
        is Detail.Trip -> detail.number
        else -> null
    }.orEmpty()
    val nameLabel = when (detail) {
        is Detail.Parcel -> R.string.chat_item
        is Detail.Trip -> R.string.chat_trip_number
        else -> DesignR.string.common_name
    }
    var amount by rememberSaveable { mutableStateOf(money?.typed().orEmpty()) }
    var name by rememberSaveable { mutableStateOf(oldName) }
    var incoming by rememberSaveable { mutableStateOf((detail as? Detail.Transaction)?.takeIf { it.directionSure }?.incoming) } // null: not sure, so neither is marked
    var later by rememberSaveable { mutableStateOf(false) }
    val moment = remember(detail) {
        Moment(
            when (detail) {
                is Detail.Transaction -> time.happened(detail.at, ui.message.at)
                is Detail.Bill -> detail.dueAt
                is Detail.Trip -> detail.departsAt
                is Detail.Parcel -> detail.expectedAt
                is Detail.Event -> detail.at
                else -> null
            },
            time, dayOnly = detail is Detail.Trip && detail.dayOnly || detail is Detail.Event && detail.dayOnly,
        )
    }
    val parsed = parseAmount(amount, money?.currency ?: "INR")
    val wrongAmount = hasAmount && amount.isNotBlank() && parsed == null || detail is Detail.Transaction && parsed == null
    AppSheet(onDismiss, title = stringResource(DesignR.string.common_correct_the_details)) { closer ->
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (hasAmount) {
                Labelled(stringResource(DesignR.string.common_amount)) {
                    AppTextField(
                        amount, { amount = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(15) }, stringResource(DesignR.string.common_amount), Modifier.fillMaxWidth(), error = wrongAmount,
                        keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal), leading = { AppText("₹", style = AppTheme.type.field, color = AppTheme.colors.inkSoft) },
                    )
                }
            }
            Labelled(stringResource(nameLabel)) { AppTextField(name, { name = it }, stringResource(nameLabel), Modifier.fillMaxWidth()) }
            if (detail is Detail.Transaction) {
                SegmentedSwitch(listOf(stringResource(R.string.chat_expense), stringResource(R.string.chat_income)), when (incoming) { null -> -1; true -> 1; false -> 0 }, { incoming = it == 1 }, Modifier.fillMaxWidth())
            }
            AppCard {
                val dayLabel = when (detail) {
                    is Detail.Bill -> R.string.chat_due_date
                    is Detail.Parcel -> R.string.chat_arrives
                    else -> DesignR.string.common_date
                }
                DayRow(stringResource(dayLabel), moment, ui.today)
                val timed = detail is Detail.Trip || detail is Detail.Event || detail is Detail.Transaction
                if (timed && moment.day != null) TimeRow(stringResource(if (detail is Detail.Trip) R.string.chat_departure else DesignR.string.common_time), moment)
            }
            if (detail is Detail.Transaction) AppCard { ToggleRow(stringResource(R.string.chat_use_for_later), later, { later = it }) }
            AppButton(
                stringResource(DesignR.string.common_save),
                {
                    closer.act {
                        val at = moment.changed
                        val title = name.trim().ifEmpty { null }
                        when (detail) {
                            is Detail.Transaction -> ui.model.correct(
                                Correction(
                                    amount = parsed?.takeIf { it != detail.amount }, incoming = incoming.takeIf { it != detail.incoming || !detail.directionSure }, at = at?.takeIf { it / 60_000 != (moment.at ?: 0) / 60_000 },
                                    counterparty = title?.takeIf { it != oldName },
                                ),
                                later,
                            )
                            is Detail.Bill -> ui.model.facts(detail.copy(amount = parsed ?: detail.amount, biller = title, dueAt = at))
                            is Detail.Trip -> ui.model.facts(detail.copy(number = title, departsAt = at, arrivesAt = detail.moved(at), dayOnly = moment.noTime))
                            is Detail.Parcel -> ui.model.facts(detail.copy(item = title, expectedAt = at, dayOnly = detail.dayOnly || detail.expectedAt == null))
                            is Detail.Event -> ui.model.facts(detail.copy(title = title, at = at, dayOnly = moment.noTime))
                            else -> Unit
                        }
                    }
                },
                Modifier.fillMaxWidth(), enabled = !wrongAmount,
            )
            if (detail is Detail.Transaction) {
                AppButton(stringResource(R.string.chat_not_a_payment), { closer.act { ui.model.correct(Correction(notMoney = true), later) } }, Modifier.fillMaxWidth(), ButtonKind.Quiet)
            }
        }
    }
}

/** A later start moves the end by the same time. */
private fun Detail.Trip.moved(leaves: Long?): Long? {
    val end = arrivesAt ?: return null
    val start = departsAt ?: return end
    return if (leaves == null) null else end + (leaves - start)
}

@Composable
private fun Labelled(label: String, field: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AppText(label, Modifier.padding(start = 4.dp), AppTheme.type.label, AppTheme.colors.inkSoft)
        field()
    }
}

@Composable
private fun DayRow(label: String, moment: Moment, today: Long) {
    val text = LocalTimeText.current
    var open by rememberSaveable { mutableStateOf(false) }
    val day = moment.day
    SettingRow(label, value = day?.let { text.fullDay(it) } ?: stringResource(DesignR.string.common_choose), onClick = { open = !open })
    if (open) {
        val now = text.date(today)
        val shown = day ?: now
        MonthCalendar(shown, { moment.day = it; open = false }, Modifier.padding(horizontal = 10.dp, vertical = 8.dp), now, minOf(shown, now).minusYears(1), maxOf(shown, now).plusYears(2))
    }
}

@Composable
private fun TimeRow(label: String, moment: Moment) {
    val text = LocalTimeText.current
    var open by rememberSaveable { mutableStateOf(false) }
    val at = moment.changed ?: return
    // The steps begin with a time, and that can be the right one.
    SettingRow(label, value = if (moment.noTime) stringResource(DesignR.string.common_choose) else text.time(at), divider = true, onClick = { open = !open; if (moment.noTime) moment.choose(moment.clock) })
    if (open) TimeSteps(moment.clock, moment::choose, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), text.is24Hour)
}
