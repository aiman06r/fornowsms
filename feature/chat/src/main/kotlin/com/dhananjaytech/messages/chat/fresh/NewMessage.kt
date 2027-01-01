package com.dhananjaytech.messages.chat.fresh

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dhananjaytech.messages.chat.NewMessageNav
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.AccessNotice
import com.dhananjaytech.messages.chat.common.ContactsNotice
import com.dhananjaytech.messages.chat.common.GroupRow
import com.dhananjaytech.messages.chat.common.LockGate
import com.dhananjaytech.messages.chat.common.LockedPage
import com.dhananjaytech.messages.chat.common.NumberRow
import com.dhananjaytech.messages.chat.common.PersonAvatar
import com.dhananjaytech.messages.chat.common.PersonRow
import com.dhananjaytech.messages.chat.common.TellProblem
import com.dhananjaytech.messages.chat.common.closed
import com.dhananjaytech.messages.chat.common.rememberKey
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.chat.text.rememberTimeText
import com.dhananjaytech.messages.chat.write.AttachSheet
import com.dhananjaytech.messages.chat.write.Composer
import com.dhananjaytech.messages.chat.write.ComposerBar
import com.dhananjaytech.messages.chat.write.DraftChoices
import com.dhananjaytech.messages.chat.write.GroupSend
import com.dhananjaytech.messages.chat.write.LaterSheet
import com.dhananjaytech.messages.chat.write.SimSheet
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.PageHeader
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.cardSlice
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.RowStyle
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.Participant
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.settings.LockScope

private enum class Over { Attach, Later, Sims, Leave }

@Composable
internal fun NewMessage(graph: AppGraph, nav: NewMessageNav, modifier: Modifier, to: List<String>, body: String, attachments: List<Attachment>, page: String?, under: Set<LockScope>) {
    val context = LocalContext.current
    // One model for the page, whatever it is given later: shared files are handed over once, and a page that was covered comes back without them.
    var made by rememberSaveable { mutableStateOf(false) }
    val model = viewModel(key = "new-message") { NewMessageModel(graph, to, body, attachments, page?.let { Unfinished(context) }, page.orEmpty(), DraftChoices(context), under, again = made) }
    SideEffect { made = true }
    LifecycleStartEffect(model) { onStopOrDispose { model.keep() } }
    val unlock = rememberKey(graph)
    CompositionLocalProvider(LocalTimeText provides rememberTimeText(graph)) {
        LockGate(graph, { model.under.firstOrNull(graph::closed) }, { part -> Page(modifier) { LockedPage(part, unlock, nav.back) } }) {
            Page(modifier) { NewMessagePage(graph, model, nav) }
        }
    }
}

