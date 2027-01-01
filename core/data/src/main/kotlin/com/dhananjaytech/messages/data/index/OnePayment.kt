package com.dhananjaytech.messages.data.index

import com.dhananjaytech.messages.data.db.ToldRow
import kotlin.math.abs

/*
 * One payment, told by two messages: the bank and the shop, or the bank and the UPI app. Both stay in the list, and the
 * sums count one of them. Direction, amount and currency must be the same.
 *
 * A bank against anybody else: the bank counts. The other one (a shop, a biller, nobody knows who) gives way to every
 * payment of a bank within [BANK_DAYS], before or after it.
 *
 * Two banks, or two others, write about one payment when
 *  - both name the same reference, or
 *  - two senders name the same account ending, or
 *  - two senders write within ten minutes and do not contradict each other.
 * Two different references are then always two payments, and so are two messages of one sender without a common reference.
 * What the user corrected by hand always counts.
 */

private const val MINUTE = 60_000L
/** The second message with the same reference can be late. Shorter than a day: a daily payment may repeat its reference. */
private const val SAME_REFERENCE = 12 * 60 * MINUTE
/** Without an end, two equal payments of one day would be one. */
private const val SAME_ACCOUNT = 60 * MINUTE
private const val TOGETHER = 10 * MINUTE
private const val BANK_DAYS = 3 * 24 * 60 * MINUTE

/** The number of a payment, however it is written. */
internal fun paymentNumber(reference: String?) = reference?.filter(Char::isLetterOrDigit)?.uppercase()?.trimStart('0')?.ifEmpty { null }
private val ToldRow.ref get() = paymentNumber(reference)
private val ToldRow.sender get() = brandName ?: chat

private class Teller(val row: ToldRow) { val ref = row.ref; val sender = row.sender; val ending = row.ending }

private enum class Link { REFERENCE, ACCOUNT, NEAR }

private fun sameEnding(a: String, b: String) = a.endsWith(b) || b.endsWith(a)

/** These two can never be one payment. */
private fun apart(a: Teller, b: Teller): Boolean {
    if (a.row.byHand && b.row.byHand) return true
    if (a.ref != null && a.ref == b.ref) return false
    return a.ref != null && b.ref != null || a.sender == b.sender || a.ending != null && b.ending != null && !sameEnding(a.ending, b.ending)
}

private fun link(a: Teller, b: Teller): Link? {
    val time = abs(a.row.at - b.row.at)
    return when {
        apart(a, b) -> null
        a.ref != null && a.ref == b.ref -> Link.REFERENCE
        a.ending != null && b.ending != null -> Link.ACCOUNT.takeIf { time <= SAME_ACCOUNT }
        else -> Link.NEAR.takeIf { time <= TOGETHER }
    }
}

/**
 * For each of these payments the one that counts for it, null = it counts itself. All [rows] have the same direction,
 * amount and currency. The answer depends only on the messages, not on the order in which they were read.
 */
internal fun onePayment(rows: List<ToldRow>): Map<Long, Long?> {
    val (banks, others) = rows.sortedWith(compareBy({ it.at }, { it.fingerprint })).map(::Teller).partition { it.row.byBank }
    val answer = HashMap<Long, Long?>()
    alike(banks, answer)
    val alone = others.filter { one ->
        // The surest, then the nearest, then the first.
        val bank = if (one.row.byHand) null else banks.filter { abs(it.row.paidAt - one.row.paidAt) <= BANK_DAYS }
            .minWithOrNull(compareBy({ link(one, it)?.ordinal ?: Link.entries.size }, { abs(it.row.paidAt - one.row.paidAt) }))
        if (bank != null) answer[one.row.row] = answer[bank.row.row] ?: bank.row.row
        bank == null
    }
    alike(alone, answer)
    return answer
}

/** Puts together what tells of one payment, among banks alone or among others alone. */
private fun alike(all: List<Teller>, answer: MutableMap<Long, Long?>) {
    class Pair(val link: Link, val time: Long, val a: Int, val b: Int)
    val pairs = ArrayList<Pair>()
    for (i in all.indices) for (j in i + 1 until all.size) {
        val time = all[j].row.at - all[i].row.at
        if (time > SAME_REFERENCE) break
        link(all[i], all[j])?.let { pairs += Pair(it, time, i, j) }
    }
    val groups = Array(all.size) { mutableListOf(all[it]) }
    // The surest first, then the nearest: with two equal payments each message finds its own.
    for (p in pairs.sortedWith(compareBy({ it.link }, { it.time }, { it.a }, { it.b }))) {
        val a = groups[p.a]
        val b = groups[p.b]
        if (a === b || a.any { one -> b.any { apart(one, it) } }) continue
        a += b
        for (i in groups.indices) if (groups[i] === b) groups[i] = a
    }
    // The one that the user corrected or that names its account counts, else the first.
    val best = compareBy<Teller>({ !it.row.byHand }, { it.row.account == null }, { it.ending == null }, { it.ref == null }, { it.row.at }, { it.row.fingerprint })
    for (group in groups.toSet()) { val head = group.minWith(best).row.row; for (one in group) answer[one.row.row] = head.takeIf { it != one.row.row } }
}
