package com.dhananjaytech.messages.data.index

import com.dhananjaytech.messages.data.db.SortInput
import com.dhananjaytech.messages.data.whyText
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.SenderSuffix
import com.dhananjaytech.messages.intel.SmsInsight
import com.dhananjaytech.messages.intel.Why
import com.dhananjaytech.messages.intel.WhyCode
import com.dhananjaytech.messages.model.BlockKind
import com.dhananjaytech.messages.model.BlockRule
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.RuleSource
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.defaultCategory
import com.dhananjaytech.messages.model.settings.SpamStrictness

class Place(val category: String, val why: String?)

/** Decides the category of one message. Order: moved by hand, block and allow list, corrections, rules, engine. */
class Sorter(
    rules: List<SortRule>,
    blocks: List<BlockRule>,
    /** SpendSense category key to the tab that collects it. */
    private val spendTabs: Map<String, String>,
    categories: Set<String>,
    val strictness: SpamStrictness,
    keyOf: (String) -> String,
) {
    private val rules = rules.filter { it.enabled && it.conditions.isNotEmpty() && it.target.value in categories }
        .sortedBy { if (it.source == RuleSource.CORRECTION) 0 else 1 }.map { Prepared(it, keyOf) }
    private val blocked = blocks.filter { !it.allow && it.value.isNotBlank() }.map { BlockMatcher(it, keyOf) }
    private val allowed = blocks.filter { it.allow && it.value.isNotBlank() }.map { BlockMatcher(it, keyOf) }
    private val known = categories
    private val spamFrom = when (strictness) {
        SpamStrictness.RELAXED -> 0.85f
        SpamStrictness.NORMAL -> 0.6f
        SpamStrictness.STRICT -> 0.4f
    }

    fun place(m: SortInput): Place {
        m.moved?.takeIf { it in known }?.let { return Place(it, why(WhyCode.MOVED)) }
        val allow = allowed.any { it.matches(m) }
        if (!allow) blocked.firstOrNull { it.matches(m) }?.let { return Place(SPAM, why(WhyCode.BLOCKED, it.rule.value)) }
        val base = base(m, allow)
        rules.firstOrNull { it.matches(m, base.category) && !spares(it.rule, m) }?.let {
            return Place(it.rule.target.value, why(if (it.rule.source == RuleSource.CORRECTION) WhyCode.CORRECTION else WhyCode.RULE, it.rule.id))
        }
        return base
    }

    /** The tab of a message without the user's rules, for `RuleCondition.InTab`. */
    fun base(m: SortInput): String = base(m, allowed.any { it.matches(m) }).category

    private fun base(m: SortInput, allow: Boolean): Place {
        val looksBad = m.kind == MessageKind.SPAM.name || m.kind == MessageKind.SCAM.name
        if (looksBad && !allow && m.confidence >= spamFrom) return Place(SPAM, null)
        // A person, a group and a short number have one conversation, and it stays where it is.
        val category = m.spend?.takeIf { m.kind !in OWN_TAB && !Senders.isOneChat(m.chat) }?.let(spendTabs::get) ?: m.fallback
        return Place(category, if (looksBad) why(if (allow) WhyCode.ALLOWED else WhyCode.NOT_SURE) else null)
    }

    /** "Spam" and "always to Spam" on a company never hide its codes and payments. Only the block list does. */
    private fun spares(rule: SortRule, m: SortInput) =
        rule.source == RuleSource.CORRECTION && rule.target == CategoryId.SPAM && m.kind in NEVER_HIDDEN && !Senders.isOneChat(m.chat)

    fun isBlocked(chat: String, address: String): Boolean {
        val probe = SortInput(0, address, "", false, chat, chat, "", 0, null, "", 0f, null, null, null)
        return allowed.none { it.matches(probe) } && blocked.any { it.bySender && it.matches(probe) }
    }

    private fun why(code: WhyCode, evidence: String? = null) = whyText(listOf(Why(code, evidence)))

    companion object {
        private const val SPAM = "spam"
        /** These never go to a spending tab. */
        private val OWN_TAB = setOf(MessageKind.OTP.name, MessageKind.OFFER.name, MessageKind.TRAVEL.name, MessageKind.PERSONAL.name)
        val NEVER_HIDDEN = setOf(MessageKind.OTP.name, MessageKind.TRANSACTION.name)

        /** Where a message goes when Spam is not an answer. */
        fun fallback(insight: SmsInsight): CategoryId = when (insight.kind) {
            MessageKind.SPAM, MessageKind.SCAM -> when (insight.detail) {
                is Detail.Transaction -> CategoryId.MONEY
                is Detail.Otp -> CategoryId.OTP
                is Detail.Bill -> CategoryId.BILLS
                is Detail.Trip -> CategoryId.TRAVEL
                is Detail.Parcel -> CategoryId.ORDERS
                is Detail.Offer -> CategoryId.OFFERS
                is Detail.Balance -> CategoryId.MONEY
                is Detail.Event, null -> when {
                    insight.sender.suffix == SenderSuffix.PROMOTIONAL -> CategoryId.OFFERS
                    insight.sender.brand != null || insight.sender.suffix != SenderSuffix.NONE -> CategoryId.SERVICES
                    else -> CategoryId.PERSONAL
                }
            }
            else -> insight.defaultCategory()
        }
    }
}

