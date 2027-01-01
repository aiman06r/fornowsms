@file:OptIn(ExperimentalCoroutinesApi::class)

package com.dhananjaytech.messages.chat.talk

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.compose.collectAsLazyPagingItems
import com.dhananjaytech.messages.chat.ChatNav
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.AccessNotice
import com.dhananjaytech.messages.chat.common.AskForAlarms
import com.dhananjaytech.messages.chat.common.ChatTheme
import com.dhananjaytech.messages.chat.common.LoadingBubbles
import com.dhananjaytech.messages.chat.common.LockGate
import com.dhananjaytech.messages.chat.common.LockedPage
import com.dhananjaytech.messages.chat.common.Notice
import com.dhananjaytech.messages.chat.common.PeopleSheet
import com.dhananjaytech.messages.chat.common.Speaker
import com.dhananjaytech.messages.chat.common.TellProblem
import com.dhananjaytech.messages.chat.common.Wallpaper
import com.dhananjaytech.messages.chat.common.addOrShowContact
import com.dhananjaytech.messages.chat.common.copyText
import com.dhananjaytech.messages.chat.common.forwarded
import com.dhananjaytech.messages.chat.common.words
import com.dhananjaytech.messages.chat.common.isPayment
import com.dhananjaytech.messages.chat.common.needsLabelGround
import com.dhananjaytech.messages.chat.common.openAddress
import com.dhananjaytech.messages.chat.common.payment
import com.dhananjaytech.messages.chat.common.phoneSaysCopied
import com.dhananjaytech.messages.chat.common.rememberKey
import com.dhananjaytech.messages.chat.common.rememberMoneyClosed
import com.dhananjaytech.messages.chat.common.rememberSpeaker
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.chat.text.TextLink
import com.dhananjaytech.messages.chat.text.languageOf
import com.dhananjaytech.messages.chat.text.rememberTimeText
import com.dhananjaytech.messages.chat.text.soon
import com.dhananjaytech.messages.chat.text.spokenWords
import com.dhananjaytech.messages.chat.text.trusted
import com.dhananjaytech.messages.chat.write.AttachSheet
import com.dhananjaytech.messages.chat.write.Composer
import com.dhananjaytech.messages.chat.write.DraftChoices
import com.dhananjaytech.messages.chat.write.ComposerBar
import com.dhananjaytech.messages.chat.write.GroupSend
import com.dhananjaytech.messages.chat.write.LaterSheet
import com.dhananjaytech.messages.chat.write.SimSheet
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.MenuItem
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.WhenSheet
import com.dhananjaytech.messages.design.component.deafWhile
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.motion.AppMotion
import com.dhananjaytech.messages.design.motion.SendLift
import com.dhananjaytech.messages.design.motion.SendLiftLayer
import com.dhananjaytech.messages.design.motion.rememberSendLift
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.ScamReason
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessagePart
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimRule
import com.dhananjaytech.messages.model.chat
import com.dhananjaytech.messages.model.hasCode
import com.dhananjaytech.messages.model.mayHoldCode
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.with
import com.dhananjaytech.messages.model.signed
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull

/** What lies over the chat. One at a time. */
private sealed interface Over {
    /** The messages it shows or works on. When a lock covers one of them, this goes too. */
    val messages: List<Message> get() = emptyList()

    sealed interface One : Over {
        val message: Message
        override val messages get() = listOf(message)
    }

    data class Menu(val held: Held) : One { override val message get() = held.message }
    data class Part(override val message: Message) : One
    data class Forward(override val messages: List<Message>) : Over
    data class Remind(override val message: Message) : One
    data class Link(override val message: Message, val link: TextLink, val stranger: Boolean) : One
    data class Picture(override val message: Message, val part: MessagePart) : One
    data class Move(override val message: Message) : One
    data class Report(override val message: Message) : One
    data object Own : Over
    data object Attach : Over
    data object Later : Over
    data class Sims(val sends: Boolean) : Over
    data object People : Over
}

