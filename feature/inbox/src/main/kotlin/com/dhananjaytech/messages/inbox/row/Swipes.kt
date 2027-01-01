package com.dhananjaytech.messages.inbox.row

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.SwipeAction
import com.dhananjaytech.messages.design.component.SwipeDemo
import com.dhananjaytech.messages.design.component.SwipeDeparture
import com.dhananjaytech.messages.design.component.SwipeRow
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.inbox.R
import com.dhananjaytech.messages.inbox.text.Words
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.settings.SwipeAction as Swipe

/** What a swipe on a row does, from the settings. */
@Immutable
internal data class SwipeSetup(val right: Swipe, val left: Swipe, /** The part of the row that the finger must travel. */ val share: Float, /** In the archive "Archive" brings a chat back. */ val archived: Boolean = false) {
    val none get() = right == Swipe.NONE && left == Swipe.NONE
}

@Stable
internal interface SwipeTarget {
    fun act(row: RowUi, action: ConversationAction)
    fun star(row: RowUi)
    fun call(row: RowUi)
    fun remind(row: RowUi)
    fun move(row: RowUi)
}

private class Look(val label: Int, val icon: ImageVector, val color: Color, val removes: Boolean = false, val run: () -> Unit)

private fun look(action: Swipe, row: RowUi, target: SwipeTarget, archived: Boolean): Look? = when (action) {
    Swipe.NONE -> null
    Swipe.ARCHIVE ->
        if (archived) Look(R.string.inbox_do_unarchive, LineIcons.Reset, TileTint.Green, true) { target.act(row, ConversationAction.UNARCHIVE) }
        else Look(DesignR.string.common_archive, LineIcons.Archive, TileTint.Green, true) { target.act(row, ConversationAction.ARCHIVE) }
    Swipe.DELETE -> Look(DesignR.string.common_delete, LineIcons.Trash, TileTint.Wine, true) { target.act(row, ConversationAction.DELETE) }
    Swipe.MARK_READ ->
        if (row.unread > 0) Look(R.string.inbox_do_read, LineIcons.MailOpen, TileTint.DeepBlue) { target.act(row, ConversationAction.MARK_READ) }
        else Look(R.string.inbox_do_unread, LineIcons.Message, TileTint.DeepBlue) { target.act(row, ConversationAction.MARK_UNREAD) }
    Swipe.PIN ->
        if (row.pinned) Look(DesignR.string.common_unpin, LineIcons.Pin, TileTint.Brown) { target.act(row, ConversationAction.UNPIN) }
        else Look(DesignR.string.common_pin, LineIcons.PinFilled, TileTint.Brown) { target.act(row, ConversationAction.PIN) }
    Swipe.STAR -> if (row.messageId == null) null else Look(if (row.starred) DesignR.string.common_remove_star else DesignR.string.common_star, if (row.starred) LineIcons.Star else LineIcons.StarFilled, TileTint.Gold) { target.star(row) }
    Swipe.SPAM ->
        if (row.category == CategoryId.SPAM) Look(DesignR.string.common_not_spam, LineIcons.ShieldCheck, TileTint.Green, true) { target.act(row, ConversationAction.NOT_SPAM) }
        else Look(DesignR.string.common_put_in_spam, LineIcons.ShieldAlert, TileTint.Wine, true) { target.act(row, ConversationAction.SPAM) }
    // A company cannot be called back on its sender ID.
    Swipe.CALL -> if (row.phone == null) null else Look(DesignR.string.common_call, LineIcons.Phone, TileTint.Green) { target.call(row) }
    Swipe.REMIND -> Look(R.string.inbox_do_remind, LineIcons.Bell, TileTint.Pink) { target.remind(row) }
    Swipe.MOVE -> Look(DesignR.string.common_move, LineIcons.Move, TileTint.Purple) { target.move(row) }
}

/** The actions of a row for the finger and, with the same words, for TalkBack. */
@Immutable
internal class RowSwipes(val right: SwipeAction?, val left: SwipeAction?, val spoken: List<CustomAccessibilityAction>)

private val noSwipes = RowSwipes(null, null, emptyList())

@Composable
internal fun rememberSwipes(row: RowUi, setup: SwipeSetup, target: SwipeTarget, words: Words): RowSwipes = remember(row, setup, target, words) {
    if (setup.none) return@remember noSwipes
    fun make(action: Swipe) = look(action, row, target, setup.archived)?.let { SwipeAction(words.get(it.label), it.icon, it.color, it.removes) { it.run() } }
    val right = make(setup.right)
    val left = make(setup.left)
    RowSwipes(right, left, listOfNotNull(right, left).distinctBy { it.label }.map { a -> CustomAccessibilityAction(a.label) { a.onTrigger(); true } })
}

/** The row follows the finger. Without any action the sideways drag belongs to the tabs. */
@Composable
internal fun Swipeable(swipes: RowSwipes, setup: SwipeSetup, enabled: Boolean, modifier: Modifier = Modifier,
    departure: SwipeDeparture? = null, onDeparture: (SwipeDeparture) -> Unit = {}, demo: SwipeDemo? = null, content: @Composable () -> Unit) {
    if (setup.none) return androidx.compose.foundation.layout.Box(modifier) { content() }
    // TalkBack stands on the row inside, which has the same actions. Here they would never be reached.
    SwipeRow(swipes.right, swipes.left, modifier.semantics { customActions = emptyList() }, enabled, share = setup.share, departure = departure, onDeparture = onDeparture, demo = demo, content = content)
}
