package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.intel.Money

data class SearchQuery(
    val text: String = "",
    /** Null = every category, Spam included. */
    val category: CategoryId? = null,
    val sim: SimFilter = SimFilter.All,
    /** Search inside one chat only. */
    val conversationId: ConversationId? = null,
    val from: Long? = null,
    val until: Long? = null,
    val minAmount: Money? = null,
    val maxAmount: Money? = null,
    val hasCode: Boolean = false,
    val hasLink: Boolean = false,
    val starredOnly: Boolean = false,
    val includeArchive: Boolean = true,
    /** Without payments and bills: what a chat covers while Money is locked. It alone does not make a query. */
    val withoutPayments: Boolean = false,
    /** Every tab of a company chosen in the Person filter. */
    val groupKey: String? = null,
) {
    val isEmpty: Boolean
        get() = text.isBlank() && groupKey == null && category == null && from == null && until == null && minAmount == null &&
            maxAmount == null && !hasCode && !hasLink && !starredOnly
}

data class SearchHit(
    val message: Message,
    val conversationTitle: String,
    /** Character ranges of [Message.body] to highlight. */
    val matches: List<IntRange> = emptyList(),
)
