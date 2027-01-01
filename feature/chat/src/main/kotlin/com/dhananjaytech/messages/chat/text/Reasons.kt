package com.dhananjaytech.messages.chat.text

import androidx.annotation.StringRes
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.intel.ScamReason
import com.dhananjaytech.messages.intel.SenderSuffix
import com.dhananjaytech.messages.intel.Why
import com.dhananjaytech.messages.intel.WhyCode
import com.dhananjaytech.messages.model.Conversation

/** The sentence for a reason of the reading engine or of the user. */
@StringRes
internal fun WhyCode.sentence(): Int = when (this) {
    WhyCode.MOVED -> R.string.chat_why_moved
    WhyCode.RULE -> R.string.chat_why_rule
    WhyCode.CORRECTION -> R.string.chat_why_correction
    WhyCode.BLOCKED -> R.string.chat_why_blocked
    WhyCode.ALLOWED -> R.string.chat_why_allowed
    WhyCode.NOT_SURE, WhyCode.WARNING_SIGNS -> R.string.chat_why_not_sure
    WhyCode.KNOWN_PERSON, WhyCode.SAVED_CONTACT -> R.string.chat_why_contact
    WhyCode.GROUP_OF_CONTACTS -> R.string.chat_why_group
    WhyCode.PHONE_NUMBER -> R.string.chat_why_phone
    WhyCode.OTP_CODE -> R.string.chat_why_otp
    WhyCode.DELIVERY_CODE -> R.string.chat_why_delivery_code
    WhyCode.RIDE_CODE -> R.string.chat_why_ride_code
    WhyCode.VISIT_CODE -> R.string.chat_why_visit_code
    WhyCode.MONEY_DONE -> R.string.chat_why_money
    WhyCode.MONEY_FAILED -> R.string.chat_why_money_failed
    WhyCode.MONEY_PENDING -> R.string.chat_why_money_pending
    WhyCode.MONEY_UPCOMING -> R.string.chat_why_money_upcoming
    WhyCode.BILL_DUE -> R.string.chat_why_bill_due
    WhyCode.BILL_PAID -> R.string.chat_why_bill_paid
    WhyCode.TICKET -> R.string.chat_why_ticket
    WhyCode.APPOINTMENT -> R.string.chat_why_appointment
    WhyCode.PARCEL -> R.string.chat_why_parcel
    WhyCode.PROMOTIONAL_SENDER -> R.string.chat_why_promo
    WhyCode.OFFER_WORDS -> R.string.chat_why_offer
    WhyCode.OFFER_FROM_NUMBER -> R.string.chat_why_offer_number
    WhyCode.SALES_MESSAGE -> R.string.chat_why_sales
    WhyCode.SPAM_TOPIC -> R.string.chat_why_spam
    WhyCode.SCAM_PERSONAL_NUMBER -> R.string.chat_scam_personal_number
    WhyCode.SCAM_LINK -> R.string.chat_scam_link
    WhyCode.SCAM_SHORT_LINK -> R.string.chat_scam_short_link
    WhyCode.SCAM_THREAT -> R.string.chat_scam_threat
    WhyCode.SCAM_ASKS_SECRET -> R.string.chat_scam_secret
    WhyCode.SCAM_BAIT -> R.string.chat_scam_prize
    WhyCode.SCAM_APP -> R.string.chat_scam_app
    WhyCode.SCAM_LOOKALIKE -> R.string.chat_scam_lookalike
    WhyCode.SCAM_HIDDEN_LETTERS -> R.string.chat_scam_hidden
    WhyCode.SCAM_LOOKS_LIKE -> R.string.chat_scam_looks_like
    WhyCode.GOVERNMENT_SENDER -> R.string.chat_why_government
    WhyCode.SCHOOL -> R.string.chat_why_school
    WhyCode.SERVICE_SENDER, WhyCode.SERVICE_WORDS -> R.string.chat_why_service
    WhyCode.COMPANY_SENDER -> R.string.chat_why_company
    WhyCode.MODEL_VOTE -> R.string.chat_why_model
    WhyCode.UNSURE -> DesignR.string.common_not_sure
    WhyCode.EMPTY -> R.string.chat_why_empty
    WhyCode.ENGINE_ERROR -> R.string.chat_why_unread
}

/** The words of the message, or the sender's name, behind a reason. A rule's id is not for the user. */
internal val Why.words: String? get() = evidence?.takeIf { it.isNotBlank() && code != WhyCode.RULE && code != WhyCode.CORRECTION }

/** The user has said that this sender is fine, so the app stops warning about it. */
internal val Conversation.trusted: Boolean get() = why.any { it.code == WhyCode.ALLOWED }

@StringRes
internal fun ScamReason.words(): Int = when (this) {
    ScamReason.PERSONAL_NUMBER_AS_COMPANY -> R.string.chat_scam_personal_number
    ScamReason.LINK_NOT_FROM_SENDER -> R.string.chat_scam_link
    ScamReason.SHORTENED_LINK -> R.string.chat_scam_short_link
    ScamReason.URGENT_THREAT -> R.string.chat_scam_threat
    ScamReason.ASKS_FOR_SECRET -> R.string.chat_scam_secret
    ScamReason.PRIZE_OR_REFUND_BAIT -> R.string.chat_scam_prize
    ScamReason.APP_INSTALL -> R.string.chat_scam_app
    ScamReason.LOOKALIKE_SENDER -> R.string.chat_scam_lookalike
    ScamReason.HIDDEN_CHARACTERS -> R.string.chat_scam_hidden
    ScamReason.LOOKS_LIKE_FRAUD -> R.string.chat_scam_looks_like
}

@StringRes
internal fun SenderSuffix.words(): Int? = when (this) {
    SenderSuffix.PROMOTIONAL -> R.string.chat_sender_promotional
    SenderSuffix.SERVICE -> R.string.chat_sender_service
    SenderSuffix.TRANSACTIONAL -> R.string.chat_sender_transactional
    SenderSuffix.GOVERNMENT -> R.string.chat_sender_government
    SenderSuffix.NONE -> null
}
