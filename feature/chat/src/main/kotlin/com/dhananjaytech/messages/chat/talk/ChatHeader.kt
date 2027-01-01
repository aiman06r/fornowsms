package com.dhananjaytech.messages.chat.talk

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.ChatAvatar
import com.dhananjaytech.messages.chat.common.HeaderPhoto
import com.dhananjaytech.messages.chat.common.dial
import com.dhananjaytech.messages.chat.text.words
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppMenu
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ChoiceChip
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.MenuItem
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SearchField
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.icon
import com.dhananjaytech.messages.design.icon.label
import com.dhananjaytech.messages.design.motion.shared
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.Participant

/** The kind of sender. The sender IDs are on the details page, one tap on the header away. */
@Composable
private fun Conversation.senderLine(typeLabel: Boolean): String =
    last?.insight?.sender?.suffix?.words()?.takeIf { typeLabel }?.let { stringResource(it) }.orEmpty()

@Composable
internal fun ChatHeader(
    chat: Conversation?, category: Category?, typeLabel: Boolean, menu: @Composable () -> List<MenuItem>, /** False: the newest message is a scam. */ calls: Boolean, onBack: () -> Unit, onTitle: () -> Unit, onNoApp: () -> Unit, modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val type = AppTheme.type
    var open by remember { mutableStateOf<Boolean?>(null) }
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 2.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        RoundButton(LineIcons.Back, stringResource(DesignR.string.common_back), onBack)
        if (chat == null) {
            Box(Modifier.weight(1f))
            return@Row
        }
        val company = chat.kind == ConversationKind.COMPANY
        // Two numbers do not fit in one line, and their last digits are what tells them apart.
        val two = chat.participants.takeIf { chat.kind == ConversationKind.GROUP && it.size == 2 && it.none(Participant::isSavedContact) }?.map { it.name ?: it.address }
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).tap(label = stringResource(if (company) R.string.chat_sender_details else if (chat.kind == ConversationKind.GROUP) R.string.chat_group_people else R.string.chat_contact), onClick = onTitle).heightIn(min = 48.dp),
            Arrangement.spacedBy(9.dp), Alignment.CenterVertically,
        ) {
            val key = Modifier.shared("avatar-${chat.id.value}")
            if (company && category != null) IconTile(category.icon, key, Color(category.colour), 36.dp) else ChatAvatar(chat, key, HeaderPhoto)
            Column(Modifier.weight(1f)) {
                AppText(two?.first() ?: chat.title, Modifier.shared("name-${chat.id.value}", text = true).semantics { heading() }, type.detailTitle.capped(1.4f), maxLines = 1)
                val line = when (chat.kind) {
                    ConversationKind.COMPANY -> chat.senderLine(typeLabel)
                    ConversationKind.GROUP -> two?.last() ?: pluralStringResource(R.plurals.chat_people, chat.participants.size, chat.participants.size)
                    ConversationKind.PERSON -> ""
                }
                if (line.isNotEmpty()) AppText(line, style = type.meta.capped(1.6f), color = AppTheme.colors.inkSoft, maxLines = 1)
            }
        }
        val number = chat.participants.firstOrNull()?.address
        if (calls && chat.kind == ConversationKind.PERSON && !number.isNullOrBlank()) {
            RoundButton(LineIcons.Phone, stringResource(R.string.chat_call, chat.title), { if (!context.dial(number)) onNoApp() })
        }
        Box {
            RoundButton(LineIcons.More, stringResource(DesignR.string.common_more), { open = true })
            // Keep the menu composed through its closing animation.
            if (open != null) AppMenu(open == true, { open = false }, menu())
        }
    }
}

/** The header while searching inside the chat: the words, how many places, and one up or down. */
@Composable
internal fun FindBar(words: String, onWords: (String) -> Unit, place: Int, count: Int, onStep: (Int) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val colors = AppTheme.colors
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 2.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        RoundButton(LineIcons.Close, stringResource(R.string.chat_close_search), onClose)
        SearchField(words, onWords, stringResource(R.string.chat_search_chat), Modifier.weight(1f).focusRequester(focus), onSearch = { onStep(1) })
        if (words.isNotBlank()) {
            AppText(
                if (count == 0) stringResource(R.string.chat_no_match) else stringResource(R.string.chat_match, place + 1, count),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }, AppTheme.type.meta.capped(1.4f), colors.inkSoft, maxLines = 1,
            )
            if (count > 1) {
                // Older messages are higher on the screen, so "up" is the next match.
                RoundButton(LineIcons.ChevronUp, stringResource(R.string.chat_older_match), { onStep(1) }, filled = false)
                RoundButton(LineIcons.ChevronDown, stringResource(R.string.chat_newer_match), { onStep(-1) }, filled = false)
            }
        }
    }
}

/** Other tabs of the same company: "Transactions" next to "OTP". */
@Composable
internal fun Siblings(chat: Conversation, siblings: List<Conversation>, categories: List<Category>, onOpen: (Conversation) -> Unit, modifier: Modifier = Modifier) {
    if (siblings.isEmpty()) return
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
        (listOf(chat) + siblings).sortedBy { c -> categories.indexOfFirst { it.id == c.category } }.forEach { each ->
            val category = categories.firstOrNull { it.id == each.category } ?: return@forEach
            ChoiceChip(category.label(), each.id == chat.id, { if (each.id != chat.id) onOpen(each) })
        }
    }
}
