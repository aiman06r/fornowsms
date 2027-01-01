package com.dhananjaytech.messages.chat.detail

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.Cue
import com.dhananjaytech.messages.chat.common.rememberCue
import com.dhananjaytech.messages.chat.talk.BubbleText
import com.dhananjaytech.messages.chat.talk.Parts
import com.dhananjaytech.messages.chat.talk.ScamText
import com.dhananjaytech.messages.chat.talk.Underline
import com.dhananjaytech.messages.chat.talk.openPart
import com.dhananjaytech.messages.chat.talk.otp
import com.dhananjaytech.messages.chat.talk.places
import com.dhananjaytech.messages.chat.talk.visible
import com.dhananjaytech.messages.chat.text.LinkKind
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.chat.text.findLinks
import com.dhananjaytech.messages.chat.text.sentence
import com.dhananjaytech.messages.chat.text.withCoveredAmounts
import com.dhananjaytech.messages.chat.text.words
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.label
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.intel.Why
import com.dhananjaytech.messages.intel.WhyCode
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.Message

/**
 * The message exactly as it arrived, and why it is in its tab. [alone]: nothing stands above it on the page, so its
 * words are the page. With "Hide amounts" on they are covered here too, until one tap on any amount.
 */
@Composable
internal fun OriginalCard(ui: DetailUi, scam: Boolean, alone: Boolean = false) {
    val colors = AppTheme.colors
    val time = LocalTimeText.current
    val message = ui.message
    val body = ui.text
    var why by rememberSaveable { mutableStateOf(false) }
    val tones = colors.tones(ui.tint)
    val cover = stringResource(R.string.chat_hidden_amount)
    val reasons = remember(message, ui.state.chat?.why, ui.hides) {
        reasonsOf(message, ui.state.chat?.why.orEmpty()).map { if (ui.hides) it.copy(evidence = it.evidence?.withCoveredAmounts(cover, message.insight?.detail)) else it }
    }
    // One phrase that is in the message only once is tied to its reason by the same line.
    val source = remember(body, reasons) {
        val links = findLinks(body)
        reasons.firstNotNullOfOrNull { reason ->
            val place = reason.words?.let { body.places(it).singleOrNull() }?.takeIf { here -> links.none { it.range.first <= here.last && here.first <= it.range.last } }
            place?.let { reason to it }
        }
    }
    val tie = rememberCue(why && source != null, 220, editing = false)
    val spot = ui.spot.takeUnless { why }
    val found = rememberCue(spot != null, 220, editing = true, key = spot?.turn ?: 0)
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(ui.spot) {
        if (ui.spot == null) return@LaunchedEffect
        why = false
        view.bringIntoView()
    }
    AppCard(Modifier.bringIntoViewRequester(view)) {
        if (alone) Spacer(Modifier.height(14.dp))
        else OriginalHead(ui, scam)
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp).drawBehind { drawRoundRect(colors.track, cornerRadius = CornerRadius(16.dp.toPx())) }
                .then(if (ui.hides && body != message.body) Modifier.clip(RoundedCornerShape(16.dp)).tap(label = stringResource(R.string.chat_show_amount), onClick = ui.reveal) else Modifier)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            Arrangement.spacedBy(5.dp),
        ) {
            AppText(listOf(time.fullDay(time.date(message.at)), time.time(message.at), message.address).joinToString(" · ") { it.unbroken() }, style = AppTheme.type.section, color = colors.inkSoft)
            // A company's name can be copied; its sender IDs cannot.
            val others = ui.state.chat?.takeIf { it.kind == ConversationKind.COMPANY }?.senderIds.orEmpty() - message.address
            if (others.isNotEmpty()) OtherSenders(others)
            val parts = remember(message.parts) { message.parts.visible() }
            if (parts.isNotEmpty()) {
                val context = LocalContext.current
                Parts(parts, colors.ink, { if (!context.openPart(it)) ui.model.problem = R.string.chat_no_app })
            }
            if (scam) {
                ScamText(message, body, colors.ink, marked = true) { ui.open(it, stranger = true) }
            } else if (body.isNotEmpty()) {
                val marks = if (why) reasons.flatMap { reason -> listOfNotNull(reason.words?.let { body.indexOf(it) to it.length }?.takeIf { it.first >= 0 }) } else emptyList()
                val known = ui.state.chat?.participants?.any { it.isSavedContact } == true
                BubbleText(
                    body, colors.ink, 1f, style = if (alone) AppTheme.type.body else AppTheme.type.bubble, marks = marks.map { (at, length) -> at until at + length }, mark = tones.mark,
                    underline = if (spot != null) Underline(spot.words, found) { tones.ink } else source?.let { (_, place) -> Underline(place, tie) { tones.ink } }, code = message.otp, ground = colors.track,
                ) { link -> ui.open(link, stranger = !known && ui.state.chat?.kind != ConversationKind.COMPANY && link.kind == LinkKind.WEB) }
            }
        }
        if (scam || reasons.isEmpty()) {
            Spacer(Modifier.height(14.dp))
            return@AppCard
        }
        WhyRow(ui, why, tones.ink) { why = !why }
        val motion = AppTheme.motion
        AnimatedVisibility(
            why, enter = expandVertically(motion.tween()) + fadeIn(motion.fade()), exit = shrinkVertically(motion.tween()) + fadeOut(motion.fade()),
        ) { Reasons(reasons, source?.first, tie, tones.ink, message.insight?.confidence?.takeIf { ui.settings.developer.showConfidence }) }
    }
}