@Composable
internal fun Chat(graph: AppGraph, id: ConversationId, nav: ChatNav, modifier: Modifier, focus: MessageId?, ahead: ChatAhead?, focusRequest: Int, onNewestShown: (Boolean) -> Unit) {
    val context = LocalContext.current
    val model = viewModel(key = "chat-${id.value}") { ahead?.take(id) ?: ChatModel(graph, id, DraftChoices(context)) }
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val unlock = rememberKey(graph)
    CompositionLocalProvider(LocalTimeText provides rememberTimeText(graph)) {
        // A locked chat does not show its own wallpaper either: that can be a photo of the person.
        LockGate(graph, id, { part -> Page(modifier) { LockedPage(part, unlock, nav.back) } }) {
            ChatTheme(settings.chat(id).look, settings.look.autoUsesBlack) {
                val wallpaper = settings.look.with(settings.chat(id).look).chatWallpaper
                Wallpaper(wallpaper, modifier.fillMaxSize()) { ChatPage(graph, model, nav, focus, focusRequest, wallpaper.needsLabelGround, unlock, onNewestShown) }
            }
        }
    }
}

@Composable
private fun ChatPage(graph: AppGraph, model: ChatModel, nav: ChatNav, focus: MessageId?, focusRequest: Int, labelGround: Boolean, unlock: (LockScope) -> Unit, onNewestShown: (Boolean) -> Unit) {
    val context = LocalContext.current
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val haptics = AppTheme.haptics
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val time = LocalTimeText.current
    val toast = rememberToastState()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val loaded by model.conversation.collectAsStateWithLifecycle()
    val chat = loaded?.value
    val categories by model.categories.collectAsStateWithLifecycle()
    val sims by graph.sims.sims.collectAsStateWithLifecycle()
    val rule by model.replySim.collectAsStateWithLifecycle()
    val system by graph.system.state.collectAsStateWithLifecycle()
    val items = model.messages.collectAsLazyPagingItems()
    val list = rememberLazyListState()
    val today = rememberToday(graph.clock)
    // Android may end the app while the camera or a picker is open. The sheet is then there again and gets the picture.
    var attaching by rememberSaveable { mutableStateOf(false) }
    var over by remember { mutableStateOf<Over?>(if (attaching) Over.Attach else null) }
    SideEffect { attaching = over == Over.Attach }
    /** What the page showed at the tap that opened the sheets. It goes along from one sheet to the next. */
    var seen by remember { mutableStateOf<Composer.Seen?>(null) }
    val moneyClosed = rememberMoneyClosed(graph)
    val shown = over?.takeUnless { moneyClosed && it.messages.any { each -> each.isPayment } }
    // It does not come back with the unlock.
    if (over != null && shown == null) LaunchedEffect(moneyClosed) { over = null }
    val picked = model.picked?.let { all -> if (moneyClosed) all.filterValues { !it.isPayment } else all }?.ifEmpty { null }
    if (model.picked != picked) LaunchedEffect(moneyClosed) { model.picked = picked }
    val chosen = rememberUpdatedState(picked?.keys)
    val lift = rememberSendLift()
    var flash by remember { mutableStateOf<MessageId?>(null) }
    var finding by rememberSaveable { mutableStateOf(false) }
    var words by rememberSaveable { mutableStateOf("") }
    // Only read at a tap, so it is no state: the keyboard moves it at each frame.
    val textAt = remember { arrayOf(Rect.Zero) }
    val writes by remember(model) { derivedStateOf { model.composer.hasContent } }
    val box = remember { FocusRequester() }
    TellProblem(model.problem, toast) { model.problem = null }
    LifecycleStartEffect(model) { onStopOrDispose { model.saveDraft() } }

    val copied = stringResource(DesignR.string.common_copied)
    fun copy(text: String, secret: Boolean = false, source: MessageId? = null) {
        context.copyText(text, secret, source)
        haptics.confirm()
        if (!phoneSaysCopied) toast.show(copied)
    }
    /** Brings the message to the eye. False when it is not there, or when the user scrolls away first. */
    suspend fun bring(to: MessageId): Boolean {
        fun place() = items.itemSnapshotList.indexOfFirst { it?.id == to }
        val above = -(list.layoutInfo.viewportSize.height / 3)
        if (place() < 0) {
            val index = graph.messages.indexOf(model.id, to) ?: return false
            if (!items.reach(index)) return false
            if (place() < 0) {
                // Far away there are only empty places, and they load when they are on the screen.
                list.scrollToItem(index, above)
                withTimeoutOrNull(5_000) { snapshotFlow { list.isScrollInProgress || place() >= 0 }.first { it } }
                if (list.isScrollInProgress) return false
            }
        }
        val index = place()
        if (index >= 0) list.scrollToItem(index, above)
        return index >= 0
    }
    suspend fun jump(to: MessageId, onThere: () -> Unit = {}) {
        flash = null
        val found = try { bring(to) } finally { onThere() } // also when a finger stops it
        if (!found) return
        try {
            flash = to
            delay(1_600)
        } finally {
            if (flash == to) flash = null
        }
    }
    var opensAtNewest by key(focus?.value, focusRequest) { rememberSaveable { mutableStateOf(if (focus == null) true else null) } }
    if (focus != null) {
        LaunchedEffect(focus, focusRequest) {
            if (opensAtNewest != null) return@LaunchedEffect
            snapshotFlow { items.itemCount }.first { it > 0 }
            jump(focus) { opensAtNewest = !list.canScrollBackward }
        }
        val tell by rememberUpdatedState(onNewestShown)
        LaunchedEffect(focus, focusRequest) {
            snapshotFlow { opensAtNewest != null && list.firstVisibleItemIndex == 0 && items.itemCount > 0 && items.peek(0) != null }.first { it }
            tell(true)
        }
        DisposableEffect(focus, focusRequest) { onDispose { tell(false) } }
    }

    val textSize = model.pinch ?: settings.chat(model.id).look?.textScale ?: settings.look.textScale
    val scale = textSize / settings.look.textScale
    val category = categories.firstOrNull { it.id == chat?.category }
    val warns = settings.spam.scamWarnings && chat?.trusted != true
    val first = rememberFirstChoice(items.itemSnapshotList.items, warns, graph.clock, moneyClosed)
    val scamOf: (Message) -> Boolean = { warns && it.insight?.scamReasons?.isNotEmpty() == true }
    val isScam by rememberUpdatedState(scamOf)
    val warnLinks by rememberUpdatedState(settings.screens.chat.linkPreviewWarning)
    val current by rememberUpdatedState(chat)
    val key by rememberUpdatedState(unlock)
    val actions = remember(model) {
        MessageActions(
            // Words that only stand in for their message have no menu.
            hold = { message, place -> if (model.taps.none { it.message.id == message.id }) over = Over.Menu(Held(message, place() ?: Rect.Zero, place)) },
            open = nav.openMessage,
            link = { message, link ->
                val known = current?.participants?.any { it.isSavedContact } == true
                val reasons = message.insight?.scamReasons.orEmpty()
                val stranger = ScamReason.LINK_NOT_FROM_SENDER in reasons || ScamReason.SHORTENED_LINK in reasons || (!known && current?.kind != ConversationKind.COMPANY && link.host != null)
                when {
                    isScam(message) && !message.outgoing -> nav.openMessage(message.id)
                    warnLinks || (stranger && !message.outgoing) -> over = Over.Link(message, link, stranger && !message.outgoing)
                    !context.openAddress(link.target) -> model.problem = R.string.chat_no_app
                }
            },
            part = { message, part ->
                if (part.isImage) over = Over.Picture(message, part) else if (!context.openPart(part)) model.problem = R.string.chat_no_app
            },
            remind = { over = Over.Remind(it) },
            editReminder = { reminder, message -> nav.editReminder(reminder, message) },
            retry = { model.retry(it.id) }, cancel = { model.cancel(it.id) }, download = { model.download(it.id) }, changeTime = { over = Over.Move(it) },
            copyCode = { code, source -> copy(code, secret = true, source = source) },
            paid = { model.paid(it) },
            unlockMoney = { key(LockScope.MONEY) },
            held = { (over as? Over.Menu)?.message?.id }, picked = { chosen.value }, pick = model::pick,
        )
    }
    val allowed = system.isDefaultSmsApp && AppPermission.SMS in system.granted
    val sim = model.composer.sim(rule?.value, sims, settings.chat(model.id).simId)
    val asks = settings.chat(model.id).simId == null && settings.sims.replyWith.rule == SimRule.ASK

    /** [before]: what the page showed when the sheet opened that sends now. */
    fun send(with: Sim? = sim, at: Long? = model.composer.sendAt, before: Composer.Seen? = null) {
        if (!model.composer.hasContent) return
        if (sims.isEmpty()) {
            model.problem = R.string.chat_error_no_sim
            return
        }
        if (at != null && at <= graph.clock.now()) {
            model.composer.sendAt = at
            seen = before ?: model.composer.seen(sim)
            over = Over.Later
            return
        }
        if (with == null) {
            model.composer.sendAt = at
            seen = before ?: model.composer.seen(sim)
            over = Over.Sims(sends = true)
            return
        }
        if (before != null && !model.composer.stillAs(before, with)) return
        val text = model.composer.text.trimEnd()
        val textPlace = textAt[0]
        haptics.tap()
        val shows = motion.full && at == null && model.composer.files.isEmpty() && text.length < 400 && !text.mayHoldCode()
        val stands = Message(
            MessageId("tap:${UUID.randomUUID()}"), model.id, chat?.participants?.firstOrNull()?.address.orEmpty(), text.signed(settings.sending.signature), graph.clock.now(),
            outgoing = true, state = DeliveryState.SENDING, simId = with.id,
        )
        val tap = Sent(stands, if (items.itemCount > 0) items.peek(0)?.id else null, shows)
        if (shows && textPlace != Rect.Zero) {
            val edge = Offset(density.run { BubbleSide.toPx() }, density.run { BubbleTop.toPx() })
            lift.start(tap.key, AnnotatedString(stands.body), Rect(textPlace.topLeft - edge, textPlace.bottomRight + edge), textPlace.topLeft)
        } else lift.stop()
        model.send(with, at, tap) { lift.stop() }
        // "Ask each time": the SIM was chosen for this message, not for the next one.
        if (asks) model.composer.pickedSim = null
        // The user's own message is always shown. What comes later follows only a reader who is at the end.
        list.requestScrollToItem(0)
    }

    val ui = chat?.let {
        ChatUi(
            // Not what changes with every message, draft and look: each change here draws all messages on the screen again.
            it.copy(last = null, unreadCount = 0, draft = null, readThrough = null), moneyClosed, sims, settings.screens.chat, today, scale, warns, settings.money.hideAmounts, settings.otp.grouping, labelGround,
            category?.let { tab -> Color(tab.colour) } ?: colors.accentTone, graph.clock, actions,
        )
    }
    // Speech stops when Money is locked over the message that is read.
    val speaker = rememberSpeaker()
    var read by remember { mutableStateOf<Message?>(null) }
    if (moneyClosed && read?.isPayment == true) LaunchedEffect(speaker) { speaker.stop() }
    val said = stringResource(R.string.chat_said_link) to stringResource(R.string.chat_said_amount)
    fun readAloud(message: Message) {
        read = message
        val code = (message.insight?.detail as? Detail.Otp)?.code
        val hides = ui?.hidesAmounts(message) == true
        speaker.say(spokenWords(message.body, code, hides, said.first, said.second, message.insight?.detail), languageOf(message.body, Locale.getDefault())) { model.problem = R.string.chat_no_voice }
    }
    val newest = if (items.itemCount > 0) items.peek(0) else null
    var answered by rememberSaveable { mutableStateOf<String?>(null) }
    val trap = newest?.takeIf { !it.outgoing && scamOf(it) && !(moneyClosed && it.isPayment) && chat?.blocked == false && answered != it.id.value }
    val held = (shown as? Over.Menu)?.held
    Column(
        Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .then(if (held != null) Modifier.clearAndSetSemantics { } else Modifier),
    ) {
        if (picked != null) {
            PickHeader(picked.size) { model.picked = null }
        } else if (finding) {
            Find(graph, model.id, moneyClosed, words, { words = it }, { finding = false; words = "" }, { jump(it) })
        } else {
            ChatHeader(
                chat, category, settings.spam.senderTypeLabel, { chatMenu(chat, model, nav, { finding = true }, { over = Over.People }, { over = Over.Own }) }, trap == null, nav.back,
                onTitle = {
                    when (chat?.kind) {
                        ConversationKind.GROUP -> over = Over.People
                        ConversationKind.PERSON -> chat.participants.firstOrNull()?.address?.takeIf { it.isNotBlank() }?.let { if (!context.addOrShowContact(it)) model.problem = R.string.chat_no_app }
                        ConversationKind.COMPANY -> chat.last?.let { nav.openMessage(it.id) }
                        null -> Unit
                    }
                },
                onNoApp = { model.problem = R.string.chat_no_app },
            )
        }
        val strip = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
        AccessNotice(graph, strip)
        when {
            loaded != null && chat == null ->
                EmptyState(stringResource(R.string.chat_gone), LineIcons.Message.ref, action = stringResource(DesignR.string.common_back), onAction = nav.back)
            chat == null || ui == null -> LoadingBubbles(Modifier.weight(1f))
            else -> {
                if (chat.blocked) Notice(stringResource(R.string.chat_is_blocked), stringResource(R.string.chat_unblock), { model.apply(ConversationAction.UNBLOCK) }, strip)
                if (chat.kind == ConversationKind.COMPANY) Siblings(chat, model.siblings.collectAsStateWithLifecycle().value, categories, { nav.openChat(it.id) })
                val larger = stringResource(R.string.chat_text_larger)
                val smaller = stringResource(R.string.chat_text_smaller)
                val pinches = settings.screens.chat.pinchToZoom
                CompositionLocalProvider(LocalFind provides { words }) {
                    MessageList(
                        items, list, ui, graph, model, lift, flash, first, remember(model) { chat }, { opensAtNewest },
                        Modifier.weight(1f).fillMaxWidth()
                            .pinch(pinches, { model.startPinch(textSize) }, { if (model.pinchBy(it)) haptics.tick() }, model::endPinch)
                            .semantics {
                                if (pinches) customActions = listOf(
                                    CustomAccessibilityAction(larger) { model.setTextScale(textSize + 0.1f); true },
                                    CustomAccessibilityAction(smaller) { model.setTextScale(textSize - 0.1f); true },
                                )
                            },
                    )
                }
                val bottom = WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom)
                Column(Modifier.fillMaxWidth().windowInsetsPadding(bottom).padding(bottom = 8.dp)) {
                    if (picked != null) {
                        val all = picked.values.toList()
                        val text = all.forwarded(signature = "").body
                        PickBar(
                            onCopy = if (text.isBlank()) null else ({ copy(text, secret = all.any { it.hasCode || ui?.hidesAmounts(it) == true }); model.picked = null }),
                            onForward = { over = Over.Forward(all) }, onDelete = { model.delete(all) },
                        )
                    } else if (trap != null && allowed && !finding) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), Arrangement.spacedBy(10.dp)) {
                            AppButton(stringResource(DesignR.string.common_block), { model.apply(ConversationAction.BLOCK, nav.back) }, Modifier.weight(1f), ButtonKind.Danger, height = 48.dp)
                            if (chat.canReply) AppButton(stringResource(R.string.chat_reply_anyway), { answered = trap.id.value }, Modifier.weight(1f), ButtonKind.Quiet, height = 48.dp)
                            else AppButton(stringResource(R.string.chat_report), { over = Over.Report(trap) }, Modifier.weight(1f), ButtonKind.Quiet, height = 48.dp)
                        }
                    } else if (chat.canReply && allowed && !finding) {
                        val offers = settings.screens.chat.readyReplies && !writes && model.taps.all { it.there } && newest != null && !newest.outgoing && !scamOf(newest) && !(moneyClosed && newest.isPayment)
                        if (newest != null) ReadyReplies(if (offers) replies(settings.sending.quickReplies, newest.insight?.quickReplies.orEmpty()) else emptyList()) { text ->
                            // Two quick taps are one choice.
                            if (!model.composer.hasContent) model.composer.put(text)
                            runCatching { box.requestFocus() }
                        }
                        val people = chat.participants.size
                        ComposerBar(
                            model.composer, sims, sim, { model.cost(it, people) }, settings.screens.chat.enterSends, { send() },
                            onSim = {
                                val other = sims.firstOrNull { it.id != sim?.id }
                                if (sims.size == 2 && sim != null && other != null) model.composer.pickedSim = other.id else over = Over.Sims(sends = false)
                            },
                            onAttach = { seen = model.composer.seen(sim); over = Over.Attach }, onSendLater = { seen = model.composer.seen(sim); over = Over.Later },
                            chosenTime = model.composer.sendAt?.let { time.nearTime(it, today) }, cameOn = first.cameOn,
                            group = if (people < 2) null else GroupSend(settings.sending.groupAsMms, model.composer::swapGroupMms), focus = box, textPlace = { textAt[0] = it },
                        )
                    } else if (!chat.canReply) {
                        AppText(
                            stringResource(R.string.chat_no_reply), Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), AppTheme.type.value, colors.inkSoft,
                            align = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
    SendLiftLayer(lift, style = AppTheme.type.bubble.let { if (scale == 1f) it else it.copy(fontSize = it.fontSize * scale) })
    EndLift(lift, model.composer, list)
    Box(Modifier.fillMaxSize()) {
        ToastHost(toast, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)).padding(bottom = 84.dp))
    }
    BackHandler(finding) { finding = false; words = "" }
    BackHandler(picked != null) { model.picked = null }

    AskForAlarms(first.scheduled, system, graph.system)

    val dismiss = { over = null }
    when (val now = shown) {
        null -> Unit
        is Over.Menu -> if (ui != null) Box(if (now.message.isPayment) Modifier.payment(graph) else Modifier) {
            val select = { finding = false; words = ""; model.pick(now.message) }
            HoldMenu(now.held, ui, messageMenu(now.message, model, ui, { text, secret -> copy(text, secret, now.message.id) }, select, speaker, ::readAloud, { over = it }), { if (over === now) over = null })
        }
        is Over.Part -> CopyPartSheet(now.message.words, ui?.let { shownText(now.message, it, now.message.words) } ?: now.message.words, now.message.hasCode || ui?.hidesAmounts(now.message) == true, { haptics.confirm(); if (!phoneSaysCopied) toast.show(copied) }, dismiss)
        is Over.Forward -> PeopleSheet(
            graph, stringResource(R.string.chat_forward_to), dismiss,
            onPerson = { model.forward(now.messages, listOf(it.address), null, nav.openChat) },
            onGroup = { model.forward(now.messages, emptyList(), it.id, nav.openChat) },
            onNumber = { model.forward(now.messages, listOf(it), null, nav.openChat) },
        )
        is Over.Remind -> {
            val set = stringResource(R.string.chat_reminder_set)
            WhenSheet(
                stringResource(DesignR.string.common_remind_me), now.message.insight?.reminderHint?.at?.takeIf { it > graph.clock.now() } ?: time.soon(graph.clock.now()), graph.clock::now,
                { stringResource(R.string.chat_remind_when, it) },
                { at -> model.remind(now.message, at, time) { haptics.confirm(); toast.show(set) } }, dismiss, time.zone, time.is24Hour,
            )
        }
        is Over.Move -> WhenSheet(
            stringResource(R.string.chat_change_time), now.message.sendAt?.takeIf { it > graph.clock.now() } ?: time.soon(graph.clock.now()), graph.clock::now,
            { stringResource(R.string.chat_send_when, it) }, { model.reschedule(now.message.id, it) }, dismiss, time.zone, time.is24Hour,
        )
        is Over.Link -> LinkSheet(now.link, now.stranger, { model.problem = it }, { if (!phoneSaysCopied) toast.show(copied) }, dismiss)
        is Over.Picture -> PictureViewer(now.part, { model.problem = it }, dismiss)
        Over.Attach -> AttachSheet(graph, model::attach, { seen = seen ?: model.composer.seen(sim); over = Over.Later }, { model.problem = it }, { if (over == Over.Attach) over = null })
        Over.Later -> LaterSheet(
            model.composer, sim, graph.clock, sends = model.composer.hasContent,
            { at ->
                model.composer.sendAt = at
                // With words in the box this is the send; without, the time waits for them.
                if (model.composer.hasContent) send(at = at, before = seen) else runCatching { box.requestFocus() }
            },
            { if (over == Over.Later) over = null },
        )
        is Over.Sims -> SimSheet(sims, { picked -> model.composer.pickedSim = picked.id; if (now.sends) send(picked, before = seen) }, { if (over === now) over = null })
        is Over.Report -> {
            val done = stringResource(R.string.chat_report_sending)
            ReportSheet(graph, now.message, { text, by -> model.report(text, by) { toast.show(done) } }, dismiss)
        }
        Over.Own -> OwnSheet(settings.chat(model.id), settings.notifications.preview, sims, { edit ->
            // The new SIM of this chat counts, also for what is written now.
            if (edit(settings.chat(model.id)).simId != settings.chat(model.id).simId) model.composer.pickedSim = null
            model.change(edit)
        }, { model.problem = R.string.chat_no_app }, dismiss)
        Over.People -> if (chat != null) GroupSheet(chat, { model.problem = it }, dismiss)
    }
}

