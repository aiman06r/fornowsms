package com.dhananjaytech.messages.data.index

import com.dhananjaytech.messages.data.correctionOf
import com.dhananjaytech.messages.data.correctionText
import com.dhananjaytech.messages.data.db.AccountRow
import com.dhananjaytech.messages.data.db.CorrectionRow
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.MoneyDao
import com.dhananjaytech.messages.data.db.MoneyRow
import com.dhananjaytech.messages.data.db.SavedCorrectionRow
import com.dhananjaytech.messages.data.db.ToldRow
import com.dhananjaytech.messages.data.insightOf
import com.dhananjaytech.messages.intel.AccountHint
import com.dhananjaytech.messages.intel.AccountType
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.intel.SmsInsight
import com.dhananjaytech.messages.intel.isCardPayment
import com.dhananjaytech.messages.model.AccountKind
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.Correction
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

/** Includes indexing the newly restored messages before their own marks are applied. */
internal class RestoringMarks : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RestoringMarks>
}

/** Payments and accounts found in messages, with the user's corrections on top. Runs inside the index's transaction. */
class MoneyBook(private val dao: MoneyDao, private val clock: AppClock) {
    /** The user's corrections. It is the same object for as long as they stay the same, so a reader sees that they changed. */
    class Fixes(private val byMessage: Map<Long, Correction>, saved: List<Pair<SavedCorrectionRow, Correction>>) {
        private val byShop = saved.filter { ShopName.isShop(it.first.id) }.associateBy { it.first.id }
        private val bySender = saved.filterNot { ShopName.isShop(it.first.id) }.groupBy { it.first.senderKey }
        fun of(message: Long): Correction? = byMessage[message]
        /** The messages that make no reminder. */
        val ignored: Set<Long> = byMessage.filterValues { it.ignored }.keys
        /** A correction of a payment without a payee fits only payments without a payee, never the whole bank. */
        fun habit(chat: String, counterparty: String?): Correction? = ofSender(chat, counterparty)?.second
        private fun ofSender(chat: String, counterparty: String?) = bySender[chat]?.firstOrNull { (row, _) -> row.counterparty.equals(counterparty, ignoreCase = true) }

        /** The category of a shop counts at every bank. Before there were shops it was kept with the sender; the newer of the two wins. [names] = as the user calls the shop, and as the message does. */
        fun spend(chat: String, counterparty: String?, incoming: Boolean, vararg names: String?): String? {
            val shop = if (byShop.isEmpty() || Senders.isPrivate(chat)) null else names.firstNotNullOfOrNull { name -> ShopName.of(name)?.let { byShop[ShopName.id(it, incoming)] } }
            return listOfNotNull(shop, ofSender(chat, counterparty)?.takeIf { it.second.spendCategory != null }).maxByOrNull { it.first.at }?.second?.spendCategory
        }
    }

    /** Null = not read yet. Only a change of the index reads them, or old ones could come back after the user changed them. */
    @Volatile var known: Fixes? = null; private set

    suspend fun fixes(): Fixes = known ?: read().also { known = it }

    suspend fun read() = Fixes(
        dao.corrections().mapNotNull { row -> correctionOf(row.json)?.let { row.fingerprint to it } }.toMap(HashMap()), dao.saved().mapNotNull { row -> correctionOf(row.json)?.let { row to it } },
    )

    /** Also for what comes later about something that the user ignored. Leaves the accounts of this change as they are. */
    suspend fun ignore(messages: Collection<Long>) {
        if (messages.isEmpty()) return
        for (message in messages) {
            val old = dao.correction(message)
            val fix = (correctionOf(old?.json) ?: Correction()).copy(notMoney = true, ignored = true)
            val inherited = old == null && coroutineContext[RestoringMarks] != null
            dao.put(CorrectionRow(message, correctionText(fix, inherited), clock.now()))
        }
        known = null
    }

    /** Call after a correction was added or removed, and when a change failed. */
    fun forget() { known = null; before.clear(); accounts.clear(); earlier.clear() }

    suspend fun entryOf(row: MessageRow, insight: SmsInsight?): MoneyRow? = entryOf(row, insight, fixes())

    /** The one rule for the way of a payment. What was learned from one payment never turns another one round whose own text says the way. */
    fun incoming(fix: Correction?, habit: Correction?, read: Detail.Transaction?): Boolean =
        fix?.incoming ?: habit?.incoming?.takeIf { read?.directionSure != true } ?: read?.incoming ?: false

