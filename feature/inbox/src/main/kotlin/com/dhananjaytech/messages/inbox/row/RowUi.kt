package com.dhananjaytech.messages.inbox.row

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.component.Money
import com.dhananjaytech.messages.design.component.SimStyle
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.MessageId

/** What stands at the start of a row. */
@Immutable
internal sealed interface Picture {
    data class Person(val name: String, val photo: String?, val group: Boolean) : Picture
    data class Icon(val icon: IconRef, val color: Color) : Picture

    /** A company whose message has no picture of its own. */
    data class Letters(val text: String, val color: Color) : Picture
}

/** The useful part of a message, at the end of the second line. */
@Immutable
internal sealed interface Fact {
    data class Amount(val text: String, val kind: Money, val hidden: Boolean) : Fact

    /** [code] is copied exactly as it came; [shown] only looks nicer. While [hidden] the screen draws dots until a tap. */
    data class Code(
        val code: String, val shown: String, val color: Color, val hidden: Boolean, val label: String,
        /** From when until when the code works. Null: it has no end. */ val from: Long = 0, val until: Long? = null,
    ) : Fact
    data class Plain(val text: String) : Fact

    /** The app is less than 60% sure where this belongs. A tap lets the user say it. */
    data object NotSure : Fact
}

/** Today, Yesterday, this week, then months. [key] is stable for the list. */
@Immutable
internal data class DayGroup(val key: String, val title: String)

/** One conversation, ready to draw. Made in the background, so a row does no work while the list scrolls. */
@Immutable
internal data class RowUi(
    val id: ConversationId,
    val messageId: MessageId?,
    val title: String,
    val picture: Picture,
    val snippet: AnnotatedString,
    val time: String,
    val spoken: String,
    val group: DayGroup,
    val fact: Fact? = null,
    val sim: SimStyle? = null,
    val simName: Boolean = false,
    val unread: Int = 0,
    val pinned: Boolean = false,
    val muted: Boolean = false,
    val starred: Boolean = false,
    val category: CategoryId = CategoryId.PERSONAL,
    /** A number that can be called; null for companies. */
    val phone: String? = null,
    val company: Boolean = false,
    /** A company with a chat in every tab it writes for. A person, a group and a short number have one chat. */
    val split: Boolean = false,
    /** Bin only: days until it is gone. */
    val daysLeft: Int? = null,
    /** A payment or a bill without readable facts: gone as a whole while Money is locked. */
    val money: Boolean = false,
    /** The same row without amounts, for the lock on Money. Null when that lock is not used. */
    val quiet: RowUi? = null,
    /** The user's own words, a draft or a sent message, that may hold a code: not for a screen that is shared. */
    val secret: Boolean = false,
    /** A lock hides the words. */
    val locked: Boolean = false,
    /** When the last message came. */
    val at: Long = 0,
    /** Money that left the account, a scam warning or a bill that is due: it stays bold until the chat is opened. */
    val loud: Boolean = false,
    /** The same row without what a card above the list already says: no amount, seat or code. Null when nothing changes. */
    val brief: RowUi? = null,
    /** [spoken] once the time of its code is over. Null when that changes nothing. */
    val spokenOld: String? = null,
)

/** The message list is flat: bands and rows, each its own lazy item, drawn as slices of one card. */
@Immutable
internal sealed interface ListItem {
    data class Band(val group: DayGroup) : ListItem
    data class Row(val row: RowUi) : ListItem
}

internal val ListItem.key: String
    get() = when (this) {
        is ListItem.Band -> "band-" + group.key
        is ListItem.Row -> "row-" + row.id.value
    }