/** New words, a scroll or a moving keyboard end the flight of the last message at once: its places are not true any more. */
@Composable
private fun EndLift(lift: SendLift, composer: Composer, list: LazyListState) {
    val flying = lift.flying ?: return
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    LaunchedEffect(flying) {
        val high = keyboard.getBottom(density)
        snapshotFlow { composer.hasContent || list.isScrollInProgress || keyboard.getBottom(density) != high }.first { it }
        lift.stop()
    }
}

/** Everything that can be done with a held message. */
@Composable
private fun messageMenu(
    message: Message, model: ChatModel, ui: ChatUi, copy: (String, Boolean) -> Unit, select: () -> Unit, speaker: Speaker, read: (Message) -> Unit, go: (Over) -> Unit,
): List<MenuItem> {
    val code = when (val detail = message.insight?.detail) {
        is Detail.Otp -> detail.code
        is Detail.Parcel -> detail.deliveryCode
        is Detail.Offer -> detail.coupon
        else -> null
    }
    val waits = message.state == DeliveryState.SCHEDULED || message.state == DeliveryState.HELD
    val hasText = message.words.isNotBlank()
    return listOfNotNull(
        code?.let { MenuItem(stringResource(DesignR.string.common_copy_code), LineIcons.Key) { copy(it, true) } },
        if (hasText) MenuItem(stringResource(DesignR.string.common_copy), LineIcons.Copy) { copy(message.words, code != null || message.hasCode || ui.hidesAmounts(message)) } else null,
        if (hasText) MenuItem(stringResource(R.string.chat_copy_part), LineIcons.TextSelect) { go(Over.Part(message)) } else null,
        if (message.state == DeliveryState.FAILED) MenuItem(stringResource(DesignR.string.common_try_again), LineIcons.Reset) { model.retry(message.id) } else null,
        if (message.state == DeliveryState.SCHEDULED) MenuItem(stringResource(R.string.chat_change_time), LineIcons.Clock) { go(Over.Move(message)) } else null,
        if (waits) MenuItem(stringResource(R.string.chat_cancel_send), LineIcons.Close) { model.cancel(message.id) }
        else if (message.starred) MenuItem(stringResource(DesignR.string.common_remove_star), LineIcons.StarFilled) { model.apply(message.id, MessageAction.UNSTAR) }
        else MenuItem(stringResource(DesignR.string.common_star), LineIcons.Star) { model.apply(message.id, MessageAction.STAR) },
        MenuItem(stringResource(R.string.chat_forward), LineIcons.OpenExternal) { go(Over.Forward(listOf(message))) },
        if (waits) null else MenuItem(stringResource(DesignR.string.common_remind_me), LineIcons.Bell) { go(Over.Remind(message)) },
        if (message.waits) null else MenuItem(stringResource(DesignR.string.common_select), LineIcons.Check, onClick = select),
        if (speaker.speaks) MenuItem(stringResource(R.string.chat_stop_reading), LineIcons.Close) { speaker.stop() }
        else if (message.body.isNotBlank()) MenuItem(stringResource(R.string.chat_read_aloud), LineIcons.Play) { read(message) } else null,
        if (message.outgoing || message.insight == null) null else MenuItem(stringResource(R.string.chat_details), LineIcons.Info) { ui.actions.open(message.id) },
        if (waits) null else MenuItem(stringResource(DesignR.string.common_delete), LineIcons.Trash, danger = true) { model.apply(message.id, MessageAction.DELETE) },
    )
}