    /** What this message counts as after all corrections. Null = no payment. */
    fun entryOf(row: MessageRow, insight: SmsInsight?, fixes: Fixes): MoneyRow? {
        if (row.outgoing) return null
        val read = insight?.detail as? Detail.Transaction
        val fix = fixes.of(row.fingerprint)
        val habit = fixes.habit(row.chat, read?.counterparty)
        if (fix?.notMoney == true || (fix == null && habit?.notMoney == true)) return null
        val amount = fix?.amount ?: read?.amount ?: return null
        val at = fix?.at ?: read?.moment(row.at) ?: row.at
        val incoming = incoming(fix, habit, read)
        val name = fix?.counterparty ?: habit?.counterparty ?: read?.counterparty
        val learned = fixes.spend(row.chat, read?.counterparty, incoming, name, read?.counterparty)
        return MoneyRow(
            row = row.row,
            account = fix?.accountId?.value ?: habit?.accountId?.value ?: read?.let { accountId(row, it, insight.sender.sector) },
            amount = amount.minor, currency = amount.currency,
            incoming = incoming,
            counterparty = name,
            at = at,
            spend = fix?.spendCategory ?: learned ?: read?.spendCategory ?: "other",
            // Without a sure direction it is in the list, but in no sum, and it pays no bill.
            status = (if (read?.directionSure == false && fix?.incoming == null && habit?.incoming == null) UNSURE else "") + (read?.status ?: Detail.Transaction.Status.DONE).name,
            corrected = fix != null || habit != null || learned != null,
            ending = (fix?.accountId ?: habit?.accountId)?.value?.substringAfterLast(':', "")?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: read?.accountEnding,
            reference = read?.reference, byBank = read?.teller != Detail.Transaction.Teller.OTHER,
            byHand = fix != null && (fix.amount != null || fix.incoming != null || fix.at != null || fix.accountId != null),
        )
    }

    /** What the spending tabs sort by: the category of the payment, or what a message without a payment is about. The user's correction counts for both. */
    fun spendOf(row: MessageRow, insight: SmsInsight?, fixes: Fixes): String? =
        entryOf(row, insight, fixes)?.spend ?: if (row.outgoing) null else fixes.of(row.fingerprint)?.spendCategory ?: insight?.topic

    // ---- One payment, two messages: see `onePayment`

    /** An amount that went one way. */
    private data class Sum(val amount: Long, val currency: String, val incoming: Boolean)
    private val touched = HashSet<Sum>()
    private var all = false

    /** This entry is new, changed or goes away. Then [settle]. */
    fun touch(entry: MoneyRow?) {
        if (!all && entry != null && entry.status == Detail.Transaction.Status.DONE.name) touched += Sum(entry.amount, entry.currency, entry.incoming)
    }

    /** A change failed, so nobody knows what it had settled. */
    fun lost() { all = true; touched.clear() }

    /** Finds the messages about one payment again, for every sum that [touch] named. */
    suspend fun settle(replay: Boolean = false) {
        if (all || !replay && touched.size > MANY) return settleAll()
        if (touched.size > MANY) {
            for (amounts in touched.map { it.amount }.distinct().chunked(500)) settle(dao.told(amounts))
        } else for (sum in touched) dao.told(sum.amount, sum.currency, sum.incoming).let { store(it, onePayment(it)) }
        touched.clear()
    }

    suspend fun settleAll() {
        all = false
        touched.clear()
        settle(dao.told())
    }

    private suspend fun settle(entries: List<ToldRow>) {
        for (rows in entries.groupBy { Sum(it.amount, it.currency, it.incoming) }.values) store(rows, if (rows.size == 1) emptyMap() else onePayment(rows))
    }

    private suspend fun store(rows: List<ToldRow>, same: Map<Long, Long?>) { for (row in rows) if (row.same != same[row.row]) dao.setSame(row.row, same[row.row]) }

    private fun day(time: Long) = Instant.ofEpochMilli(time).atZone(ZoneId.of(clock.zone)).toLocalDate()

    /** "on 25-12-26" names no time, and the engine then says midnight. On the day the text came, its own time is nearer. */
    private fun Detail.Transaction.moment(arrived: Long): Long? {
        val written = at?.takeIf { abs(it - arrived) < 45 * DAY } ?: return null
        return if (dayOnly && day(written) == day(arrived)) arrived else written
    }

