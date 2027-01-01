package com.dhananjaytech.messages.chat.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dhananjaytech.messages.chat.DetailNav
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.LoadingCards
import com.dhananjaytech.messages.chat.common.LockGate
import com.dhananjaytech.messages.chat.common.LockedPage
import com.dhananjaytech.messages.chat.common.PeopleSheet
import com.dhananjaytech.messages.chat.common.TellProblem
import com.dhananjaytech.messages.chat.common.copyText
import com.dhananjaytech.messages.chat.common.phoneSaysCopied
import com.dhananjaytech.messages.chat.common.rememberKey
import com.dhananjaytech.messages.chat.talk.LinkSheet
import com.dhananjaytech.messages.chat.talk.ReportSheet
import com.dhananjaytech.messages.chat.talk.hiddenWhenShared
import com.dhananjaytech.messages.chat.talk.rememberToday
import com.dhananjaytech.messages.chat.talk.sharedMessage
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.chat.text.rememberTimeText
import com.dhananjaytech.messages.chat.text.trusted
import com.dhananjaytech.messages.chat.text.withCoveredAmounts
import com.dhananjaytech.messages.chat.write.SharedFiles
import com.dhananjaytech.messages.chat.write.styleOf
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppMenu
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.MenuItem
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.PageHeader
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SimTag
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.glass.BarAction
import com.dhananjaytech.messages.design.glass.GlassActionBar
import com.dhananjaytech.messages.design.glass.glassBackdrop
import com.dhananjaytech.messages.design.glass.glassBarTop
import com.dhananjaytech.messages.design.glass.rememberGlassBackdrop
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.hasCode

@Composable
internal fun MessageDetail(graph: AppGraph, id: MessageId, nav: DetailNav, modifier: Modifier) {
    val context = LocalContext.current
    val model = viewModel(key = "detail-${id.value}") { DetailModel(graph, id, SharedFiles(context)) }
    val loaded by model.state.collectAsStateWithLifecycle()
    val unlock = rememberKey(graph)
    var last by remember { mutableStateOf<DetailState?>(null) }
    var leaving by remember { mutableStateOf(false) }
    // While the page goes away it keeps what it showed, also when the message is already in the bin.
    val state = loaded?.value ?: last.takeIf { leaving }
    SideEffect { loaded?.value?.let { last = it } }
    CompositionLocalProvider(LocalTimeText provides rememberTimeText(graph)) {
        when {
            loaded == null -> Page(modifier) { Column(Modifier.statusBarsPadding()) { PageHeader("", onBack = nav.back); LoadingCards(Modifier.padding(top = 6.dp)) } }
            state == null -> Page(modifier) {
                Column(Modifier.statusBarsPadding()) { PageHeader("", onBack = nav.back) }
                EmptyState(stringResource(R.string.chat_message_gone), LineIcons.Message.ref, Modifier.align(Alignment.Center))
            }
            else -> LockGate(graph, state.message.conversationId, { part -> Page(modifier) { LockedPage(part, unlock, nav.back) } }, state.isPayment) {
                LaunchedEffect(model, state.message.waiting == null) { model.read() }
                DetailPage(graph, model, nav, state, modifier) { leaving = it }
            }
        }
    }
}