/** [text] with no letter, sign or figure of any script beside it. */
private fun wholeWord(text: String) = Regex("(?<![\\p{L}\\p{M}\\p{N}])" + Regex.escape(text) + "(?![\\p{L}\\p{M}\\p{N}])", RegexOption.IGNORE_CASE)

/** One rule with its sender keys looked up once. */
class Prepared(val rule: SortRule, keyOf: (String) -> String) {
    private val keys = rule.conditions.map { c -> (c as? RuleCondition.SenderIs)?.let { setOf(it.key, keyOf(it.key)) } }

    private val words = rule.conditions.map { c -> (c as? RuleCondition.BodyContains)?.takeIf { it.whole && it.text.isNotBlank() }?.let { wholeWord(it.text.trim()) } }

    /** [base] = the tab of the message without rules. */
    fun matches(m: SortInput, base: String): Boolean {
        if (m.outgoing || rule.conditions.isEmpty()) return false
        fun test(i: Int): Boolean = when (val c = rule.conditions[i]) {
            is RuleCondition.SenderIs -> m.chat in keys[i]!!
            is RuleCondition.SenderContains -> c.text.isNotBlank() && m.address.contains(c.text.trim(), ignoreCase = true)
            is RuleCondition.BodyContains -> words[i]?.containsMatchIn(m.body) ?: (c.text.isNotBlank() && m.body.contains(c.text.trim(), ignoreCase = true))
            is RuleCondition.KindIs -> m.kind == c.kind.name
            is RuleCondition.OnSim -> m.sim == c.simId.value
            is RuleCondition.InTab -> base == c.category.value
        }
        return if (rule.matchAll) rule.conditions.indices.all(::test) else rule.conditions.indices.any(::test)
    }
}

private class BlockMatcher(val rule: BlockRule, keyOf: (String) -> String) {
    private val value = rule.value.trim()
    val bySender = rule.kind == BlockKind.NUMBER || rule.kind == BlockKind.SENDER_ID
    private val key = if (bySender) keyOf(value) else null
    /** "*" stands for any text and "?" for one character. No regular expressions: a bad one could hang the app. */
    private val pattern = if (rule.kind == BlockKind.PATTERN) glob(value) else null
    /** "140*" is written as people dial it, and the number arrives as "+91140…". Tested against the chat key, which has the country. */
    private val abroad = if (rule.kind != BlockKind.PATTERN || value.none { it.isDigit() } || value.any { !it.isDigit() && it !in "*? " }) emptyList() else {
        val text = value.filter { it != ' ' }
        val sample = text.filter { it.isDigit() }.take(10).padEnd(10, '0')
        val home = keyOf(sample).takeIf { it.startsWith("tel:+") && it.endsWith(sample) }?.removeSuffix(sample)
        // With the country, but without "+". Not for every number: "140*" must not mean "+1 408…" in America.
        if (home == null) emptyList() else listOfNotNull(home + text, ("tel:+$text").takeIf { it.startsWith(home) }).map(::glob)
    }
    private val word = if (rule.kind == BlockKind.WORD) wholeWord(value) else null

    fun matches(m: SortInput): Boolean = when (rule.kind) {
        BlockKind.NUMBER, BlockKind.SENDER_ID -> m.chat == key || m.chat == value || m.address.equals(value, ignoreCase = true)
        BlockKind.WORD -> word!!.containsMatchIn(m.body)
        BlockKind.PATTERN -> pattern!!.matches(m.address) || abroad.any { it.matches(m.chat) } || (value.any { it.isLetter() } && pattern.containsMatchIn(m.body))
    }

    private fun glob(text: String) = Regex(text.map { c -> when (c) { '*' -> ".*?"; '?' -> "."; else -> Regex.escape(c.toString()) } }.joinToString(""), RegexOption.IGNORE_CASE)
}
