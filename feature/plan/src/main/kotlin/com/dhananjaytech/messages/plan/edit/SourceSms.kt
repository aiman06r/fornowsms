package com.dhananjaytech.messages.plan.edit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.sensitiveContent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.TextAction
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.LocalCodesHiddenWhenShared
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.hasCode
import com.dhananjaytech.messages.model.isMoney
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.withCovered
import com.dhananjaytech.messages.model.withCoveredCode
import com.dhananjaytech.messages.model.withoutAmounts
import com.dhananjaytech.messages.plan.R
import com.dhananjaytech.messages.plan.common.closedChats
import com.dhananjaytech.messages.plan.common.moneyLocked
import com.dhananjaytech.messages.plan.common.rememberMoneyKey
import com.dhananjaytech.messages.plan.text.Dates
import com.dhananjaytech.messages.plan.text.HIDDEN_AMOUNT

/** More lines than this wait for "Show all", so the fields below stay near. */
private const val LINES = 8

/** The words of this message without the amounts and codes that the user hides. */
internal fun Message.covered(settings: AppSettings): String {
    val detail = insight?.detail
    var text = if (settings.money.hideAmounts) body.withoutAmounts(HIDDEN_AMOUNT, detail) else body
    if (settings.otp.hideInList && hasCode) {
        listOfNotNull((detail as? Detail.Otp)?.code, (detail as? Detail.Parcel)?.deliveryCode).forEach { text = text.withCovered(it, "••••") }
        text = text.withCoveredCode()
    }
    return text
}

/** On Android 15 and later nobody who watches a shared screen sees a code. */
@Composable
internal fun Modifier.guarded(message: Message): Modifier = if (LocalCodesHiddenWhenShared.current && message.hasCode) sensitiveContent(true) else this

/**
 * The SMS that a reminder was made from, first on its page: who sent it, when, and its words. The newest of several stands
 * first. What the user hides or locks elsewhere is hidden here too.
 */
@Composable
internal fun SourceSms(graph: AppGraph, start: EditStart, dates: Dates, openMessage: ((MessageId) -> Unit)?) {
    val messages by remember(graph, start) { graph.ignored.messages(start.reminder.id) }.collectAsStateWithLifecycle(start.sms)
    if (messages.isEmpty()) return
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val place = messages.indexOfFirst { it.id.value == chosen }.coerceAtLeast(0)
    val message = messages[place]
    val open = openMessage?.let { { it(message.id) } }
    when {
        message.conversationId in closedChats(graph) -> Closed(stringResource(DesignR.string.common_locked), open)
        message.insight?.isMoney == true && moneyLocked(graph) -> Closed(stringResource(DesignR.string.common_unlock_money), rememberMoneyKey(graph))
        else -> Words(graph, message, dates, open) {
            if (messages.size > 1) {
                Turn(LineIcons.ChevronLeft, stringResource(R.string.plan_older_message), place < messages.lastIndex) { chosen = messages[place + 1].id.value }
                AppText("${messages.size - place}/${messages.size}", style = AppTheme.type.meta, color = AppTheme.colors.inkSoft)
                Turn(LineIcons.ChevronRight, stringResource(R.string.plan_newer_message), place > 0) { chosen = messages[place - 1].id.value }
            }
        }
    }
}

@Composable
private fun Closed(text: String, onClick: (() -> Unit)?) {
    if (onClick != null) FieldButton(LineIcons.Lock, text, onClick)
    else {
        val colors = AppTheme.colors
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).drawBehind { drawRect(colors.track) }.heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 4.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            AppIcon(LineIcons.Lock, size = 20.dp)
            AppText(text, style = AppTheme.type.bodyStrong)
        }
    }
}

@Composable
private fun Words(graph: AppGraph, message: Message, dates: Dates, open: (() -> Unit)?, others: @Composable () -> Unit) {
    val colors = AppTheme.colors
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    var shown by rememberSaveable(message.id.value) { mutableStateOf(false) }
    var all by rememberSaveable(message.id.value) { mutableStateOf(false) }
    var longer by remember(message.id) { mutableStateOf(false) }
    val covered = remember(message, settings.money.hideAmounts, settings.otp.hideInList) { message.covered(settings) }
    val hides = !shown && covered != message.body
    // The first tap shows what is covered, the next one opens the message.
    val onTap = if (hides) ({ shown = true }) else open
    Column(
        Modifier.fillMaxWidth().guarded(message).clip(RoundedCornerShape(18.dp)).drawBehind { drawRect(colors.track) }
            .then(if (onTap == null) Modifier else Modifier.tap(stringResource(if (hides) DesignR.string.common_show else R.string.plan_open_message), onClick = onTap))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            // A date or a time never breaks over two lines.
            val from = listOf(dates.weekdayAndDay(dates.date(message.at)), dates.time(message.at), message.address).joinToString(" · ") { it.replace(' ', '\u00a0') }
            AppText(from, Modifier.weight(1f), AppTheme.type.section, colors.inkSoft)
            others()
            if (open != null) AppIcon(LineIcons.ChevronRight, size = 16.dp, tint = colors.inkSoft)
        }
        BasicText(
            if (hides) covered else message.body, style = AppTheme.type.body, maxLines = if (all) Int.MAX_VALUE else LINES, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!all) longer = it.hasVisualOverflow }, color = ColorProducer { colors.ink },
        )
        if (longer && !all) TextAction(stringResource(R.string.plan_show_all), { all = true }, Modifier.align(Alignment.End))
    }
}

@Composable
private fun Turn(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) =
    Box(Modifier.smallTap(label, enabled = enabled, onClick = onClick).size(28.dp).alpha(if (enabled) 1f else 0.35f).semantics { contentDescription = label }, Alignment.Center) { AppIcon(icon, size = 18.dp) }
