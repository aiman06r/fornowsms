package com.dhananjaytech.messages.chat.detail

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.TicketBack
import com.dhananjaytech.messages.chat.common.TurnOver
import com.dhananjaytech.messages.chat.common.rememberCue
import com.dhananjaytech.messages.chat.common.rememberTurned
import com.dhananjaytech.messages.chat.talk.QuietCode
import com.dhananjaytech.messages.chat.talk.codeIsOver
import com.dhananjaytech.messages.chat.talk.parcelTime
import com.dhananjaytech.messages.chat.talk.words
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.chat.text.groupCode
import com.dhananjaytech.messages.chat.text.placeOfDay
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.CodeTicket
import com.dhananjaytech.messages.design.component.DetailHeader
import com.dhananjaytech.messages.design.component.HeaderStub
import com.dhananjaytech.messages.design.component.OrdersColor
import com.dhananjaytech.messages.design.component.StepLine
import com.dhananjaytech.messages.design.component.Tag
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.spendIcon
import com.dhananjaytech.messages.design.motion.LocalMotion
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.intel.Detail
import kotlinx.coroutines.delay

@Composable
internal fun ParcelTop(ui: DetailUi, parcel: Detail.Parcel) {
    val haptics = AppTheme.haptics
    val time = LocalTimeText.current
    val delivered = parcel.stage == Detail.Parcel.Stage.DELIVERED
    val open = !delivered && parcel.stage != Detail.Parcel.Stage.RETURNED
    val code = parcel.deliveryCode
    val seller = parcel.courier ?: ui.title
    val first = remember { code }
    val icon = spendIcon(ui.state.spend ?: ui.message.insight?.topic) ?: CategoryIcon.Shopping
    val hasStub = open && code == null && parcel.expectedAt != null
    val late = parcel.stage == Detail.Parcel.Stage.DELAYED
    val expected = remember(ui.text, parcel.expectedAt) { parcel.expectedAt?.let { ui.text.placeOfDay(time.dateTime(it), time.dateTime(ui.message.at)) } }
    if (code != null && open) {
        var torn by rememberSaveable(code) { mutableStateOf(false) }
        // A code that arrives while the page is open lifts into place.
        val motion = AppTheme.motion
        val rise = remember(code) { Animatable(if (code != first && motion.full) 1f else 0f) }
        LaunchedEffect(code) { rise.animateTo(0f, motion.tween(180)) }
        val item = parcel.item ?: ui.title
        val shown = groupCode(code, ui.settings.otp.grouping)
        val meta = listOfNotNull(seller.takeIf { it != item }, parcelTime(parcel, ui.today)).joinToString(" · ")
        val copy = { torn = true; ui.copy(code, true) }
        if (parcel.codeIsOver(ui.message, ui.today)) QuietCode(AnnotatedString(item), shown, meta, torn, copy)
        else TurnOver(rememberTurned(ui.message.id), { turn -> CodeTicket(item, shown, meta, copy, turn.graphicsLayer { translationY = 6.dp.toPx() * rise.value }, copied = torn, color = OrdersColor.Ticket) }) { turn ->
            TicketBack(ui.text, OrdersColor.Ticket, turn)
        }
    } else {
        val at = parcel.expectedAt?.takeIf { open }
        DetailHeader(
            parcel.item ?: ui.title, seller.takeIf { it != (parcel.item ?: ui.title) }, ui.tint,
            at?.let { HeaderStub(stringResource(R.string.chat_arrives), time.near(it, ui.today), icon.ref, stringResource(icon.label)) { ui.show(DetailOver.Spending) } }, Modifier.pointsTo(ui, expected.takeIf { at != null }), smallHero = true,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Tag(stringResource(parcel.stage.words()), if (late) AppTheme.colors.error else if (delivered) AppTheme.colors.moneyIn else ui.tint, icon = if (late) LineIcons.Alert else if (delivered) LineIcons.Check else LineIcons.Box)
                if (late) PauseBars(AppTheme.colors.error)
            }
        }
    }
    Steps(parcel.stage)
    Facts(
        listOfNotNull(
            if (open) Fact(LineIcons.Check.ref, AppTheme.colors.moneyIn, stringResource(DesignR.string.common_mark_delivered)) { haptics.confirm(); ui.model.done(true) } else null,
            if (delivered && ui.state.reminder?.settled == true) Fact(LineIcons.Reset.ref, TileTint.Orange, stringResource(R.string.chat_not_delivered)) { ui.model.done(false) } else null,
            parcel.orderId?.let { copyFact(ui, stringResource(R.string.chat_order_number), it, LineIcons.Bill) },
            parcel.trackingId?.let { copyFact(ui, stringResource(R.string.chat_tracking_number), it) },
            parcel.amount?.let { amountFact(ui, LineIcons.Rupee.ref, TileTint.Grey, stringResource(DesignR.string.common_amount), it) },
            if (open) remindFact(ui) else null,
            // Without a stub the category has its own row.
            if (hasStub) null else Fact(icon.ref, null, stringResource(DesignR.string.common_category), stringResource(icon.label)) { ui.show(DetailOver.Spending) },
            correctFact(ui),
        ),
    )
}