    /** Accounts of the change that is going on: as they are stored, and as they will be. Many messages are about one account. */
    private val before = HashMap<String, AccountRow?>()
    private val accounts = HashMap<String, AccountRow>()
    /** Accounts of which a bill or a payment came that is older than the newest bill: it can belong to the same statement. */
    private val earlier = HashSet<String>()

    private suspend fun stored(id: String): AccountRow? = accounts[id] ?: if (id in before) before[id] else dao.account(id).also { before[id] = it }

    /** Writes what [account] found. Call it before the change ends, and after its messages and payments are stored. */
    suspend fun close() {
        val changed = accounts.values.filter { it != before[it.id] }
        for (row in changed) dao.put(row)
        val asked = changed.mapTo(HashSet(earlier)) { it.id }
        if (asked.isNotEmpty()) for (group in AccountFacts.groups(dao.accountsNow())) {
            val paid = if (group.rows.any { it.id in asked }) paid(group.rows) else emptyMap()
            // A bank writes the number of a hidden account shorter or longer: that row is the same account, and as hidden.
            val hidden = group.rows.any { it.hidden }
            for (row in group.rows) row.copy(hidden = hidden, paidAt = if (row.id in paid) paid[row.id] else row.paidAt).let { if (it != row) dao.put(it) }
        }
        before.clear()
        accounts.clear()
        earlier.clear()
    }

    private data class Told(val account: String, val message: MessageRow, val insight: SmsInsight)

    /**
     * When the rows of one account were paid, for those that say so since the statement: the last payment, or null when all of
     * them are less than what is due. The messages come in any order, so this looks at all of them again. A payment without an
     * amount counts for everything.
     */
    private suspend fun paid(rows: List<AccountRow>): Map<String, Long?> {
        val bill = rows.filter { it.due != null && it.dueAt != null }.maxByOrNull { it.dueAt!! } ?: return emptyMap()
        val newest = bill.dueAt!!
        val paid = rows.filter { row -> row.paidAt.let { it != null && it >= newest } }.mapTo(HashSet()) { it.id }
        if (paid.isEmpty() && rows.none { it.id in earlier }) return emptyMap()
        val told = rows.flatMap { row -> dao.accountMessagesSince(row.id.substringBeforeLast(':'), row.ending.orEmpty(), newest - ROUND).mapNotNull { m -> insightOf(m.insight)?.takeIf { accountId(m, it) == row.id && m.fingerprint !in fixes().ignored }?.let { Told(row.id, m, it) } } }.sortedWith(compareBy({ it.message.at }, { it.message.row }))
        // A reminder in between does not begin a new sum when it is surely about the same statement: it names the same last day to pay, and that is still to come. Anything unclear is due.
        val asked = told.mapNotNull { (_, m, insight) -> (insight.detail as? Detail.Bill)?.takeIf { !it.paid && it.amount?.minor == bill.due && it.amount?.currency == bill.dueCurrency }?.let { m.at to it } }.filter { it.first <= newest }
        // A day without an hour is stored with one, and lasts until midnight.
        val last = asked.lastOrNull()?.second?.let { b -> b.dueAt?.takeIf { if (b.dueDayOnly) day(it) >= day(newest) else it >= newest } }
        val since = asked.firstOrNull { last != null && it.second.dueAt == last }?.first ?: newest
        class Part(val amount: Money, val at: Long, val reference: String?)
        val parts = ArrayList<Part>()
        for ((id, message, insight) in told) {
            if (message.at < since) continue
            val part = when (val d = insight.detail) {
                is Detail.Transaction -> entryOf(message, insight)?.takeIf { (it.account == null || rows.any { row -> row.id == it.account }) && d.paysCard(insight, message.body) }?.let { Part(Money(it.amount, it.currency), message.at, d.reference) }
                is Detail.Bill -> if (d.paid) Part(d.amount ?: return emptyMap(), message.at, null) else null
                else -> null
            } ?: continue
            if (message.at >= newest) paid += id
            // Told twice: a payment and its receipt, or two alerts. Two references are two payments.
            if (parts.none { it.amount == part.amount && (if (it.reference != null && part.reference != null) it.reference == part.reference else part.at - it.at < DAY) }) parts += part
        }
        val sum = parts.filter { it.amount.currency == bill.dueCurrency }.sumOf { it.amount.minor }
        // Many pay without the paise.
        val done = parts.maxOfOrNull { it.at }?.takeIf { sum > bill.due!! - 100 }
        return paid.associateWith { done }
    }