@Composable
private fun NewMessagePage(graph: AppGraph, model: NewMessageModel, nav: NewMessageNav) {
    val time = LocalTimeText.current
    val toast = rememberToastState()
    val haptics = AppTheme.haptics
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val sims by graph.sims.sims.collectAsStateWithLifecycle()
    val rule by model.sim.collectAsStateWithLifecycle()
    val system by graph.system.state.collectAsStateWithLifecycle()
    val found by model.found.collectAsStateWithLifecycle()
    val sim = model.composer.sim(rule?.value, sims)
    // Android may end the app while the camera or a picker is open. The sheet is then there again and gets the picture.
    var attaching by rememberSaveable { mutableStateOf(false) }
    var over by remember { mutableStateOf(if (attaching) Over.Attach else null) }
    SideEffect { attaching = over == Over.Attach }
    var sendAfterSim by remember { mutableStateOf(false) }
    /** What the page showed at the tap that opened the sheets. It goes along from one sheet to the next. */
    var seen by remember { mutableStateOf<Composer.Seen?>(null) }
    val toField = remember { FocusRequester() }
    val textField = remember { FocusRequester() }
    TellProblem(model.problem, toast) { model.problem = null }
    LaunchedEffect(Unit) { runCatching { (if (model.chosen.isEmpty()) toField else textField).requestFocus() } }

    fun back() {
        // The send ends by itself and opens the chat, or says why not.
        if (model.waits) return nav.back()
        if (model.busy) return
        // A text from behind a lock is not moved into the chat, where everybody can read it.
        if (model.hasContent && (!model.hasRecipient || model.hidden)) over = Over.Leave else model.leave(nav.back)
    }
    BackHandler { back() }

    /** [before]: what the page showed when the sheet opened that sends now. */
    fun send(with: Sim? = sim, before: Composer.Seen? = null) {
        when {
            !model.hasRecipient -> { model.problem = R.string.chat_choose_person; runCatching { toField.requestFocus() } }
            sims.isEmpty() -> model.problem = R.string.chat_error_no_sim
            model.composer.timePassed(graph.clock.now()) -> { seen = before ?: model.composer.seen(sim); over = Over.Later }
            with == null -> { sendAfterSim = true; seen = before ?: model.composer.seen(sim); over = Over.Sims }
            before != null && !model.composer.stillAs(before, with) -> Unit
            else -> { haptics.confirm(); model.send(with, nav.openChat) }
        }
    }

    fun choose(person: Participant) {
        model.add(person)
        runCatching { textField.requestFocus() }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        // Everything above the writing row takes what that row leaves: Send stays in reach in a low window, with large text and with many people.
        Column(Modifier.weight(1f)) {
            PageHeader(stringResource(DesignR.string.common_new_message), Modifier.givesWay(), onBack = ::back, backLabel = stringResource(DesignR.string.common_back))
            val edge = Modifier.padding(horizontal = 12.dp)
            ToField(model, toField, textField, edge.atMostHalf())
            AccessNotice(graph, edge.padding(top = 8.dp))
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)) {
                item("contacts") { ContactsNotice(graph, Modifier.padding(bottom = 10.dp)) }
                val now = found ?: return@LazyColumn
                val people = now.people.filterNot { person -> model.isChosen(person.address) }
                val groups = if (model.chosen.isEmpty()) now.groups else emptyList()
                if (people.isEmpty() && groups.isEmpty() && now.number == null) {
                    if (now.query.isNotBlank()) item("none") { EmptyState(stringResource(R.string.chat_no_contact), LineIcons.User.ref) }
                    return@LazyColumn
                }
                val number = now.number
                val total = (if (number != null) 1 else 0) + people.size + groups.size
                // One card. Up to 30 rows, and only those on the screen are made.
                items(total, contentType = { "person" }) { n ->
                    val slice = Modifier.cardSlice(n == 0, n == total - 1, style = RowStyle.OneCard)
                    val i = if (number == null) n else n - 1
                    when {
                        i < 0 -> NumberRow(number!!, { choose(Participant(number)) }, slice)
                        i < people.size -> PersonRow(people[i], { choose(people[i]) }, slice, divider = n > 0)
                        else -> groups[i - people.size].let { chat -> GroupRow(chat, { model.openGroup(chat, nav.openChat) }, slice, divider = n > 0) }
                    }
                }
            }
        }
        if (system.isDefaultSmsApp && AppPermission.SMS in system.granted) {
            ComposerBar(
                model.composer, sims, sim, model::cost, settings.screens.chat.enterSends, { if (!model.busy) send() },
                onSim = {
                    if (model.busy) return@ComposerBar
                    val other = sims.firstOrNull { it.id != sim?.id }
                    if (sims.size == 2 && sim != null && other != null) model.composer.pickedSim = other.id else { sendAfterSim = false; over = Over.Sims }
                },
                modifier = Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom)).padding(bottom = 8.dp),
                onAttach = { if (!model.busy) { seen = model.composer.seen(sim); over = Over.Attach } }, onSendLater = { if (!model.busy) { seen = model.composer.seen(sim); over = Over.Later } }, frozen = model.busy,
                chosenTime = model.composer.sendAt?.let { time.nearTime(it, graph.clock.now()) }, focus = textField,
                group = if (model.people < 2) null else GroupSend(settings.sending.groupAsMms) { model.swapGroupMms() },
                onCopyAgain = model::copy, onRemoved = model::stopCopy,
            )
        }
    }
    Box(Modifier.fillMaxSize()) {
        ToastHost(toast, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)).padding(bottom = 84.dp))
    }
    when (over) {
        null -> Unit
        Over.Attach -> AttachSheet(graph, model::attach, { seen = seen ?: model.composer.seen(sim); over = Over.Later }, { model.problem = it }, { if (over == Over.Attach) over = null }, model::awaitFiles)
        Over.Later -> LaterSheet(
            model.composer, sim, graph.clock, sends = model.complete,
            { at ->
                // With people and words the button says "Send", so it sends. Else the time waits for them.
                val complete = model.complete
                model.composer.sendAt = at
                if (complete) send(before = seen)
            }, { if (over == Over.Later) over = null },
        )
        Over.Sims -> SimSheet(sims, { picked -> model.composer.pickedSim = picked.id; if (sendAfterSim) send(picked, seen) }, { over = null })
        Over.Leave -> AppDialog(
            stringResource(R.string.chat_discard), { over = null }, stringResource(R.string.chat_discard_yes), { over = null; model.discard(); nav.back() },
            cancel = stringResource(R.string.chat_keep_writing), danger = true,
        )
    }
}

