package com.dhananjaytech.messages.intel

/*
 * The contract between the reading engine and the rest of the app. Pure Kotlin, no Android types,
 * so other apps can use the same module.
 */

/** Everything the engine may look at. No contact names: only whether the sender is a saved contact. */
data class SmsInput(
    val sender: String,
    val body: String,
    val receivedAt: Long,
    val isSavedContact: Boolean = false,
    /** ISO country of the SIM, for dates and currency. */
    val region: String = "IN",
    /** IANA time zone used to resolve "today", "tomorrow" and dates without a year. */
    val zone: String = "Asia/Kolkata",
)

enum class MessageKind { PERSONAL, TRANSACTION, OTP, BILL, TRAVEL, ORDER, APPOINTMENT, OFFER, SERVICE, SPAM, SCAM }

/** Indian header ending, required by TRAI. */
enum class SenderSuffix { PROMOTIONAL, SERVICE, TRANSACTIONAL, GOVERNMENT, NONE }

data class SenderInfo(
    val raw: String,
    /** Same for every header of one company: VM-HDFCBK-T and AD-HDFCBK-S give one key. */
    val groupKey: String,
    /** "HDFC Bank" only when the header is in our directory. Never taken from the message text. */
    val brand: String?,
    val suffix: SenderSuffix,
    val isPhoneNumber: Boolean,
    /** What the company is, from our directory: "bank", "card", "wallet", "shop", "food", "rail" and so on (the list is in brands.txt). Null when the header is not in it. */
    val sector: String? = null,
    /**
     * What to show as the title when nobody named this sender: the brand, else the sender id without the route letters and
     * the ending ("AK-SCHOOL-S" is "School"). It is only the id in a clean form, no proof of who wrote. Null for a number.
     */
    val name: String? = brand,
)

data class Money(val minor: Long, val currency: String = "INR")

sealed interface Detail {
    data class Otp(val code: String, val purpose: String?, val amount: Money?, val expiresAt: Long?) : Detail
    data class Transaction(
        val amount: Money, val incoming: Boolean, val counterparty: String?, val accountEnding: String?,
        val instrument: String?, val balance: Money?, val at: Long?, val spendCategory: String, val reference: String?,
        val status: Status = Status.DONE,
        /** The message gives a day but no time: [at] is then 00:00 on that day. */
        val dayOnly: Boolean = false,
        /** False when the message does not say clearly if money came in or went out. [incoming] is then only a guess: show no plus or minus, and leave it out of sums. */
        val directionSure: Boolean = true,
        /** Who tells about the payment. The bank and the shop write about the same one: count [Teller.OTHER] only when no [Teller.BANK] payment is near it with the same amount and direction. */
        val teller: Teller = Teller.BANK,
    ) : Detail {
        enum class Status { DONE, FAILED, PENDING, UPCOMING }
        /** [BANK]: a known bank, card company, wallet or UPI app: who holds the user's money. [OTHER]: a shop, a biller, a school, a lender, a broker, a person, and every sender that is not in `brands.txt`. */
        enum class Teller { BANK, OTHER }
    }
    data class Bill(
        val biller: String?, val amount: Money?, val minimumDue: Money?, val dueAt: Long?, val accountEnding: String?,
        val spendCategory: String, val paid: Boolean = false,
        /** The message gives a day but no time: [dueAt] is then 09:00 on that day. */
        val dueDayOnly: Boolean = true,
    ) : Detail
    data class Trip(
        val mode: Mode, val number: String?, val name: String?, val from: String?, val to: String?,
        val departsAt: Long?, val arrivesAt: Long?, val seats: List<String>, val reference: String?, val status: String?,
        /** The message gives a day but no time: [departsAt] is then 00:00 on that day. */
        val dayOnly: Boolean = false,
    ) : Detail { enum class Mode { TRAIN, FLIGHT, BUS, CAB, METRO, SHIP } }
    /** Films, restaurants, concerts, doctors, service visits. */
    data class Event(
        val title: String?, val place: String?, val at: Long?, val seats: List<String>, val reference: String?,
        /** The message gives a day but no time: [at] is then 09:00 on that day. */
        val dayOnly: Boolean = false,
        /** The message gives a time but no day ("confirmed at 5:30 PM"): the day of [at] is a guess, the next time the clock shows it. */
        val dayGuessed: Boolean = false,
        /** What it is. Null only for a detail that was stored before version 8 or made without the engine. */
        val type: Type? = null,
        /** The message says that it does not take place. It makes no reminder and ends the one that is there. */
        val cancelled: Boolean = false,
        /** The day that a moved visit was on before, when the message names it. */
        val movedFrom: Long? = null,
        /** The message names only that day. False: [movedFrom] is also the old time. */
        val movedFromDayOnly: Boolean = true,
    ) : Detail {
        /** [SHOW]: a concert, a play, a match. [SERVICE]: a technician, a car service, a salon. [MEETING]: also an interview and a webinar. [OTHER]: an office, an exam, or the message does not say it. */
        enum class Type { FILM, SHOW, TABLE, DOCTOR, SERVICE, MEETING, OTHER }
    }
    data class Parcel(
        val item: String?, val courier: String?, val trackingId: String?, val stage: Stage, val expectedAt: Long?, val deliveryCode: String?,
        /** The message gives a day but no time: [expectedAt] is then 23:59 on that day. */
        val dayOnly: Boolean = false,
        /** The shop's number of the order. [trackingId] is only the number of the courier. */
        val orderId: String? = null,
        /** What the order costs, or the cash to pay at the door. Never a payment: it stays out of every sum. */
        val amount: Money? = null,
    ) : Detail { enum class Stage { ORDERED, SHIPPED, OUT_FOR_DELIVERY, DELIVERED, DELAYED, RETURNED } }
    data class Offer(
        val title: String?, val coupon: String?, val expiresAt: Long?,
        /** The message gives a day but no time: [expiresAt] is then 23:59 on that day. */
        val dayOnly: Boolean = false,
    ) : Detail
    /** A message that only tells how much money is there. Never a payment: it stays out of every sum. [at]: the time that the message names, or null. */
    data class Balance(val balance: Money, val accountEnding: String?, val at: Long? = null) : Detail
}