    /** What this message says was paid towards the credit card with these digits. The user can have named another card. */
    suspend fun paidOnCard(message: MessageRow, chat: String, ending: String): MoneyRow? {
        val insight = insightOf(message.insight) ?: return null
        val payment = insight.detail as? Detail.Transaction ?: return null
        if (!payment.paysCard(insight, message.body) || message.fingerprint in fixes().ignored) return null
        return entryOf(message, insight)?.takeIf { it.ending == ending && if (it.account == null) message.chat == chat else it.account == "$chat:$ending" }
    }

    /** Money towards the card itself; the engine counts it as money that went out. What a shop gives back lowers the next statement and pays nothing. */
    private fun Detail.Transaction.paysCard(insight: SmsInsight, body: String) = status == Detail.Transaction.Status.DONE && directionSure &&
        insight.account?.takeIf { it.isFor(accountEnding) }?.type == AccountType.CREDIT_CARD &&
        if (incoming) GIVEN_BACK.none { it.equals(spendCategory, ignoreCase = true) } else counterparty == null && isCardPayment(body)

    private fun accountId(row: MessageRow, insight: SmsInsight): String? {
        val hint = insight.account
        return when (val d = insight.detail) {
            is Detail.Transaction -> accountId(row, d, insight.sender.sector)
            is Detail.Bill -> d.accountEnding?.takeIf { d.minimumDue != null || hint.isFor(it) && (hint?.type == AccountType.CREDIT_CARD || hint?.type == AccountType.LOAN) }?.let { "${row.chat}:$it" }
            is Detail.Balance -> known(row, d.accountEnding, insight.sender.sector)
            else -> if (hint?.closed == true) known(row, hint.ending, insight.sender.sector) else null
        }
    }

    /** The account that a payment, a bill or a balance tells something about. The entry itself is stored by the caller. Then [close]. */
    suspend fun account(row: MessageRow, entry: MoneyRow?, insight: SmsInsight?) {
        if (row.outgoing || insight == null || row.fingerprint in fixes().ignored) return
        val id = accountId(row, insight) ?: return
        when (val d = insight.detail) {
            is Detail.Transaction -> if (entry != null) {
                // The user named another account: what this one has paid is counted again.
                if (entry.account != null && entry.account != id) earlier += id
                account(id, row, d, insight)
            }
            is Detail.Bill -> bill(id, row, d, insight)
            is Detail.Balance -> accounts[id] = seen(id, row, insight, d.accountEnding).balanced(d.balance, row.at)
            else -> accounts[id] = seen(id, row, insight, insight.account!!.ending)
        }
    }

    /** After [close], replay just the affected accounts as in a full rebuild. An empty named account waits for its next message. */
    suspend fun recount(changed: List<MessageRow>) {
        val ids = changed.mapNotNull { row -> insightOf(row.insight)?.let { accountId(row, it) } }.distinct()
        for (id in ids) {
            val old = dao.account(id) ?: continue
            dao.clearFacts(id)
            val chat = id.substringBeforeLast(':')
            var at = Long.MAX_VALUE
            var row = Long.MAX_VALUE
            while (true) {
                val page = dao.accountMessages(chat, old.ending.orEmpty(), at, row)
                for (message in page) {
                    val insight = insightOf(message.insight) ?: continue
                    if (accountId(message, insight) == id) account(message, entryOf(message, insight), insight)
                }
                if (page.size < 500) break
                at = page.last().at
                row = page.last().row
            }
            close()
        }
    }

    private fun AccountHint?.isFor(ending: String?) = this != null && this.ending == ending

    private fun known(row: MessageRow, ending: String?, sector: String?): String? =
        if (ending == null || row.brandName == null || sector != null && sector !in KEEPS_MONEY || Senders.isOneChat(row.chat)) null else "${row.chat}:$ending"