/** The least height in which a name can be typed. */
private val OneRow = 60.dp

/** The header goes when there would be no row left under it. */
private fun Modifier.givesWay() = layout { measurable, room ->
    val it = measurable.measure(room.copy(minHeight = 0))
    if (room.maxHeight - it.height < OneRow.roundToPx()) layout(it.width, 0) { } else layout(it.width, it.height) { it.place(0, 0) }
}

/** Many people scroll in half of the room, so the names that are offered have the rest. */
private fun Modifier.atMostHalf() = layout { measurable, room ->
    val it = measurable.measure(room.copy(minHeight = 0, maxHeight = maxOf(room.maxHeight / 2, OneRow.roundToPx()).coerceAtMost(room.maxHeight)))
    layout(it.width, it.height) { it.place(0, 0) }
}

/** Chosen people as chips, and the field for the next one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToField(model: NewMessageModel, focus: FocusRequester, textField: FocusRequester, modifier: Modifier) {
    val colors = AppTheme.colors
    val hint = stringResource(if (model.chosen.isEmpty()) DesignR.string.common_name_or_number else R.string.chat_add_another)
    val scroll = rememberScrollState()
    // The field for the next name comes after the last person.
    var people by remember { mutableIntStateOf(0) }
    LaunchedEffect(model.chosen.size) {
        if (model.chosen.size > people) {
            withFrameNanos { }
            scroll.scrollTo(scroll.maxValue)
        }
        people = model.chosen.size
    }
    AppCard(modifier) {
        FlowRow(Modifier.padding(vertical = 8.dp).verticalScroll(scroll).fillMaxWidth().padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            model.chosen.forEach { person -> PersonChip(person) { model.remove(person) } }
            BasicTextField(
                model.query, readOnly = model.busy, modifier =
                Modifier.weight(1f).widthIn(min = 130.dp).heightIn(min = 44.dp).focusRequester(focus).semantics { contentDescription = hint }
                    .onPreviewKeyEvent { event ->
                        val back = event.key == Key.Backspace && model.query.text.isEmpty() && model.chosen.isNotEmpty()
                        if (back && event.type == KeyEventType.KeyDown) model.remove(model.chosen.last())
                        back
                    },
                textStyle = AppTheme.type.body.copy(color = colors.ink), cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next), onKeyboardAction = { if (model.query.text.isBlank()) textField.requestFocus() else model.enter() },
                lineLimits = TextFieldLineLimits.SingleLine,
                decorator = { field ->
                    Box(Modifier.heightIn(min = 44.dp).padding(horizontal = 4.dp), Alignment.CenterStart) {
                        if (model.query.text.isEmpty()) AppText(hint, style = AppTheme.type.bubble, color = colors.inkSoft, maxLines = 1)
                        field()
                    }
                },
            )
        }
    }
}

@Composable
private fun PersonChip(person: Participant, onRemove: () -> Unit) {
    val colors = AppTheme.colors
    val name = person.name ?: person.address
    val remove = stringResource(DesignR.string.common_remove_named, name)
    Row(
        Modifier.smallTap(onClick = onRemove).semantics(mergeDescendants = true) { contentDescription = remove }.heightIn(min = 36.dp)
            .drawBehind { drawRoundRect(colors.accentSoft, cornerRadius = CornerRadius(size.height / 2)) }.padding(start = 5.dp, end = 12.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        PersonAvatar(person, size = 28.dp)
        AppText(name, Modifier.widthIn(max = 180.dp), AppTheme.type.value, colors.onAccentSoft, maxLines = 1)
        AppIcon(LineIcons.Close, Modifier.size(15.dp), tint = colors.onAccentSoft)
    }
}
