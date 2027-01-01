package com.dhananjaytech.messages.chat.detail

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.DetailNav
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.openAddress
import com.dhananjaytech.messages.chat.text.TextLink
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.settings.AppSettings

/** What lies over a detail page. One at a time. */
internal sealed interface DetailOver {
    data object Spending : DetailOver
    data object Move : DetailOver
    data object Forward : DetailOver
    data object Correct : DetailOver
    data object Report : DetailOver
    data object AutoDelete : DetailOver
    data class Link(val link: TextLink, val stranger: Boolean) : DetailOver
}

/** Words in the SMS that a tapped fact came from. [turn] grows with each tap, so the line under them is drawn again. */
internal class Spot(val words: IntRange, val turn: Int)

/** What every part of a detail page needs. */
@Stable
internal class DetailUi(
    val graph: AppGraph, val model: DetailModel, val nav: DetailNav, val state: DetailState, val category: Category?, val sims: List<Sim>,
    val settings: AppSettings, val today: Long, val tint: Color, private val context: Context,
    /** Copies text; true for a code, which stays out of the clipboard preview. */
    val copy: (String, Boolean) -> Unit,
    val show: (DetailOver) -> Unit,
    /** True: the page keeps what it shows, because it goes away. */
    private val leaving: (Boolean) -> Unit,
    /** Every amount on the page is covered; one tap on any of them opens them all. */
    val hides: Boolean = false, val reveal: () -> Unit = {},
    /** The SMS as this page shows it. */
    val text: String = state.message.body,
    val spot: Spot? = null, val point: (IntRange) -> Unit = {},
) {
    val message: Message get() = state.message
    val title: String get() = state.chat?.title ?: state.message.address

    /** Does it, and goes back when it is done. */
    fun leave(action: MessageAction) = leaveBy { model.apply(action, it) }
    fun leave(action: ConversationAction) = leaveBy { model.apply(action, it) }

    private fun leaveBy(act: ((Boolean) -> Unit) -> Unit) {
        leaving(true)
        act { done -> if (done) nav.back() else leaving(false) }
    }

    fun open(link: TextLink, stranger: Boolean) {
        if (stranger || settings.screens.chat.linkPreviewWarning) show(DetailOver.Link(link, stranger)) else openNow(link.target)
    }

    fun openNow(address: String) {
        if (!context.openAddress(address)) model.problem = R.string.chat_no_app
    }
}

/** A fact that shows, with a tap, the [words] of the SMS it was read from. */
@Composable
internal fun Modifier.pointsTo(ui: DetailUi, words: IntRange?): Modifier =
    if (words == null) this else smallTap(stringResource(R.string.chat_show_in_sms), shape = RoundedCornerShape(8.dp)) { ui.point(words) }

/** One fact with an icon. A category icon has its own colour: [color] null. */
internal class Fact(val icon: IconRef, val color: Color?, val title: String, val value: String? = null, val arrow: Boolean = true, /** A tap copies [value] and opens nothing. */ val copies: Boolean = false, val onClick: (() -> Unit)? = null)

@Composable
internal fun Facts(facts: List<Fact>) {
    if (facts.isEmpty()) return
    AppCard {
        facts.forEachIndexed { i, fact ->
            SettingRow(fact.title, value = fact.value, divider = i > 0, leading = { IconTile(fact.icon, color = fact.color ?: Color.Unspecified, size = 32.dp) }, arrow = fact.arrow && !fact.copies && fact.onClick != null, onClick = fact.onClick, trailing = if (fact.copies) CopySign else null)
        }
    }
}

private val CopySign: @Composable () -> Unit = { val colors = AppTheme.colors; AppIcon(LineIcons.Copy, { colors.inkSoft }, size = 17.dp) }

/** A number that a tap copies. */
@Composable
internal fun copyFact(ui: DetailUi, title: String, value: String, icon: ImageVector = LineIcons.Tag): Fact =
    Fact(icon.ref, AppTheme.colors.accentTone, title, value, copies = true) { ui.copy(value, false) }

/** "1 day before", "On the day", or "Off". */
@Composable
internal fun Reminder?.alertText(): String {
    val alert = this?.takeIf { !it.done }?.alerts?.maxByOrNull { it.daysBefore } ?: return stringResource(if (this == null || done) DesignR.string.common_off else DesignR.string.common_on_the_day)
    return if (alert.daysBefore == 0) stringResource(DesignR.string.common_on_the_day) else pluralStringResource(R.plurals.chat_days_before, alert.daysBefore, alert.daysBefore)
}

@Composable
internal fun remindFact(ui: DetailUi): Fact =
    Fact(LineIcons.Bell.ref, TileTint.Orange, stringResource(DesignR.string.common_remind_me), ui.state.reminder.alertText()) { ui.nav.editReminder(ui.state.reminder?.id, ui.message.id) }

@Composable
internal fun correctFact(ui: DetailUi): Fact =
    Fact(LineIcons.Pencil.ref, TileTint.Sky, stringResource(DesignR.string.common_correct_the_details)) { ui.show(DetailOver.Correct) }

@Composable
internal fun similarFact(ui: DetailUi): Fact =
    Fact(LineIcons.Search.ref, AppTheme.colors.accentTone, stringResource(R.string.chat_similar)) { ui.nav.openChat(ui.message.conversationId, ui.message.id) }

/** Two buttons side by side; one under the other when the text is large. */
@Composable
internal fun ButtonPair(modifier: Modifier = Modifier, first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    FlowRow(modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(10.dp), maxItemsInEachRow = if (AppTheme.bigText) 1 else 2) {
        first(Modifier.weight(1f))
        second(Modifier.weight(1f))
    }
}