    /** The row of this account with what every message about it tells: when it was, which sort it is, and that it is closed. */
    private suspend fun seen(id: String, row: MessageRow, insight: SmsInsight, ending: String?, kind: AccountKind? = AccountFacts.kindOf(insight.account.takeIf { it.isFor(ending) }, null, false)): AccountRow {
        val old = stored(id)?.takeIf { it.brand.isNotEmpty() } ?: named(id, AccountRow(id, insight.sender.brand!!, AccountKind.OTHER.name, ending, sim = row.sim))
        val closed = insight.account?.let { it.closed && it.isFor(ending) } == true
        return old.copy(
            kind = if (kind == null) old.kind else AccountFacts.surer(old.kind, kind.name),
            lastAt = maxOf(old.lastAt ?: 0, row.at), closedAt = if (closed) maxOf(old.closedAt ?: 0, row.at) else old.closedAt,
        )
    }

    private fun AccountRow.balanced(balance: Money?, at: Long) =
        if (balance == null || at < (balanceAt ?: 0)) this else copy(balance = balance.minor, balanceCurrency = balance.currency, balanceAt = at)

    /**
     * A shop also writes "paid with your card XX1234". That is not the shop's account, so only a bank, a card company or a
     * wallet gives one, and never a sender that is itself the receiver of the money.
     */
    private fun accountId(row: MessageRow, d: Detail.Transaction, sector: String?): String? {
        if (Senders.isOneChat(row.chat)) return null
        val brand = row.brandName ?: return null
        if (sector != null && sector !in KEEPS_MONEY) return null
        if (d.counterparty.equals(brand, ignoreCase = true)) return null
        return when {
            d.accountEnding != null -> "${row.chat}:${d.accountEnding}"
            // A bank also writes "added to your wallet"; that is the wallet of another company.
            sector == "wallet" && d.instrument.equals("Wallet", ignoreCase = true) -> row.chat + WALLET
            else -> null
        }
    }

    private suspend fun account(id: String, row: MessageRow, d: Detail.Transaction, insight: SmsInsight) {
        val hint = insight.account.takeIf { it.isFor(d.accountEnding) }
        val now = seen(id, row, insight, d.accountEnding, AccountFacts.kindOf(hint, d.instrument, d.incoming && d.spendCategory.equals("salary", ignoreCase = true)))
        val done = d.status == Detail.Transaction.Status.DONE && d.directionSure
        val pays = d.paysCard(insight, row.body)
        if (pays) now.hasEarlier(row.at)
        val left = hint?.available?.takeIf { row.at >= (now.availableAt ?: 0) }
        accounts[id] = now.balanced(d.balance, row.at).copy(
            paidOut = now.paidOut || done && !d.incoming,
            paidAt = if (pays) maxOf(now.paidAt ?: 0, row.at) else now.paidAt,
            available = left?.minor ?: now.available, availableCurrency = left?.currency ?: now.availableCurrency, availableAt = if (left != null) row.at else now.availableAt,
        )
    }

    private suspend fun bill(id: String, row: MessageRow, d: Detail.Bill, insight: SmsInsight) {
        if (insight.sender.brand == null) return
        val loan = insight.account?.type == AccountType.LOAN
        val now = seen(id, row, insight, d.accountEnding, if (loan) AccountKind.LOAN else AccountKind.CREDIT_CARD)
        now.hasEarlier(row.at)
        accounts[id] = when {
            d.paid -> now.copy(paidAt = maxOf(now.paidAt ?: 0, row.at))
            d.amount != null && row.at >= (now.dueAt ?: 0) -> now.copy(due = d.amount!!.minor, dueCurrency = d.amount!!.currency, dueAt = row.at)
            else -> now
        }
    }

    private fun AccountRow.hasEarlier(at: Long) { if (dueAt != null && at < dueAt && at >= dueAt - ROUND) earlier += id }

    /** A restored name can be here before the first message of its account; that row has no brand yet. */
    private suspend fun named(id: String, fresh: AccountRow) = stored(id)?.let { fresh.copy(userName = it.userName, hidden = it.hidden, userKind = it.userKind) } ?: fresh

    companion object {
        /** In the column `status`, before the engine's own name: "UNSURE DONE". */
        const val UNSURE = "UNSURE "
        const val WALLET = ":wallet"
        private const val DAY = 86_400_000L
        /** Between the statement of a card and its last reminder. */
        private const val ROUND = 45 * DAY
        private val GIVEN_BACK = setOf("Refund", "Cashback")
        /** With more sums than this, one look at all payments is less work. */
        private const val MANY = 200
        private val KEEPS_MONEY = setOf("bank", "card", "wallet")
    }
}
