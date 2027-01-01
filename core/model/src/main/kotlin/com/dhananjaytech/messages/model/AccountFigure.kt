package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.intel.Money
import java.time.LocalDate

/** What [Figure.amount] is. [LATE]: to pay, and the day has passed. */
enum class About { BALANCE, DUE, LATE, PAID, AVAILABLE }

/** [at]: the day of the balance, the last day to pay, or the day of the payment. */
data class Figure(val amount: Money, val about: About, val at: Long?)

/**
 * The one figure of an account. A card shows what is to pay; after a payment, or when the statement is too old to say
 * anything about today, what it may still spend. [dueAt] and [paid] come from the reminder of its bill.
 */
fun MoneyAccount.figure(dueAt: Long?, paid: Boolean, today: LocalDate, date: (Long) -> LocalDate): Figure? {
    val held = balance?.let { Figure(it, About.BALANCE, asOf) }
    if (kind != AccountKind.CREDIT_CARD && kind != AccountKind.LOAN) return held
    val owed = due?.takeIf { it.minor > 0 }
    val stated = asOf
    val done = paid || paidAt != null && stated != null && paidAt >= stated
    val fresh = stated == null || date(stated) >= today.minusDays(STATEMENT_DAYS)
    val left = available?.let { Figure(it, About.AVAILABLE, availableAt) }
    return when {
        owed != null && !done && fresh -> Figure(owed, if (kind == AccountKind.CREDIT_CARD && dueAt != null && date(dueAt) < today) About.LATE else About.DUE, dueAt)
        left != null -> left
        owed != null && done && fresh -> Figure(owed, About.PAID, paidAt)
        kind == AccountKind.LOAN -> held
        else -> null
    }
}

/** A card has a new statement each month. */
private const val STATEMENT_DAYS = 45L