/** One short line for the other sender IDs of a company. A tap opens the list. */
@Composable
private fun OtherSenders(others: List<String>) {
    val ink = AppTheme.colors.inkSoft
    val all = others.joinToString(", ") { it.unbroken() }
    if (others.size == 1) return AppText(stringResource(R.string.chat_also_from, all), style = AppTheme.type.section, color = ink, maxLines = 1)
    val motion = AppTheme.motion
    var open by rememberSaveable { mutableStateOf(false) }
    val turn = animateFloatAsState(if (open) 180f else 0f, motion.tween(), label = "senders")
    val flip = { open = !open }
    Column {
        Row(
            Modifier.smallTap(onClick = flip).semantics { if (open) collapse { flip(); true } else expand { flip(); true } },
            Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
        ) {
            AppText(pluralStringResource(R.plurals.chat_more_senders, others.size, others.size), Modifier.weight(1f, fill = false), AppTheme.type.section, ink, maxLines = 1)
            AppIcon(LineIcons.ChevronDown, Modifier.graphicsLayer { rotationZ = turn.value }, 14.dp, ink)
        }
        AnimatedVisibility(open, enter = expandVertically(motion.tween()) + fadeIn(motion.fade()), exit = shrinkVertically(motion.tween()) + fadeOut(motion.fade())) {
            AppText(all, Modifier.padding(top = 5.dp), AppTheme.type.section, ink)
        }
    }
}

/** A phone number, a date or a time never breaks over two lines. */
private fun String.unbroken(): String = replace(' ', '\u00a0')

private val byUser = setOf(WhyCode.MOVED, WhyCode.RULE, WhyCode.CORRECTION, WhyCode.BLOCKED, WhyCode.ALLOWED, WhyCode.NOT_SURE, WhyCode.KNOWN_PERSON)

/** The user's own choice for the chat comes first, then what the engine read in this message. */
private fun reasonsOf(message: Message, chat: List<Why>): List<Why> {
    val own = message.insight?.why.orEmpty()
    val unsure = (message.insight?.confidence ?: 1f) < 0.6f && own.none { it.code == WhyCode.UNSURE || it.code == WhyCode.NOT_SURE }
    return (chat.filter { it.code in byUser } + own + listOfNotNull(Why(WhyCode.UNSURE).takeIf { unsure })).distinct()
}

@Composable
private fun WhyRow(ui: DetailUi, open: Boolean, ink: Color, onClick: () -> Unit) {
    val turn = animateFloatAsState(if (open) 180f else 0f, AppTheme.motion.tween(), label = "chevron")
    val tab = ui.category?.label() ?: stringResource(DesignR.string.common_category_other)
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp).tap(onClick = onClick)
            .semantics { if (open) collapse { onClick(); true } else expand { onClick(); true } }
            .heightIn(min = 52.dp).padding(horizontal = 18.dp, vertical = 6.dp),
        Arrangement.spacedBy(9.dp), Alignment.CenterVertically,
    ) {
        AppIcon(LineIcons.Help, size = 19.dp, tint = ink)
        AppText(stringResource(R.string.chat_why, tab), Modifier.weight(1f), AppTheme.type.value, ink)
        AppIcon(LineIcons.ChevronDown, Modifier.graphicsLayer { rotationZ = turn.value }, 18.dp, ink)
    }
}

@Composable
private fun Reasons(reasons: List<Why>, tied: Why?, tie: Cue, ink: Color, confidence: Float?) {
    val colors = AppTheme.colors
    Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 16.dp), Arrangement.spacedBy(10.dp)) {
        reasons.forEach { why ->
            FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(5.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                why.words?.let { words ->
                    AppText(
                        words, Modifier.drawBehind {
                            drawRoundRect(colors.track, cornerRadius = CornerRadius(7.dp.toPx()))
                            if (why != tied) return@drawBehind
                            val edge = 8.dp.toPx()
                            val long = (size.width - 2 * edge) * tie.size(0f, 0.45f, 0.9f, 1f)
                            val from = if (layoutDirection == LayoutDirection.Rtl) size.width - edge else edge
                            val y = size.height - 3.dp.toPx()
                            if (long > 0f) drawLine(ink, Offset(from, y), Offset(if (from > edge) from - long else from + long, y), 2.dp.toPx(), alpha = tie.alpha)
                        }.padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 6.dp),
                        AppTheme.type.section, maxLines = 2,
                    )
                }
                AppText(stringResource(why.code.sentence()), style = AppTheme.type.value, color = colors.inkSoft)
            }
        }
        if (confidence != null) AppText(stringResource(R.string.chat_confidence, (confidence * 100).toInt()), style = AppTheme.type.value, color = colors.inkSoft)
    }
}
