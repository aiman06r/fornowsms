package com.dhananjaytech.messages.intel

/**
 * The small model that reads a message beside the rules (model 10, `ml/v10/CONTRACT.md`). This file is plain Kotlin:
 * who uses it knows nothing about files, tensors or Android.
 *
 * Null as an answer always means "the rules decide alone": the app has no model, the phone cannot run it, or the
 * caller is on the main thread. Nothing here throws.
 */
interface ModelReader {
    /** Reads one message. The first call after a pause also opens the model, so it takes longer. Safe from several threads. */
    fun read(sender: String, body: String): ModelReading?

    /**
     * The same for many messages, in the same order, on [workers] threads (the caller is one of them). It cannot be
     * stopped in the middle, so give it groups of about 100. Several threads are for the open app or a charging phone.
     */
    fun readAll(messages: List<ModelInput>, workers: Int = 1): List<ModelReading?>

    /** Names the pack of the model ("v10-…"), known without opening it. A stored reading of another one is old. Null = nothing can be read. */
    val version: String? get() = null
}

data class ModelInput(val sender: String, val body: String)

data class ModelReading(
    val kind: ModelAnswer<MessageKind>,
    val money: ModelAnswer<ModelMoney>,
    val direction: ModelAnswer<ModelDirection>,
    /** In the order of the text. The same role can come more than once. */
    val values: List<ModelValue>,
    /**
     * The money did not move, and the model is sure enough of that: a payment that the rules read is marked "not sure"
     * and stays out of every sum.
     */
    val veto: Boolean,
    /**
     * The message was longer than the model can read. Nothing is known about its end, so [money], [direction] and a value
     * that stands at the cut are never marked as good enough here; a value that is missing says nothing.
     */
    val cut: Boolean,
    /** `scam_alone` of the pack: from this confidence on the model may call a message SCAM although the rules see no sign of fraud in it. */
    val scamAlone: Float = 0.97f,
    /** `pay_alone` of the pack: from this confidence on, of [money] and of [direction], a payment that only the model read stands in the sums. */
    val payAlone: Float = 0.95f,
    /** `unscam` of the pack: from this confidence on, of an honest [kind], a fraud warning of the rules goes away. Above 1 = never. */
    val unscam: Float = 2f,
    /** `pay_bare` of the pack: from this confidence on, an amount without a currency is good enough for the sums. Above 1 = never. */
    val payBare: Float = 2f,
    /** `scam_phone`: [scamAlone] for a sender that is a phone number. */
    val scamPhone: Float = scamAlone,
    /** `scam_new`: [scamAlone] for a company name that the lists do not know. */
    val scamNew: Float = scamAlone,
    /** `scam_known`: from this confidence on, also a message under the name of a known registered company is SCAM. Above 1 = never. */
    val scamKnown: Float = 2f,
    /** `pay_way`: [payAlone] for the [direction]; then [payAlone] is about [money] only. */
    val payWay: Float = payAlone,
    /** `pay_proof`: from this confidence on, of [money] and of [direction], the rules' own check of the sentence is not asked. Above 1 = never. */
    val payProof: Float = 2f,
    /** `pay_doubt`: a payment of the rules stands in the sums only when the model says DONE with this confidence. 0 = the rules need no word of the model. */
    val payDoubt: Float = 0f,
)

/**
 * One answer with its confidence, 0..1. The two marks compare it with the limits that were fitted for this label:
 * [alone]: take it when the rules have no answer or are not sure. [overRules]: take it also against another answer of the rules.
 */
data class ModelAnswer<out T>(val value: T, val confidence: Float, val alone: Boolean, val overRules: Boolean)

/** A piece of the message, `body.substring(start, end)`, with what it is. [alone] and [overRules] as in [ModelAnswer]. */
data class ModelValue(val role: ModelRole, val start: Int, val end: Int, val text: String, val confidence: Float, val alone: Boolean, val overRules: Boolean)

// The order of the three lists is the order of the model's numbers (part 4 of the contract). Never reorder.

/** What happens with the money. [DONE] = it has really moved. [OFFER] = an amount in an advertisement. [NONE] = no payment. */
enum class ModelMoney { DONE, FAILED, PENDING, REQUEST, UPCOMING, DUE, BALANCE, OFFER, NONE }

/** Seen from the owner of the phone. For money that did not move yet: the way it would go. */
enum class ModelDirection { IN, OUT, NONE }

enum class ModelRole {
    AMOUNT, BALANCE, LIMIT, MIN_DUE, FEE, OTHER_AMOUNT, ACCOUNT, PARTY, REF, CODE, DATE, TIME, OTHER_DATE, FROM, TO, PLACE,
    NUMBER, PNR, SEAT, TRACKING, COUPON, PHONE, LINK, PERSON,
}