@Composable
private fun DetailPage(graph: AppGraph, model: DetailModel, nav: DetailNav, state: DetailState, modifier: Modifier, leaving: (Boolean) -> Unit) {
    val context = LocalContext.current
    val colors = AppTheme.colors
    val haptics = AppTheme.haptics
    val toast = rememberToastState()
    val backdrop = rememberGlassBackdrop()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val categories by graph.categories.categories.collectAsStateWithLifecycle(emptyList())
    val sims by graph.sims.sims.collectAsStateWithLifecycle()
    val today = rememberToday(graph.clock)
    var over by remember { mutableStateOf<DetailOver?>(null) }
    val copied = stringResource(DesignR.string.common_copied)
    TellProblem(model.problem, toast) { model.problem = null }
    val message = state.message
    val category = categories.firstOrNull { it.id == state.chat?.category }
    val tint = category?.let { Color(it.colour) } ?: colors.accentTone
    var open by rememberSaveable { mutableStateOf(false) }
    val hides = settings.money.hideAmounts && !open
    val cover = stringResource(R.string.chat_hidden_amount)
    val text = remember(message.body, message.insight, hides) { if (hides) message.body.withCoveredAmounts(cover, message.insight?.detail) else message.body }
    var spot by remember { mutableStateOf<Spot?>(null) }
    val ui = DetailUi(
        graph, model, nav, state, category, sims, settings, today, tint, context,
        copy = { text, secret ->
            context.copyText(text, secret, message.id)
            haptics.confirm()
            if (!phoneSaysCopied) toast.show(copied)
        },
        show = { over = it }, leaving = leaving,
        // The places in the covered text are not the places in the text itself.
        hides = hides, reveal = { spot = null; open = true }, text = text, spot = spot, point = { spot = Spot(it, (spot?.turn ?: 0) + 1) },
    )
    val reasons = message.insight?.scamReasons.orEmpty()
    val calm = model.cleared || state.chat?.trusted == true
    val scam = reasons.isNotEmpty() && settings.spam.scamWarnings && !calm
    val detail = state.shown
    val glow = when {
        scam -> colors.danger
        detail is Detail.Transaction -> if (detail.status != Detail.Transaction.Status.DONE) colors.warn else if (!detail.directionSure) tint else if (detail.incoming) colors.moneyIn else colors.moneyOut
        detail is Detail.Balance -> TileTint.Teal
        else -> tint
    }
    val spam = !calm && (state.chat?.category == CategoryId.SPAM || message.insight?.kind == MessageKind.SPAM)
    val narrow = LocalWindowInfo.current.containerDpSize.width < 360.dp
    Box(modifier) {
        Page(Modifier.hiddenWhenShared(message.hasCode).glassBackdrop(backdrop), glow = { glow }) {
            Column(Modifier.fillMaxWidth().statusBarsPadding().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)), horizontalAlignment = Alignment.CenterHorizontally) {
                PageHeader(if (scam) stringResource(R.string.chat_scam_warning) else titleOf(state, detail), onBack = nav.back) {
                    sims.styleOf(message.simId)?.let { SimTag(it, short = AppTheme.bigText || narrow) }
                    More(ui) { over = it }
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    Arrangement.spacedBy(10.dp),
                ) {
                    val first = state.smsFirst(scam)
                    if (first) OriginalCard(ui, scam)
                    if (scam || detail != null || spam) Column(Modifier.fillMaxWidth().sharedMessage(message.id), Arrangement.spacedBy(10.dp)) {
                        when {
                            scam -> ScamTop(ui, reasons)
                            detail is Detail.Transaction -> PaymentTop(ui, detail)
                            detail is Detail.Bill -> BillTop(ui, detail)
                            detail is Detail.Balance -> BalanceTop(ui, detail)
                            detail is Detail.Otp -> CodeTop(ui, detail)
                            detail is Detail.Trip -> TripTop(ui, detail)
                            detail is Detail.Parcel -> ParcelTop(ui, detail)
                            detail is Detail.Event -> EventTop(ui, detail)
                            detail is Detail.Offer -> OfferTop(ui, detail)
                            else -> SpamButtons(ui)
                        }
                    }
                    if (!first) OriginalCard(ui, scam, alone = !scam && detail == null && !spam && !state.ignored)
                    if (scam) AppButton(stringResource(R.string.chat_not_a_scam), { model.notScam() }, Modifier.fillMaxWidth(), ButtonKind.Quiet, height = 54.dp)
                    else if (!spam && !state.ignored && (detail == null || detail is Detail.Offer)) Facts(listOf(similarOrRemind(ui)))
                    if (!scam && detail is Detail.Otp && message.insight?.kind == MessageKind.OTP) Facts(listOf(Fact(LineIcons.Clock.ref, colors.accentTone, stringResource(R.string.chat_delete_codes), settings.otp.autoDelete.words()) { over = DetailOver.AutoDelete }))
                    Spacer(Modifier.height(glassBarTop() + 16.dp))
                }
            }
        }
        GlassActionBar(barActions(ui, reminds = !scam && !spam && needsReminder(state)), Modifier.align(Alignment.BottomCenter), backdrop)
        ToastHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = glassBarTop() + 12.dp))
    }

    val dismiss = { over = null }
    when (val now = over) {
        null -> Unit
        DetailOver.Spending -> SpendingSheet(ui, dismiss)
        DetailOver.Move -> MoveSheet(ui, categories, dismiss)
        DetailOver.Forward -> PeopleSheet(
            graph, stringResource(R.string.chat_forward_to), dismiss,
            onPerson = { model.forward(listOf(it.address), null) { chat -> nav.openChat(chat, message.id) } },
            onGroup = { model.forward(emptyList(), it.id) { chat -> nav.openChat(chat, message.id) } },
            onNumber = { model.forward(listOf(it), null) { chat -> nav.openChat(chat, message.id) } },
        )
        DetailOver.AutoDelete -> AutoDeleteSheet(ui, dismiss)
        DetailOver.Correct -> remember { state.detail }?.let { CorrectSheet(ui, it, dismiss) }
        DetailOver.Report -> {
            val sent = stringResource(R.string.chat_report_sending)
            ReportSheet(graph, message, { words, sim -> model.report(words, sim) { haptics.confirm(); toast.show(sent) } }, dismiss)
        }
        is DetailOver.Link -> LinkSheet(now.link, now.stranger, { model.problem = it }, { if (!phoneSaysCopied) toast.show(copied) }, dismiss)
    }
}