enum class ScamReason { PERSONAL_NUMBER_AS_COMPANY, LINK_NOT_FROM_SENDER, SHORTENED_LINK, URGENT_THREAT, ASKS_FOR_SECRET, PRIZE_OR_REFUND_BAIT, APP_INSTALL, LOOKALIKE_SENDER, HIDDEN_CHARACTERS,
    /** No single sign, but the model is sure that it is fraud. The text for the user: "This looks like fraud". */
    LOOKS_LIKE_FRAUD,
}

/** Why a message is where it is. The UI turns the code into words in the user's language. */
data class Why(
    val code: WhyCode,
    /** The exact piece of the message, or the sender's header. Never a sentence for the user. */
    val evidence: String? = null,
)

/** The full list. Stored by name: add new codes, never rename one. */
enum class WhyCode {
    // The user or the app decided.
    /** The user moved this message or chat here. */
    MOVED,
    /** A sorting rule of the user (evidence: rule id). */
    RULE,
    /** "Always put this sender here" (evidence: rule id). */
    CORRECTION,
    /** On the block list (evidence: the blocked number, sender or word). */
    BLOCKED,
    /** On the allow list. */
    ALLOWED,
    /** Looks like spam, but not surely enough to hide it. */
    NOT_SURE,
    /** A saved contact, or a person the user wrote to. */
    KNOWN_PERSON,

    // The engine: people.
    /** The sender is a saved contact. */
    SAVED_CONTACT,
    /** A group with saved contacts. */
    GROUP_OF_CONTACTS,
    /** A phone number, and the text reads like a person (evidence: the number). */
    PHONE_NUMBER,

    // The engine: codes.
    /** A one-time code (evidence: the code). */
    OTP_CODE,
    /** A code for the delivery person (evidence: the code). */
    DELIVERY_CODE,
    /** A code to start a ride (evidence: the code). */
    RIDE_CODE,
    /** A code for a service visit (evidence: the code). */
    VISIT_CODE,

    // The engine: money.
    /** Money came in or went out (evidence: the amount). */
    MONEY_DONE,
    /** A payment that failed (evidence: the amount). */
    MONEY_FAILED,
    /** A payment or refund that is not finished (evidence: the amount). */
    MONEY_PENDING,
    /** A payment that will be taken later (evidence: the amount). */
    MONEY_UPCOMING,
    /** A bill to pay (evidence: the word that says so). */
    BILL_DUE,
    /** A bill that is paid (evidence: the word that says so). */
    BILL_PAID,

