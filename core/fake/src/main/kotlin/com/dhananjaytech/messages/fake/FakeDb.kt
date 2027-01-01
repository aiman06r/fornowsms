package com.dhananjaytech.messages.fake

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.BlockRule
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.Draft
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.NotRecognised
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.SavedCorrection
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.defaultCategory

/** All dummy data as one immutable value. A change makes a new value; undo puts the old value back. */
internal data class FakeDb(
    /** `last`, `unreadCount`, `draft` and `binnedAt` are filled in by [view]. */
    val conversations: List<Conversation>,
    val messages: List<Message>,
    val categories: List<Category>,
    val rules: List<SortRule>,
    val reminders: List<Reminder>,
    val accounts: List<MoneyAccount>,
    val entries: List<MoneyEntry>,
    val notRecognised: List<NotRecognised>,
    val drafts: Map<ConversationId, Draft> = emptyMap(),
    /** Category a chat had before it was moved to Spam, for "Not spam". */
    val beforeSpam: Map<ConversationId, CategoryId> = emptyMap(),
    val corrections: List<SavedCorrection> = emptyList(),
    val blockRules: List<BlockRule> = emptyList(),
    val recentSearches: List<String> = emptyList(),
    val ignored: List<FakeIgnored.Item> = emptyList(),
)

internal fun FakeDb.view(c: Conversation, bin: Boolean = false): Conversation {
    val own = messages.filter { it.conversationId == c.id && (it.binnedAt != null) == bin }
    return c.copy(
        last = own.maxByOrNull { it.at },
        unreadCount = own.count { !it.read },
        draft = drafts[c.id]?.body,
        folder = if (bin) Folder.BIN else c.folder,
        binnedAt = if (bin) own.maxOfOrNull { it.binnedAt ?: 0 } else null,
    )
}

internal fun FakeDb.list(filter: ConversationFilter): List<Conversation> {
    val bin = filter.folder == Folder.BIN
    return conversations.asSequence()
        .filter { bin || it.folder == filter.folder }
        .map { view(it, bin) }
        .filter { it.last != null || (!bin && it.draft != null) }
        .filter { if (filter.category == null || filter.category == CategoryId.ALL) filter.folder != Folder.INBOX || it.category != CategoryId.SPAM else it.category == filter.category }
        .filter { filter.sim.matches(it.last) }
        .filter { !filter.unreadOnly || it.unreadCount > 0 }
        .filter { !filter.peopleOnly || it.kind != ConversationKind.COMPANY }
        .filter { filter.pinned == null || it.pinned == filter.pinned }
        .sortedByDescending { it.last?.at ?: Long.MAX_VALUE }
        .toList()
}

internal fun SimFilter.matches(message: Message?): Boolean = when (this) {
    SimFilter.All -> true
    is SimFilter.One -> message?.simId == simId
    SimFilter.Unknown -> message != null && message.simId == null
}

internal fun SortRule.matches(message: Message): Boolean {
    if (conditions.isEmpty()) return false
    val test = { c: RuleCondition ->
        when (c) {
            is RuleCondition.SenderContains -> c.text.isNotBlank() && message.address.contains(c.text, ignoreCase = true)
            is RuleCondition.SenderIs -> message.address == c.key || message.insight?.sender?.groupKey == c.key
            is RuleCondition.BodyContains -> c.text.isNotBlank() && message.body.contains(c.text, ignoreCase = true)
            is RuleCondition.KindIs -> message.insight?.kind == c.kind
            is RuleCondition.OnSim -> message.simId == c.simId
            is RuleCondition.InTab -> message.tab() == c.category
        }
    }
    return if (matchAll) conditions.all(test) else conditions.any(test)
}

/** Where the message is without a rule. */
internal fun Message.tab(): CategoryId? = when (insight?.topic) {
    "health" -> CategoryId.HEALTH
    "food" -> CategoryId.FOOD
    else -> insight?.defaultCategory()
}

/** The amount a message is about, if any. */
internal fun Message.amount(): Money? = when (val d = insight?.detail) {
    is Detail.Transaction -> d.amount
    is Detail.Bill -> d.amount
    is Detail.Otp -> d.amount
    else -> null
}
