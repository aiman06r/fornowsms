package com.dhananjaytech.messages.model

import kotlinx.serialization.Serializable

/*
 * Ids are small wrapper types, so a message id can never be passed where a conversation id is expected.
 * All ids survive a rebuild of our index: they are made from what Android stores, not from row numbers.
 */

/** Opaque. Never parse it. One sender group in one category is one conversation (see [Conversation]). */
@Serializable @JvmInline value class ConversationId(val value: String)

/** Opaque. Made from the kind (SMS, MMS, not yet sent) and Android's own id. */
@Serializable @JvmInline value class MessageId(val value: String)

@Serializable @JvmInline value class CategoryId(val value: String) {
    companion object {
        /** The "All" tab. It is a tab, not a place a conversation can be moved to. */
        val ALL = CategoryId("all")
        val PERSONAL = CategoryId("personal")
        /** Messages of a company that are no payment, bill, trip, order or offer: "Your SIM is active", "Complaint received". */
        val SERVICES = CategoryId("services")
        /** The tab named "Transactions". */
        val MONEY = CategoryId("money")
        val OTP = CategoryId("otp")
        val BILLS = CategoryId("bills")
        val TRAVEL = CategoryId("travel")
        val ORDERS = CategoryId("orders")
        /** Built-in tabs for what a message is about. The ids are those of the spending tabs a user could add before. */
        val HEALTH = CategoryId("spend-health")
        val FOOD = CategoryId("spend-food")
        val OFFERS = CategoryId("offers")
        val SPAM = CategoryId("spam")
    }
}

/** Android's subscription id of a SIM. */
@Serializable @JvmInline value class SimId(val value: Int)

@Serializable @JvmInline value class ReminderId(val value: String)

/** A bank account, card or wallet found in messages. */
@Serializable @JvmInline value class AccountId(val value: String)

/** A colour as 0xAARRGGBB. In Compose: `Color(argb)`. */
typealias Argb = Int

/** `argb(0xFFD64545)` avoids `.toInt()` at every colour literal. */
fun argb(hex: Long): Argb = hex.toInt()
