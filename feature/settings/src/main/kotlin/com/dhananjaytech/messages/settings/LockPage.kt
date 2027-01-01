package com.dhananjaytech.messages.settings

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.cachedIn
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.paging.filter
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.Avatar
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.RadioRow
import com.dhananjaytech.messages.design.component.SearchField
import com.dhananjaytech.messages.design.component.SelectCircle
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.design.phone.rememberOwnerCheck
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockScreenText
import com.dhananjaytech.messages.model.settings.LockSettings
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.plus
import kotlinx.coroutines.launch

private val AFTER = listOf(0, 30, 60, 300)

@Composable
internal fun LockPage(graph: AppGraph, back: () -> Unit, modifier: Modifier) {
    val page = rememberPageState(graph)
    val settings = graph.settingsNow()
    val now = settings.lock
    val check = rememberOwnerCheck()
    val context = LocalContext.current
    val confirm = stringResource(DesignR.string.common_confirm_it_is_you)
    var choosing by remember { mutableStateOf(false) }
    var lockText by remember { mutableStateOf(false) }
    var noScreenLock by remember { mutableStateOf(false) }
    fun change(edit: (LockSettings) -> LockSettings) = page.change { it.copy(lock = edit(it.lock)) }

    /** Locks may be set, loosened or removed only by the owner of the phone. */
    fun proven(then: () -> Unit) = when {
        check.ready -> check.ask(confirm) { passed -> if (passed) then() }
        now.scope == LockScope.OFF -> noScreenLock = true
        else -> then()
    }

    fun turn(part: LockScope, on: Boolean) = proven {
        // The owner has just shown who they are, so the new lock must not cover this page at once.
        if (on && part == LockScope.WHOLE_APP) graph.lock.unlock(part)
        change { it.with(part, on) }
    }
    fun after(seconds: Int) = change { it.copy(afterSeconds = seconds) }

    SettingsPage(stringResource(R.string.settings_lock), back, modifier, page.toast) {
        AppCard {
            listOf(LockScope.WHOLE_APP, LockScope.MONEY).forEachIndexed { i, part ->
                val (icon, color) = part.tile()
                SwitchRow(icon, stringResource(part.title()), now.locks(part), { on -> turn(part, on) }, color, first = i == 0)
            }
            val (icon, color) = LockScope.CHOSEN_CHATS.tile()
            val count = if (now.locks(LockScope.CHOSEN_CHATS)) now.chats.size else 0
            LinkRow(icon, stringResource(LockScope.CHOSEN_CHATS.title()), { proven { choosing = true } }, if (count == 0) stringResource(R.string.settings_none) else count.toString(), color)
        }
        Unfold(now.scope != LockScope.OFF) {
            ChoiceCard(
                stringResource(R.string.settings_lock_after), (AFTER + now.afterSeconds).distinct().sorted(), now.afterSeconds, { afterText(it) },
                // A longer time is a weaker lock.
                { pick -> if (pick > now.afterSeconds) proven { after(pick) } else after(pick) },
            )
        }
        AppCard {
            SwitchRow(
                LineIcons.EyeOff.ref, stringResource(R.string.settings_lock_recents), now.hidesRecents, { on -> change { it.copy(hideInRecents = on) } }, TileTint.Sky, first = true,
                enabled = !now.locks(LockScope.WHOLE_APP), // The lock of the whole app always hides it.
            )
            LinkRow(LineIcons.Bell.ref, stringResource(R.string.settings_lock_text), { lockText = true }, stringResource(settings.notifications.lockScreen.title()), TileTint.Red)
            SwitchRow(
                LineIcons.Key.ref, stringResource(DesignR.string.common_hide_codes_in_list), settings.otp.hideInList,
                { on -> page.change { it.copy(otp = it.otp.copy(hideInList = on)) } }, TileTint.Gold,
            )
            // Older versions cannot do it.
            if (Build.VERSION.SDK_INT >= 35) SwitchRow(
                LineIcons.Share.ref, stringResource(R.string.settings_hide_sharing), now.hideCodesWhenSharing,
                { on -> change { it.copy(hideCodesWhenSharing = on) } }, TileTint.Orange,
            )
        }
        if (now.scope != LockScope.OFF) {
            AppButton(stringResource(R.string.settings_lock_now), graph.lock::lockNow, Modifier.fillMaxWidth(), ButtonKind.Soft, LineIcons.Lock)
        }
    }

    // The lock is on as soon as there is one chat to lock.
    if (choosing) ChatsSheet(graph, now.chats, { chats -> change { it.copy(chats = chats).with(LockScope.CHOSEN_CHATS, chats.isNotEmpty()) } }) { choosing = false }
    if (lockText) LockTextSheet(settings.notifications.lockScreen, { pick -> page.change { it.copy(notifications = it.notifications.copy(lockScreen = pick)) } }) { lockText = false }
    if (noScreenLock) AppDialog(
        stringResource(R.string.settings_no_screen_lock), { noScreenLock = false }, stringResource(DesignR.string.common_open_settings),
        { noScreenLock = false; context.openFirst(listOf(Intent(Settings.ACTION_SECURITY_SETTINGS))) }, cancel = stringResource(DesignR.string.common_cancel),
    )
}