    // The engine: plans and parcels.
    /** A ticket, trip or cab (evidence: PNR, train or flight number, or cab plate). */
    TICKET,
    /** A film, table, doctor, show or service visit (evidence: the booking number or the title). */
    APPOINTMENT,
    /** An order or a parcel (evidence: the order or tracking number). */
    PARCEL,

    // The engine: offers and unwanted messages.
    /** A sender registered for advertising, ending -P (evidence: the header). */
    PROMOTIONAL_SENDER,
    /** Words of an offer (evidence: the words). */
    OFFER_WORDS,
    /** An offer from an ordinary phone number (evidence: the words). */
    OFFER_FROM_NUMBER,
    /** A stranger who sells something (evidence: the words). */
    SALES_MESSAGE,
    /** Betting, loans, jobs, share tips and similar (evidence: the words). */
    SPAM_TOPIC,
    /** Some signs of fraud, but not enough to call it fraud. */
    WARNING_SIGNS,

    // The engine: signs of fraud, one for each ScamReason (evidence: the words marked red).
    SCAM_PERSONAL_NUMBER, SCAM_LINK, SCAM_SHORT_LINK, SCAM_THREAT, SCAM_ASKS_SECRET, SCAM_BAIT, SCAM_APP, SCAM_LOOKALIKE, SCAM_HIDDEN_LETTERS,
    /** [ScamReason.LOOKS_LIKE_FRAUD]: the model is sure, and no single sign can be shown (no evidence). */
    SCAM_LOOKS_LIKE,

    // The engine: service messages.
    /** A sender registered as government, ending -G (evidence: the header). */
    GOVERNMENT_SENDER,
    /** School or college words (evidence: the words). */
    SCHOOL,
    /** A sender registered for service messages, ending -S or -T (evidence: the header). */
    SERVICE_SENDER,
    /** A company in our directory (evidence: the header). */
    COMPANY_SENDER,
    /** Words of a service notice (evidence: the words). */
    SERVICE_WORDS,

    // The engine was not sure.
    /** The small model decided or filled something in. */
    MODEL_VOTE,
    /** Nothing clear was found. */
    UNSURE,
    /** The message has no text. */
    EMPTY,
    /** A rule had a fault, so the message was not read. */
    ENGINE_ERROR,
}

/** A reminder the chat can offer: "Reach by 1" gives 12:15 PM. */
data class ReminderHint(val at: Long, val spanStart: Int, val spanEnd: Int)

data class SmsInsight(
    val kind: MessageKind,
    /** 0..1. Below 0.6 the UI says "Not sure" and keeps the message in the inbox. */
    val confidence: Float,
    val sender: SenderInfo,
    val detail: Detail?,
    val scamReasons: List<ScamReason>,
    /** Character ranges in the body that the scam screen marks red. */
    val scamSpans: List<IntRange>,
    val links: List<String>,
    val reminderHint: ReminderHint?,
    val quickReplies: List<String>,
    val why: List<Why>,
    val engineVersion: Int,
    /** What a bank, card company or wallet says about the user's own account or card in this message. */
    val account: AccountHint? = null,
    /** What a message is about that is no payment, in the names of `Detail.Transaction.spendCategory`: "Health" for an appointment at a hospital. Null when no rule says it. */
    val topic: String? = null,
)

/** [CARD] and [ACCOUNT]: the message does not say which sort of card or bank account it is. */
enum class AccountType { ACCOUNT, SAVINGS, CURRENT, SALARY, CREDIT_CARD, DEBIT_CARD, CARD, LOAN, WALLET }

data class AccountHint(
    /** The last digits, as in `accountEnding` of the detail. */
    val ending: String,
    /** From the words just before the digits: "Savings A/c XX2720". Null when none stands there. */
    val type: AccountType? = null,
    /** The message says that the account is closed now. */
    val closed: Boolean = false,
    /** What a credit card may still spend. */
    val available: Money? = null,
)

interface SmsIntel {
    /** The rules alone. */
    fun analyze(input: SmsInput): SmsInsight

    /**
     * Puts [rules], the answer of [analyze] for the same [input], and the [model]'s reading together. It runs no model, is
     * about as fast as the rules and never throws. The same object as [rules] comes back when nothing changed, so `===` tells it.
     */
    fun join(input: SmsInput, rules: SmsInsight, model: ModelReading?): SmsInsight = rules
}