/** True when the page has no "Remind me" of its own, as a bill, a ticket, a parcel and an ordinary message have. */
private fun needsReminder(state: DetailState): Boolean = when (state.shown) {
    is Detail.Transaction, is Detail.Balance, is Detail.Otp -> true
    is Detail.Offer, null -> state.ignored || state.detail is Detail.Transaction
    else -> false
}

/** An ordinary message can still become a reminder; "not a payment" can be taken back. */
@Composable
private fun similarOrRemind(ui: DetailUi): Fact = if (ui.state.detail is Detail.Transaction) correctFact(ui) else remindFact(ui)

@Composable
private fun titleOf(state: DetailState, detail: Detail?): String {
    val title = state.chat?.title ?: state.message.address
    return when (detail) {
        is Detail.Otp -> stringResource(DesignR.string.common_code)
        is Detail.Transaction -> stringResource(DesignR.string.common_payment)
        is Detail.Bill -> stringResource(DesignR.string.common_bill)
        is Detail.Parcel -> stringResource(R.string.chat_parcel)
        is Detail.Trip -> stringResource(detail.mode.ticketTitle())
        is Detail.Offer -> stringResource(R.string.chat_offer)
        is Detail.Event -> when (state.reminder?.kind) {
            ReminderKind.FILM -> stringResource(R.string.chat_film_ticket)
            ReminderKind.DOCTOR -> stringResource(DesignR.string.common_appointment)
            else -> stringResource(if (detail.seats.isEmpty()) DesignR.string.common_event else R.string.chat_ticket)
        }
        is Detail.Balance -> stringResource(DesignR.string.common_balance)
        null -> title
    }
}

@Composable
private fun More(ui: DetailUi, show: (DetailOver) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val chat = ui.state.chat
    Box {
        RoundButton(LineIcons.More, stringResource(DesignR.string.common_more), { open = true })
        AppMenu(
            open, { open = false },
            listOfNotNull(
                MenuItem(stringResource(R.string.chat_open_chat), LineIcons.Message) { ui.nav.openChat(ui.message.conversationId, ui.message.id) },
                if (ui.message.binnedAt == null) MenuItem(stringResource(R.string.chat_forward), LineIcons.OpenExternal) { show(DetailOver.Forward) } else null,
                MenuItem(stringResource(R.string.chat_mark_unread), LineIcons.MailOpen) { ui.leave(ConversationAction.MARK_UNREAD) },
                if (chat?.pinned == true) MenuItem(stringResource(R.string.chat_unpin_chat), LineIcons.PinFilled) { ui.model.apply(ConversationAction.UNPIN) }
                else MenuItem(stringResource(R.string.chat_pin_chat), LineIcons.Pin) { ui.model.apply(ConversationAction.PIN) },
                MenuItem(stringResource(R.string.chat_archive_chat), LineIcons.Archive) { ui.leave(ConversationAction.ARCHIVE) },
                if (chat?.blocked == true) MenuItem(stringResource(R.string.chat_unblock), LineIcons.ShieldCheck) { ui.model.apply(ConversationAction.UNBLOCK) }
                else MenuItem(stringResource(R.string.chat_block_sender), LineIcons.ShieldAlert, danger = true) { ui.leave(ConversationAction.BLOCK) },
            ),
        )
    }
}

/** Everything in the bar works on this one message; what works on the whole chat is in the menu. */
@Composable
private fun barActions(ui: DetailUi, reminds: Boolean): List<BarAction> {
    val message = ui.message
    val copy = BarAction(LineIcons.Copy, stringResource(R.string.chat_copy_text)) {
        // Also after one tap has opened the amounts of this page.
        val amounts = ui.settings.money.hideAmounts && message.body.withCoveredAmounts("", message.insight?.detail) != message.body
        ui.copy(message.body, message.hasCode || amounts)
    }
    if (message.binnedAt != null) {
        return listOf(BarAction(LineIcons.Reset, stringResource(DesignR.string.common_restore)) { ui.model.apply(MessageAction.RESTORE) }, copy)
    }
    return listOfNotNull(
        BarAction(if (message.starred) LineIcons.StarFilled else LineIcons.Star, stringResource(if (message.starred) R.string.chat_starred else DesignR.string.common_star)) {
            ui.model.apply(if (message.starred) MessageAction.UNSTAR else MessageAction.STAR)
        },
        copy,
        BarAction(LineIcons.Move, stringResource(DesignR.string.common_move)) { ui.show(DetailOver.Move) },
        if (reminds) BarAction(LineIcons.Bell, stringResource(DesignR.string.common_remind_me)) { ui.nav.editReminder(ui.state.reminder?.id, message.id) } else null,
        BarAction(LineIcons.Trash, stringResource(DesignR.string.common_delete)) { ui.leave(MessageAction.DELETE) },
    )
}
