package com.dhananjaytech.messages.data.index

import com.dhananjaytech.messages.data.db.AccountRow
import com.dhananjaytech.messages.intel.AccountHint
import com.dhananjaytech.messages.intel.AccountType
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.AccountKind

/** What the messages say about accounts, and which rows are one account. No database in here. */
internal object AccountFacts {
    /** Null: the message does not say it. */
    fun kindOf(hint: AccountHint?, instrument: String?, salary: Boolean): AccountKind? = when (hint?.type) {
        AccountType.CREDIT_CARD, AccountType.CARD -> AccountKind.CREDIT_CARD
        AccountType.DEBIT_CARD -> AccountKind.DEBIT_CARD
        AccountType.LOAN -> AccountKind.LOAN
        AccountType.WALLET -> AccountKind.WALLET
        AccountType.CURRENT -> AccountKind.CURRENT
        AccountType.SALARY -> AccountKind.SALARY
        AccountType.SAVINGS -> if (salary) AccountKind.SALARY else AccountKind.SAVINGS
        AccountType.ACCOUNT -> if (salary) AccountKind.SALARY else null
        null -> when {
            instrument.equals("Credit card", ignoreCase = true) -> AccountKind.CREDIT_CARD
            instrument.equals("Debit card", ignoreCase = true) -> AccountKind.DEBIT_CARD
            instrument.equals("Wallet", ignoreCase = true) -> AccountKind.WALLET
            salary -> AccountKind.SALARY
            else -> null
        }
    }

    /** Messages are read in any order, so the answer must not depend on it: the kind that is said most exactly stays. */
    fun surer(a: String, b: String): String = if (rank(b) > rank(a)) b else a

    private fun rank(kind: String) = ORDER.indexOf(kind)
    private val ORDER = listOf(AccountKind.OTHER, AccountKind.SAVINGS, AccountKind.WALLET, AccountKind.SALARY, AccountKind.CURRENT, AccountKind.LOAN, AccountKind.DEBIT_CARD, AccountKind.CREDIT_CARD).map { it.name }

    /** [main] gives the id and the digits; it is the first of [rows]. */
    class Group(val main: AccountRow, val rows: List<AccountRow>)

    /**
     * A bank writes "XX391" in one message and "XX4391" in the next. And a bank whose app paid into an account of another
     * bank calls that one "your A/c XX2720" too: it never states a balance there and no money leaves it.
     */
    fun groups(all: List<AccountRow>): List<Group> {
        val into = HashMap<String, String>()
        val byId = all.associateBy { it.id }
        fun top(id: String): String = into[id]?.let(::top) ?: id
        for ((_, rows) in all.filter { it.ending != null }.groupBy { it.id.substringBeforeLast(':') }) {
            for (row in rows.sortedByDescending { it.ending!!.length }) {
                val longer = rows.filter { it.ending!!.length > row.ending!!.length && it.ending.endsWith(row.ending) && fits(it, row) }
                longer.map { top(it.id) }.distinct().singleOrNull()?.let { into[row.id] = it }
            }
        }
        val own = all.groupBy { top(it.id) }
        for (row in all) {
            if (row.ending == null || row.ending.length < 4 || row.id in into || own.getValue(row.id).any { stated(it) || it.kind != AccountKind.OTHER.name }) continue
            val chat = row.id.substringBeforeLast(':')
            all.filter { it.ending == row.ending && it.id.substringBeforeLast(':') != chat }.map { top(it.id) }.distinct()
                .filter { id -> own[id].orEmpty().any(::stated) }.singleOrNull()?.let { into[row.id] = it }
        }
        return all.groupBy { top(it.id) }.map { (id, rows) -> byId.getValue(id).let { main -> Group(main, listOf(main) + (rows - main)) } }
    }

    private fun stated(r: AccountRow) = r.balance != null || r.paidOut || r.due != null

    private fun fits(a: AccountRow, b: AccountRow) = isCard(a) == isCard(b) || a.kind == AccountKind.OTHER.name || b.kind == AccountKind.OTHER.name
    private fun isCard(r: AccountRow) = r.kind == AccountKind.CREDIT_CARD.name || r.kind == AccountKind.DEBIT_CARD.name

    /** Banks write the last news of a closed account on the same day or a little later. A payment after that shows that it is open. */
    fun isClosed(rows: List<AccountRow>): Boolean {
        val closed = rows.mapNotNull { it.closedAt }.maxOrNull() ?: return false
        return rows.none { (it.lastAt ?: 0) > closed + LATE }
    }

    private const val LATE = 7 * 86_400_000L
}
