package com.dhananjaytech.messages.look.screen

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.Avatar
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.ToggleRow
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.toSpec
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.look.common.AccentColours
import com.dhananjaytech.messages.look.common.ColourActions
import com.dhananjaytech.messages.look.common.ColourRow
import com.dhananjaytech.messages.look.common.GuardStrip
import com.dhananjaytech.messages.look.common.Labelled
import com.dhananjaytech.messages.look.common.rememberEditor
import com.dhananjaytech.messages.look.preview.ChatSample
import com.dhananjaytech.messages.look.preview.Part
import com.dhananjaytech.messages.look.preview.PartsOpen
import com.dhananjaytech.messages.look.preview.PreviewFrame
import com.dhananjaytech.messages.look.preview.previewOptions
import com.dhananjaytech.messages.look.preview.rememberPreviewPaint
import com.dhananjaytech.messages.look.theme.repairOf
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.chat
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BubbleFill
import com.dhananjaytech.messages.model.settings.ChatLook
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.model.settings.with

internal enum class ChatTab(@param:StringRes val label: Int) {
    COLOUR(R.string.look_tab_colour), WALLPAPER(R.string.look_tab_wallpaper), BUBBLES(R.string.look_tab_bubbles), TEXT(R.string.look_tab_text),
}

/** The tab with the controls of a part of the preview. */
private val PartTabs = mapOf(Part.BUBBLE to ChatTab.BUBBLES, Part.GROUND to ChatTab.WALLPAPER)

/** Changes the look of one chat. A chat with nothing of its own leaves the settings. */
internal fun AppSettings.chatLook(id: ConversationId, edit: (ChatLook) -> ChatLook): AppSettings {
    val before = chat(id)
    val next = before.copy(look = edit(before.look ?: ChatLook()).takeIf { it != ChatLook() })
    return copy(chats = if (next == ChatOverrides()) chats - id else chats + (id to next))
}

@Composable
internal fun ChatLookPage(graph: AppGraph, id: ConversationId, back: () -> Unit, modifier: Modifier, startTab: ChatTab = ChatTab.COLOUR) {
    val toast = rememberToastState()
    val editor = rememberEditor(graph, toast)
    val chat by remember(graph, id) { graph.conversations.conversation(id) }.collectAsStateWithLifecycle(null)
    val sims by graph.sims.sims.collectAsStateWithLifecycle()
    val app = editor.value.look
    val own = editor.value.chat(id).look ?: ChatLook()
    // As in the chat: its own colour stays in the dark too.
    val look = app.with(own).let { if (own.accent == null) it else it.copy(darkAccent = null) }
    val paint = rememberPreviewPaint()
    var sharing by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(startTab) }
    val undo = stringResource(DesignR.string.common_undo)
    val resetDone = stringResource(R.string.look_same_done)
    val name = chat?.title.orEmpty()
    fun set(done: () -> Unit = {}, edit: (ChatLook) -> ChatLook) = editor.change(done) { it.chatLook(id, edit) }
    fun hold(edit: (ChatLook) -> ChatLook) = editor.hold { it.chatLook(id, edit) }

    val used = stringResource(R.string.look_used)
    if (sharing) OtherChats(graph, id, { sharing = false }) { others ->
        val before = others.associateWith { editor.value.chat(it).look ?: ChatLook() }
        editor.change({ toast.show(used, undo) { editor.change { it.chatLooks(before) } } }) { it.chatLooks(others.associateWith { own }) }
    }
    PartsOpen(PartTabs.mapValues { stringResource(it.value.label) }, { part -> PartTabs[part]?.let { tab = it } }) { LookFrame(
        if (name.isEmpty()) stringResource(DesignR.string.common_chat_look) else stringResource(R.string.look_chat_of, shortName(name, chat?.kind)),
        back, toast, ChatTab.entries, tab, { it.label }, { tab = it }, modifier,
        actions = {
            if (own != ChatLook()) RoundButton(LineIcons.Copy, stringResource(R.string.look_use_elsewhere), { sharing = true })
            RoundButton(LineIcons.Reset, stringResource(DesignR.string.common_same_as_app), {
                if (own != ChatLook()) set({ toast.show(resetDone, undo) { set { own } } }) { ChatLook() }
            })
        },
        preview = { place, _ ->
            PreviewFrame(look.toSpec(), paint, place.fillMaxWidth()) {
                ChatSample(name, previewOptions(editor, sims), look.chatWallpaper, Modifier.fillMaxSize(), person = chat?.kind != ConversationKind.COMPANY)
            }
        },
    ) { now ->
        when (now) {
            ChatTab.COLOUR -> {
                ColourRow(
                    AccentColours, own.accent,
                    ColourActions({ c, from -> paint.spread(from); set { it.copy(accent = c) } }, { c -> hold { it.copy(accent = c) } }, editor::release),
                )
                val repaired = remember(own.accent) { own.accent?.let(::repairOf) }
                GuardStrip(repaired != null, { set { it.copy(accent = repaired) } })
                ModeChoice(own.mode) { mode -> set { it.copy(mode = mode) } }
                SameAsApp(own.accent == null && own.mode == null) { set { it.copy(accent = null, mode = null) } }
            }
            ChatTab.WALLPAPER -> {
                WallpaperPicker(look, own.wallpaper, toast, { w -> set { it.copy(wallpaper = w) } }, { w -> hold { it.copy(wallpaper = w) } }, editor::release)
                SameAsApp(own.wallpaper == null) { set { it.copy(wallpaper = null) } }
            }
            ChatTab.BUBBLES -> {
                BubbleTiles(look, own.bubble) { shape -> set { it.copy(bubble = shape) } }
                FillChoice(own.bubbleFill) { fill -> set { it.copy(bubbleFill = fill) } }
                val auto = stringResource(DesignR.string.common_auto)
                Labelled(stringResource(R.string.look_bubble_sent), below = true) {
                    BubbleColourRow(own.sentBubble, look.bubbleFill, auto, { c -> set { it.copy(sentBubble = c) } }, { c -> hold { it.copy(sentBubble = c) } }, editor::release)
                }
                Labelled(stringResource(R.string.look_bubble_received), below = true) {
                    BubbleColourRow(own.receivedBubble, BubbleFill.SOLID, auto, { c -> set { it.copy(receivedBubble = c) } }, { c -> hold { it.copy(receivedBubble = c) } }, editor::release)
                }
                SameAsApp(own.bubble == null && own.bubbleFill == null && own.sentBubble == null && own.receivedBubble == null) {
                    set { it.copy(bubble = null, bubbleFill = null, sentBubble = null, receivedBubble = null) }
                }
            }
            ChatTab.TEXT -> {
                TextSizeSlider(own.textScale ?: app.textScale, { v -> hold { it.copy(textScale = v) } }, editor::release)
                FontTiles(look, own.font) { font -> set { it.copy(font = font) } }
                SameAsApp(own.font == null && own.textScale == null) { set { it.copy(font = null, textScale = null) } }
            }
        }
    } }
}

