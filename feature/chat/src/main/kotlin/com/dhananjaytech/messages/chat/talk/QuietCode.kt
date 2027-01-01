package com.dhananjaytech.messages.chat.talk

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.sensitiveContent
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.chat.text.daysFrom
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.CopyDisc
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.text.payColours
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.LocalCodesHiddenWhenShared
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.model.Message

private const val NoEndLife = 10 * 60_000L
private const val PassLife = 24 * 3_600_000L

/** The code of this message, for the colours of its words. */
internal val Message.otp: Detail.Otp? get() = insight?.takeIf { it.scamReasons.isEmpty() }?.detail as? Detail.Otp

/** When a code stops being useful. Without a stated end a one-time code counts for ten minutes, and the code of a visit or a service, such as a gate pass, for a day. */
internal fun Detail.Otp.endFor(message: Message): Long = expiresAt ?: (message.at + if (message.insight?.kind in Passes) PassLife else NoEndLife)

private val Passes = setOf(MessageKind.SERVICE, MessageKind.APPOINTMENT, MessageKind.TRAVEL)

/** On Android 15 and later nobody who watches a shared or recorded screen sees this part, when the user wants that. */
@Composable
internal fun Modifier.hiddenWhenShared(code: Boolean = true): Modifier = if (code && LocalCodesHiddenWhenShared.current) sensitiveContent(true) else this

/** A delivery code is needed until the end of its day. */
@Composable
internal fun Detail.Parcel.codeIsOver(message: Message, today: Long): Boolean = LocalTimeText.current.daysFrom(today, expectedAt ?: message.at) < 0

/** A code that is over, or not the newest: flat, but still easy to read and to copy. Only what a payment is about keeps its colours. */
@Composable
internal fun QuietCode(purpose: AnnotatedString, code: String, meta: String, copied: Boolean, onCopy: () -> Unit, modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    val type = AppTheme.type
    val haptics = AppTheme.haptics
    val copy = stringResource(if (copied) DesignR.string.common_copied else DesignR.string.common_copy)
    Row(
        modifier.hiddenWhenShared().fillMaxWidth().clip(AppTheme.shapes.card).drawBehind { drawRect(colors.track) }.padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
            AppText(purpose.payColours(colors.track), style = type.value, color = colors.inkSoft, maxLines = 2)
            AppText(code, Modifier.semantics { contentDescription = code.filterNot { it == ' ' }.toList().joinToString(" ") }, type.figure, colors.ink)
            AppText(meta, style = type.meta, color = colors.inkSoft, maxLines = 2)
        }
        Box(
            Modifier.smallTap(haptic = false) { haptics.confirm(); onCopy() }.size(40.dp).semantics { contentDescription = copy }, Alignment.Center,
        ) { CopyDisc(copied, 40.dp, { colors.card }) { colors.ink } }
    }
}