/** The same three choices as on the page "Notifications". */
@Composable
private fun LockTextSheet(chosen: LockScreenText, onPick: (LockScreenText) -> Unit, onDismiss: () -> Unit) {
    AppSheet(onDismiss, title = stringResource(R.string.settings_lock_text)) { closer ->
        AppCard {
            LockScreenText.entries.forEachIndexed { i, option -> RadioRow(stringResource(option.title()), option == chosen, { onPick(option); closer.close { } }, divider = i > 0) }
        }
    }
}

@Composable
private fun afterText(seconds: Int): String = when {
    seconds == 0 -> stringResource(R.string.settings_at_once)
    seconds < 60 -> pluralStringResource(R.plurals.settings_seconds, seconds, seconds)
    else -> pluralStringResource(DesignR.plurals.common_minutes, seconds / 60, seconds / 60)
}

private fun LockScope.tile(): Pair<IconRef, androidx.compose.ui.graphics.Color> = when (this) {
    LockScope.OFF -> LineIcons.Close.ref to TileTint.Grey
    LockScope.WHOLE_APP -> TileIcon.PrivacyLock.ref to TileTint.Violet
    LockScope.MONEY -> LineIcons.Wallet.ref to TileTint.Green
    LockScope.CHOSEN_CHATS -> LineIcons.Message.ref to TileTint.Teal
}

@Composable
private fun ChatsSheet(graph: AppGraph, chosen: Set<ConversationId>, onChange: (Set<ConversationId>) -> Unit, onDismiss: () -> Unit) {
    AppSheet(onDismiss, title = stringResource(LockScope.CHOSEN_CHATS.title()), scrolls = false) { closer ->
        ChatPicker(graph, chosen, onChange, Modifier.weight(1f, fill = false))
        AppButton(stringResource(DesignR.string.common_done), { closer.close { } }, Modifier.fillMaxWidth().padding(top = 12.dp))
    }
}

/** Every chat, those that are locked already first. They keep their place while the user ticks others. */
@Composable
internal fun ChatPicker(graph: AppGraph, chosen: Set<ConversationId>, onChange: (Set<ConversationId>) -> Unit, modifier: Modifier = Modifier) {
    val atStart = remember { chosen }
    var query by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val choices = remember(graph) { graph.conversations.lockChoices(atStart).cachedIn(scope + Dispatchers.Default) }
    val shown = remember(choices, query.trim()) {
        val text = query.trim()
        choices.map { page ->
            if (text.isEmpty()) page else page.filter { it.title.contains(text, ignoreCase = true) }
        }
    }.collectAsLazyPagingItems()
    val empty = shown.itemCount == 0 && shown.loadState.refresh is LoadState.NotLoading && shown.loadState.append.endOfPaginationReached
    if (query.isBlank() && empty) return EmptyState(stringResource(R.string.settings_no_chats), LineIcons.Message.ref, modifier)
    Column(modifier, Arrangement.spacedBy(10.dp)) {
        SearchField(query, { query = it }, stringResource(R.string.settings_search_chats))
        if (empty) EmptyState(stringResource(DesignR.string.common_nothing_found), LineIcons.Search.ref)
        else AppCard {
            LazyColumn {
                items(shown.itemCount, key = shown.itemKey { it.id.value }) { i ->
                    val chat = shown[i] ?: return@items
                    val on = chat.id in chosen
                    SettingRow(
                        chat.title, Modifier.semantics { selected = on }, divider = i > 0, arrow = false,
                        leading = { Avatar(chat.title, size = TILE, group = chat.group) },
                        onClick = { onChange(if (on) chosen - chat.id else chosen + chat.id) }, trailing = { SelectCircle(on, place = 24.dp) },
                    )
                }
            }
        }
    }
}