private val stops = listOf(Detail.Parcel.Stage.ORDERED, Detail.Parcel.Stage.SHIPPED, Detail.Parcel.Stage.OUT_FOR_DELIVERY, Detail.Parcel.Stage.DELIVERED)

/** Four stops with the bag at the one the last message named. A late parcel stays "On the way": that is where it is. A returned one says so. */
@Composable
private fun Steps(stage: Detail.Parcel.Stage) {
    val colors = AppTheme.colors
    val off = stage == Detail.Parcel.Stage.DELAYED || stage == Detail.Parcel.Stage.RETURNED
    val now = if (off) 1 else stops.indexOf(stage)
    val ink = if (off) colors.error else OrdersColor.Steps
    val names = stops.mapIndexed { i, stop -> stringResource((if (stage == Detail.Parcel.Stage.RETURNED && i == now) stage else stop).words()) }
    AppCard(Modifier.clearAndSetSemantics { contentDescription = names[now] }) {
        if (AppTheme.bigText) {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
                names.forEachIndexed { i, name ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(40.dp), Alignment.Center) {
                            if (i == now) AppIcon(CategoryIcon.Shopping.ref, size = 40.dp)
                            else Box(Modifier.size(12.dp).drawBehind { drawCircle(if (i < now) ink else colors.trackStrong) })
                        }
                        AppText(name, style = if (i == now) AppTheme.type.bodyStrong else AppTheme.type.body, color = if (i == now) colors.ink else colors.inkSoft)
                    }
                }
            }
            return@AppCard
        }
        // A late parcel does not ride on: the bag stands still.
        val motion = AppTheme.motion
        CompositionLocalProvider(LocalMotion provides if (off && motion.full) motion.copy(level = MotionLevel.Reduced) else motion) {
            StepLine(names, now, Modifier.padding(horizontal = 6.dp, vertical = 14.dp), ink, CategoryIcon.Shopping.ref)
        }
    }
}

/** The sign for "pause" beside the word Delayed. It shows once and goes. */
@Composable
private fun PauseBars(tint: Color) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    var over by rememberSaveable { mutableStateOf(false) }
    if (over || !motion.marks(editing = false)) return
    val stop = rememberCue(true, 160, editing = false)
    val stays = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        delay(600)
        stays.animateTo(0f, motion.fade())
        over = true
    }
    Spacer(
        Modifier.size(9.dp, 12.dp).drawBehind {
            val high = stop.size(0f, 5f, 10f, 8f).dp.toPx()
            val wide = 3.dp.toPx()
            for (x in listOf(0f, size.width - wide)) drawRoundRect(colors.tones(tint).ink, Offset(x, (size.height - high) / 2), Size(wide, high), CornerRadius(1.dp.toPx()), alpha = stop.alpha * stays.value)
        },
    )
}