@Composable
private fun chatMenu(chat: Conversation?, model: ChatModel, nav: ChatNav, onFind: () -> Unit, onPeople: () -> Unit, onOwn: () -> Unit): List<MenuItem> {
    if (chat == null) return emptyList()
    fun leave(action: ConversationAction): () -> Unit = { model.apply(action, nav.back) }
    return listOfNotNull(
        MenuItem(stringResource(R.string.chat_search_chat), LineIcons.Search, onClick = onFind),
        MenuItem(stringResource(DesignR.string.common_chat_look), LineIcons.Palette) { nav.openChatLook(chat.id) },
        MenuItem(stringResource(R.string.chat_notify_sim), LineIcons.Bell, onClick = onOwn),
        if (chat.kind == ConversationKind.GROUP) MenuItem(stringResource(R.string.chat_group_people), LineIcons.Users, onClick = onPeople) else null,
        if (chat.pinned) MenuItem(stringResource(DesignR.string.common_unpin), LineIcons.PinFilled) { model.apply(ConversationAction.UNPIN) }
        else MenuItem(stringResource(DesignR.string.common_pin), LineIcons.Pin) { model.apply(ConversationAction.PIN) },
        if (chat.muted) MenuItem(stringResource(DesignR.string.common_unmute), LineIcons.Mute) { model.apply(ConversationAction.UNMUTE) }
        else MenuItem(stringResource(DesignR.string.common_mute), LineIcons.Mute) { model.apply(ConversationAction.MUTE) },
        MenuItem(stringResource(R.string.chat_mark_unread), LineIcons.Message, onClick = leave(ConversationAction.MARK_UNREAD)),
        MenuItem(stringResource(DesignR.string.common_archive), LineIcons.Archive, onClick = leave(ConversationAction.ARCHIVE)),
        if (chat.blocked) MenuItem(stringResource(R.string.chat_unblock), LineIcons.ShieldCheck) { model.apply(ConversationAction.UNBLOCK) }
        else MenuItem(stringResource(DesignR.string.common_block), LineIcons.ShieldAlert, onClick = leave(ConversationAction.BLOCK)),
        MenuItem(stringResource(R.string.chat_delete_chat), LineIcons.Trash, danger = true, onClick = leave(ConversationAction.DELETE)),
    )
}

