package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.SmsInsight

/**
 * What the lock on Money covers: payments, bills and balances. One rule for the lists, the chat, the search, the
 * notifications and the reminders. What an order costs is not a payment and stays visible. The database says the same in
 * SQL (`Queries.kt` in :core:data); a test there compares both.
 */
val SmsInsight.isMoney: Boolean
    get() = kind == MessageKind.TRANSACTION || kind == MessageKind.BILL || detail.let { it is Detail.Transaction || it is Detail.Bill || it is Detail.Balance }