/** Puts one look on several chats. */
internal fun AppSettings.chatLooks(looks: Map<ConversationId, ChatLook>): AppSettings =
    looks.entries.fold(this) { settings, (id, look) -> settings.chatLook(id) { look } }

private const val MostChats = 200

/** The user picks the chats that get this look too. */
@Composable
private fun OtherChats(graph: AppGraph, id: ConversationId, onDismiss: () -> Unit, onUse: (Set<ConversationId>) -> Unit) {
    val chats by remember(graph) { graph.conversations.top(ConversationFilter(), MostChats) }.collectAsStateWithLifecycle(emptyList())
    val chosen = remember { mutableStateSetOf<ConversationId>() }
    AppSheet(onDismiss, title = stringResource(R.string.look_use_elsewhere), scrolls = false) { closer ->
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            items(chats.filter { it.id != id }, key = { it.id.value }) { chat ->
                ToggleRow(chat.title, chat.id in chosen, { on -> if (on) chosen += chat.id else chosen -= chat.id }, leading = { Avatar(chat.title, size = 36.dp, group = chat.kind == ConversationKind.GROUP) })
            }
        }
        AppButton(
            if (chosen.isEmpty()) stringResource(R.string.look_use) else pluralStringResource(R.plurals.look_use_in, chosen.size, chosen.size),
            { onUse(chosen.toSet()); closer.close {} }, Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp), enabled = chosen.isNotEmpty(),
        )
    }
}

/** "Rohan" for a person, the whole name for a company or a group. */
private fun shortName(name: String, kind: ConversationKind?): String =
    if (kind == ConversationKind.PERSON && name.any { it.isLetter() }) name.substringBefore(' ') else name

@Composable
private fun SameAsApp(selected: Boolean, onClick: () -> Unit) = AppButton(
    stringResource(DesignR.string.common_same_as_app), onClick, Modifier.fillMaxWidth(), if (selected) ButtonKind.Soft else ButtonKind.Quiet,
    if (selected) LineIcons.Check else null,
)