/**
 * Searching inside the chat: every place is marked, and each step brings the next message to the eye. While Money is locked
 * a payment is neither found nor counted, because the number alone would answer "is there a payment of 1,856?".
 */
@Composable
private fun Find(graph: AppGraph, id: ConversationId, moneyClosed: Boolean, words: String, onWords: (String) -> Unit, onClose: () -> Unit, jump: suspend (MessageId) -> Unit) {
    val asked = remember { MutableStateFlow(words) }
    LaunchedEffect(words) {
        delay(180)
        asked.value = words.trim()
    }
    // Everything that is known belongs to one question. When Money closes, the old answer goes in the same frame.
    var found by remember { mutableStateOf<Found?>(null) }
    var place by remember { mutableIntStateOf(0) }
    LaunchedEffect(graph, id, moneyClosed) {
        asked.flatMapLatest { text ->
            val query = SearchQuery(text, conversationId = id, withoutPayments = moneyClosed)
            if (text.isEmpty()) flowOf(null) else graph.search.count(query).map { Found(query, it) }
        }.collect {
            if (it?.query?.text != found?.query?.text) place = 0
            found = it
        }
    }
    val now = found?.takeIf { it.query.withoutPayments || !moneyClosed }
    val count = now?.count ?: 0
    var target by remember { mutableStateOf<MessageId?>(null) }
    LaunchedEffect(now, place) {
        val hit = if (now == null || count == 0) null else graph.search.hit(now.query, place.coerceAtMost(count - 1))?.message
        target = hit?.takeUnless { moneyClosed && it.isPayment }?.id
    }
    LaunchedEffect(target) { target?.let { jump(it) } }
    FindBar(words, onWords, place.coerceAtMost(maxOf(0, count - 1)), count, { step -> if (count > 0) place = Math.floorMod(place + step, count) }, onClose)
}