/**
 * Covers everything while [part] is locked, and opens only that lock. It is opaque from its first frame and swallows touches; only the lock
 * moves: it opens after the phone has said yes, and shakes once after a no.
 */
@Composable
internal fun Unlock(graph: AppGraph, modifier: Modifier, part: LockScope) {
    val check = rememberOwnerCheck()
    val title = stringResource(DesignR.string.common_unlock)
    val unlocked by remember(graph, part) { graph.lock.unlocked(part) }.collectAsStateWithLifecycle()
    val motion = AppTheme.motion
    val rise = remember { Animatable(0f) }
    val shake = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf(false) }

    fun ask() {
        // Without a screen lock on the phone there is nothing to check, and a locked app would stay locked for ever.
        // Taking that lock away has already asked for the PIN.
        if (!check.ready) return graph.lock.unlock(part)
        asking = true
        check.ask(title) { passed ->
            asking = false
            refused = !passed
            if (passed) {
                graph.lock.unlock(part)
                scope.launch { rise.animateTo(1f, motion.tween(120)) }
            } else if (motion.lively) scope.launch { shake.snapTo(0f); shake.animateTo(1f, motion.tween(360, easing = LinearEasing)) }
        }
    }
    LaunchedEffect(unlocked) { if (!unlocked) rise.snapTo(0f) }
    LifecycleResumeEffect(check) {
        // Before Android 11 the question is a page of the phone. Coming back from it with a no must not ask again for ever.
        if (!unlocked && !refused) ask()
        onPauseOrDispose { if (!asking) refused = false }
    }
    // Back leaves the app instead of the lock. From Money or a chat it goes to the page before, as always.
    val context = LocalContext.current
    BackHandler(part == LockScope.WHOLE_APP) { context.activity()?.moveTaskToBack(true) }

    Page(modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }) {
        Column(
            Modifier.align(Alignment.Center).safeDrawingPadding().padding(24.dp), Arrangement.spacedBy(28.dp), Alignment.CenterHorizontally,
        ) {
            Padlock({ rise.value }, { padlockAngle(shake.value) })
            AppButton(title, ::ask, icon = LineIcons.Finger)
        }
    }
}

private tailrec fun android.content.Context.activity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.activity()
    else -> null
}

/** Three swings that get smaller, 6 degrees at most, and rest at the end. */
internal fun padlockAngle(p: Float): Float = 6f * (1f - p) * sin(p * 6f * PI.toFloat())

/** A padlock whose shackle rises 3 dp as [open] goes from 0 to 1, turned by [angle] degrees. */
@Composable
internal fun Padlock(open: () -> Float, angle: () -> Float = { 0f }) {
    val colors = AppTheme.colors
    androidx.compose.foundation.layout.Box(
        Modifier.size(72.dp).drawBehind { drawCircle(colors.accentSoft) }.graphicsLayer { rotationZ = angle() }.drawWithCache {
            val unit = size.width / 84f
            val shackle = Path().apply {
                moveTo(33f * unit, 42f * unit)
                lineTo(33f * unit, 33f * unit)
                cubicTo(33f * unit, 21f * unit, 51f * unit, 21f * unit, 51f * unit, 33f * unit)
                lineTo(51f * unit, 42f * unit)
            }
            val stroke = Stroke(4f * unit, cap = StrokeCap.Round)
            onDrawBehind {
                translate(top = -3.dp.toPx() * open()) { drawPath(shackle, colors.onAccentSoft, style = stroke) }
                drawRoundRect(colors.onAccentSoft, Offset(27f * unit, 39f * unit), Size(30f * unit, 23f * unit), CornerRadius(6f * unit))
                drawCircle(colors.accentSoft, 3f * unit, Offset(42f * unit, 50f * unit))
            }
        },
    )
}
