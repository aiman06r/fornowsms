package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money

/** [OTHER]: a bank account, and no message says which sort. */
enum class AccountKind { SAVINGS, SALARY, CURRENT, CREDIT_CARD, DEBIT_CARD, WALLET, LOAN, OTHER }

/** A bank account, card or wallet seen in messages. Named MoneyAccount so it is not mixed up with Android's Account. */
data class MoneyAccount(
    val id: AccountId,
    /** Brand from our directory, or the user's own name for it. */
    val name: String,
    val kind: AccountKind,
    /** Last four digits. */
    val ending: String?,
    /** Last balance a message stated. Never a sum we calculated. */
    val balance: Money? = null,
    /** Credit card: amount due. */
    val due: Money? = null,
    val limit: Money? = null,
    /** Time of the message that gave [balance] or [due]. */
    val asOf: Long? = null,
    val simId: SimId? = null,
    val hidden: Boolean = false,
    /** What the messages say. [kind] is another one when the user chose it. */
    val foundKind: AccountKind = kind,
    val kindByUser: Boolean = false,
    /** The bank wrote that it is closed. */
    val closed: Boolean = false,
    /** What a credit card may still spend. */
    val available: Money? = null,
    val availableAt: Long? = null,
    /** The last payment of this card's or loan's bill that a message confirmed. */
    val paidAt: Long? = null,
    /** Other ids of the same account: the bank writes "XX391" and "XX4391". */
    val also: Set<AccountId> = emptySet(),
) {
    fun owns(account: AccountId?): Boolean = account != null && (account == id || account in also)
}

/** One payment or income found in a message. */
data class MoneyEntry(
    val messageId: MessageId,
    val conversationId: ConversationId,
    val accountId: AccountId?,
    val amount: Money,
    val incoming: Boolean,
    /** Merchant or person. */
    val counterparty: String?,
    val at: Long,
    /** Spending category: SpendSense's name in lower case ("food", "bills", "emi/loan", "salary", "other"). */
    val spendCategory: String,
    val status: Detail.Transaction.Status = Detail.Transaction.Status.DONE,
    /** True when the user corrected a value. */
    val corrected: Boolean = false,
    /**
     * False when the words of the message do not say if the money came in or went out. Then show the amount without a
     * sign and in the neutral colour, leave it out of the sums of "in" and "out", and let the user choose.
     */
    val directionSure: Boolean = true,
    /**
     * Another message is about the same payment (the bank and the shop, or the bank and the UPI app), and that one is in the
     * sums. This one is in no sum. Null = it counts itself.
     */
    val sameAs: MessageId? = null,
    /** False in the chat of a person: nothing is learned from it, so do not offer "Always for …". */
    val teaches: Boolean = true,
)

/** Always worded "from your messages", never "total spent". */
data class MoneySummary(val income: Money, val spent: Money, val entryCount: Int)

/** A bank message the app could not read. Shown in the "Not recognised" list. */
data class NotRecognised(val message: Message, val senderTitle: String)

/** What the user fixed on one message. Null fields stay as the engine read them. */
data class Correction(
    val amount: Money? = null,
    val incoming: Boolean? = null,
    val at: Long? = null,
    val accountId: AccountId? = null,
    val counterparty: String? = null,
    val spendCategory: String? = null,
    /** True = this is not a payment at all. */
    val notMoney: Boolean = false,
    /** True = the user ignored the message: it also makes no reminder. Only together with [notMoney]. */
    val ignored: Boolean = false,
)

/** A correction the app remembers and uses for later messages. The user can read and delete it. */
data class SavedCorrection(
    val id: String,
    /** `SenderInfo.groupKey` or number it applies to. The category of a shop applies to every sender; then this is where it was learned. */
    val senderKey: String,
    /** Merchant text it applies to, if any. */
    val counterparty: String?,
    val correction: Correction,
    val madeAt: Long,
)