/** How many messages of the chat answer [query]. */
private data class Found(val query: SearchQuery, val count: Int)

/** All that the user wrote, and suggestions of the app up to eight in all. */
internal fun replies(own: List<String>, suggested: List<String>): List<String> = own + (suggested.distinct() - own.toSet()).take((8 - own.size).coerceAtLeast(0))

/** One tap puts the words in the box, where they can still be changed. Nothing is sent. */
@Composable
private fun ReadyReplies(replies: List<String>, onPick: (String) -> Unit) {
    val colors = AppTheme.colors
    val motion = AppTheme.motion
    val label = stringResource(R.string.chat_use_reply)
    // They keep their words while they go.
    val last = remember { arrayOf(replies) }
    if (replies.isNotEmpty()) last[0] = replies
    // The first letter sends them away and an empty field brings them back. The messages above close up with them.
    AnimatedVisibility(
        replies.isNotEmpty(), enter = expandVertically(motion.tween(AppMotion.Quick), Alignment.Top) + fadeIn(motion.fade()),
        exit = shrinkVertically(motion.tween(AppMotion.Quick), Alignment.Top) + fadeOut(motion.fade(90)),
    ) {
        Row(
            Modifier.deafWhile { transition.targetState == EnterExitState.PostExit }.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 14.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            last[0].forEach { text ->
                Box(
                    Modifier.smallTap(label) { onPick(text) }
                        .heightIn(min = 36.dp).drawBehind {
                            val line = 1.dp.toPx()
                            val r = CornerRadius(size.height / 2)
                            drawRoundRect(colors.card, cornerRadius = r)
                            drawRoundRect(colors.line, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), r, Stroke(line))
                        }.padding(horizontal = 15.dp),
                    Alignment.Center,
                ) { AppText(text, style = AppTheme.type.tab, maxLines = 1) }
            }
        }
    }
}
