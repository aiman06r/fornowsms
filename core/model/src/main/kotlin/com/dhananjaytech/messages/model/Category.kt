package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.SmsInsight
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class CategoryOrigin {
    /** All, Personal, Transactions, OTP, Bills, Travel, Orders, Health, Food, Services, Offers, Spam. Cannot be deleted, can be hidden. */
    BUILT_IN,
    /** Made by the user. */
    OWN,
    /** A SpendSense spending category added as a tab (Groceries, Recharge). */
    SPENDING,
}

/** A tab. The order of the list from [CategoryRepository.categories] is the tab order. */
@Serializable
data class Category(
    val id: CategoryId,
    /** Null = the built-in, translated name. A user's name always wins. */
    val name: String? = null,
    val origin: CategoryOrigin = CategoryOrigin.OWN,
    val colour: Argb,
    /** The design module turns the key into an icon. SpendSense icons use their SpendSense name, e.g. "education". */
    val iconKey: String,
    val hidden: Boolean = false,
    /** Only for SPENDING and the built-in Health and Food: the value of `Detail.Transaction.spendCategory` or `SmsInsight.topic` it collects. */
    val spendCategory: String? = null,
)

/** Where the engine's answer lands before any rule of the user. */
fun SmsInsight.defaultCategory(): CategoryId = when (kind) {
    MessageKind.PERSONAL -> CategoryId.PERSONAL
    // Only people belong in Personal: the visit of a company's technician is not a chat.
    MessageKind.APPOINTMENT -> if (sender.isPhoneNumber) CategoryId.PERSONAL else CategoryId.SERVICES
    MessageKind.SERVICE -> CategoryId.SERVICES
    MessageKind.TRANSACTION -> CategoryId.MONEY
    MessageKind.OTP -> CategoryId.OTP
    MessageKind.BILL -> CategoryId.BILLS
    MessageKind.TRAVEL -> CategoryId.TRAVEL
    MessageKind.ORDER -> CategoryId.ORDERS
    MessageKind.OFFER -> CategoryId.OFFERS
    MessageKind.SPAM, MessageKind.SCAM -> CategoryId.SPAM
}

/** A sorting rule the user can read, edit and delete. */
@Serializable
data class SortRule(
    val id: String,
    val target: CategoryId,
    val conditions: List<RuleCondition>,
    /** True = every condition must match. False = any one. */
    val matchAll: Boolean = true,
    val enabled: Boolean = true,
    val source: RuleSource = RuleSource.USER,
)

@Serializable
enum class RuleSource {
    USER,
    /** Made by "Always put this sender here" or "Not spam". */
    CORRECTION,
}

@Serializable
sealed interface RuleCondition {
    @Serializable @SerialName("senderContains") data class SenderContains(val text: String) : RuleCondition
    /** [key] is a `SenderInfo.groupKey` or a phone number. */
    @Serializable @SerialName("senderIs") data class SenderIs(val key: String) : RuleCondition
    /** [whole] = only as a word of its own: "cab" is not in "cable". Rules from before it stay as they were. */
    @Serializable @SerialName("bodyContains") data class BodyContains(val text: String, val whole: Boolean = false) : RuleCondition
    @Serializable @SerialName("kindIs") data class KindIs(val kind: MessageKind) : RuleCondition
    @Serializable @SerialName("onSim") data class OnSim(val simId: SimId) : RuleCondition
    /** Without any rule the message would be in this tab. So "always" for the offers of a bank leaves its codes and payments alone. */
    @Serializable @SerialName("inTab") data class InTab(val category: CategoryId) : RuleCondition
}

/** Live preview while the user edits a rule: how many messages would move, and a few of them. */
data class RulePreview(val messageCount: Int, val samples: List<Message>)
