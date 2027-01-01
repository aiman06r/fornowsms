package com.dhananjaytech.messages.data.repo

import androidx.paging.Pager
import androidx.paging.PagingData
import androidx.paging.map
import com.dhananjaytech.messages.data.MessageIds
import com.dhananjaytech.messages.data.CorrectionJson
import com.dhananjaytech.messages.data.correctionOf
import com.dhananjaytech.messages.data.correctionText
import com.dhananjaytech.messages.data.decodeOrNull
import com.dhananjaytech.messages.data.db.AccountRow
import com.dhananjaytech.messages.data.db.CorrectionRow
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.MoneyWithMessage
import com.dhananjaytech.messages.data.db.NotPaid
import com.dhananjaytech.messages.data.db.SavedCorrectionRow
import com.dhananjaytech.messages.data.db.SimKey
import com.dhananjaytech.messages.data.db.SumRow
import com.dhananjaytech.messages.data.index.AccountFacts
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.data.index.MoneyBook
import com.dhananjaytech.messages.data.index.Senders
import com.dhananjaytech.messages.data.index.ShopName
import com.dhananjaytech.messages.data.index.sortInput
import com.dhananjaytech.messages.data.insightOf
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AccountKind
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.MoneyFacts
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.MoneyRepository
import com.dhananjaytech.messages.model.MoneySummary
import com.dhananjaytech.messages.model.NotRecognised
import com.dhananjaytech.messages.model.SavedCorrection
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.UndoKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class RealMoney(
    private val indexer: Indexer, private val mapper: Mapper, private val messages: RealMessages, private val book: MoneyBook, private val undo: UndoCenter, private val clock: AppClock,
    /** Main currency of the summary: "INR". */
    private val currency: String = "INR",
    private val cover: Cover,
) : MoneyRepository {
    private val dao = indexer.db.money()
    private val texts = indexer.db.messages()

    /** While Money is locked, its lists are empty. A payment of a locked chat is not in them either, nor an account that comes from one. */
    private fun <T> open(empty: T, read: (Set<String>) -> Flow<T>): Flow<T> =
        combine(cover.money, cover.chats, ::Pair).flatMapLatest { (locked, chats) -> if (locked) flowOf(empty) else read(chats) }.flowOn(Dispatchers.Default)

    /** A payment can move into a locked chat or the bin without a change of its own row, so whoever shows one looks at the messages too. */
    private fun changes(vararg tables: String) = indexer.db.invalidationTracker.createFlow(*tables)

    override val accounts: Flow<List<MoneyAccount>> = open(emptyList()) { chats ->
        // Which accounts come from a locked chat changes with the messages too.
        (if (chats.isEmpty()) dao.accounts() else combine(dao.accounts(), changes("message", "money_entry")) { list, _ -> list }).map { list -> val hidden = chats.flatMapTo(HashSet()) { dao.accountsOf(it) }; AccountFacts.groups(list.filter { it.id !in hidden }).map { it.model() } }
            .combine(indexer.db.reminders().notPaid()) { list, bills -> list.map { it.asTheUserSays(bills) } }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    /** "Not paid" in Reminders: the payment that the app had read for that bill does not count here either. Until the next statement, which is none of the messages of that bill. */
    private fun MoneyAccount.asTheUserSays(bills: List<NotPaid>) =
        if (paidAt != null && bills.any { owns(AccountId(it.account)) && it.toldAt >= (asOf ?: Long.MAX_VALUE) }) copy(paidAt = null) else this

    override fun entries(accountId: AccountId?): Flow<PagingData<MoneyEntry>> = open(noPages()) { chats ->
        val ids = if (accountId == null) flowOf(emptyList()) else dao.accounts().map { list -> rowsOf(list, accountId).map { it.id }.ifEmpty { listOf(accountId.value) } }.distinctUntilChanged()
        ids.flatMapLatest { Pager(Queries.LIST) { dao.paged(accountId == null, it, Cover.text(chats)) }.flow.map { page -> page.map { it.model() } } }
    }

    /** All rows of the account that [id] is one of. */
    private fun rowsOf(all: List<AccountRow>, id: AccountId): List<AccountRow> = AccountFacts.groups(all).firstOrNull { g -> g.rows.any { it.id == id.value } }?.rows.orEmpty()

    override fun recent(limit: Int): Flow<List<MoneyEntry>> = open(emptyList<MoneyEntry>()) { chats -> dao.recent(limit, Cover.text(chats)).map { list -> list.map { it.model() } } }.distinctUntilChanged().flowOn(Dispatchers.Default)

    override fun recent(limit: Int, sim: SimFilter): Flow<List<MoneyEntry>> =
        open(emptyList<MoneyEntry>()) { chats -> dao.recent(limit, sim.key(), Cover.text(chats)).map { list -> list.map { it.model() } } }.distinctUntilChanged().flowOn(Dispatchers.Default)

    override fun since(from: Long): Flow<List<MoneyEntry>> =
        open(emptyList<MoneyEntry>()) { chats -> dao.since(from, Cover.text(chats)).map { list -> list.map { it.model() } } }.distinctUntilChanged().flowOn(Dispatchers.Default)

    override fun forMessages(ids: Set<MessageId>): Flow<Map<MessageId, MoneyFacts>> = if (ids.isEmpty()) flowOf(emptyMap()) else
        combine(changes("money_entry", "correction", "message"), cover.chats, cover.money) { _, chats, locked ->
            val refs = if (locked) emptyList() else messages.refs(ids).filter { it.conversation !in chats }
            val entries = refs.map { it.row }.chunked(500).flatMap { dao.entries(it, Cover.text(chats)) }.associateBy { it.money.row }
            val fixes = refs.map { it.fingerprint }.chunked(500).flatMap { dao.corrections(it) }.associateBy { it.fingerprint }
            buildMap {
                for (ref in refs) {
                    val fix = correctionOf(fixes[ref.fingerprint]?.json)
                    MoneyFacts(entries[ref.row]?.model(), fix, fix?.spendCategory).takeIf { it != MoneyFacts() }?.let { put(MessageIds.of(ref), it) }
                }
            }
        }.distinctUntilChanged().flowOn(Dispatchers.Default)

    /** Facts of one message: they are open when Money and its chat are. */
    override fun entry(messageId: MessageId): Flow<MoneyEntry?> = combine(changes("money_entry", "message"), cover.chats, cover.money) { _, chats, locked -> messages.rowNow(messageId)?.takeIf { !locked }?.let { dao.entry(it.row, Cover.text(chats)) }?.model() }.distinctUntilChanged().flowOn(Dispatchers.Default)

    override fun summary(from: Long, until: Long): Flow<MoneySummary> = open(emptyList<SumRow>()) { chats -> dao.sums(from, until, currency, Cover.text(chats)) }.map { rows ->
        fun total(incoming: Boolean) = Money(rows.filter { it.incoming == incoming }.sumOf { it.total }, currency)
        MoneySummary(total(true), total(false), rows.sumOf { it.number })
    }.distinctUntilChanged()

    override val notRecognised: Flow<List<NotRecognised>> = open(emptyList<NotRecognised>()) { chats ->
        texts.notRecognised(Cover.text(chats)).map { list -> list.map { row -> mapper.message(row).let { NotRecognised(it, it.insight?.sender?.name ?: row.address) } } }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    override suspend fun correct(messageId: MessageId, correction: Correction, remember: Boolean) = withContext(Dispatchers.Default) {
        // Everything is looked up inside the change: another correction may be on its way.
        val done = indexer.change {
            val row = messages.rowNow(messageId) ?: return@change null
            val before = correctionOf(dao.correction(row.fingerprint)?.json)
            val merged = correction.over(before)
            val shown = book.entryOf(row, insightOf(row.insight))?.counterparty
            dao.put(CorrectionRow(row.fingerprint, correctionText(merged), clock.now()))
            // Nothing is learned from the chat of a person.
            val learned = if (remember && !Senders.isPrivate(row.chat)) learn(row, correction, merged, shown) else emptyList()
            apply(listOf(row) + reach(learned))
            Done(row.fingerprint, before, merged, learned)
        } ?: return@withContext
        undo.offer(UndoKind.OTHER, 1) {
            indexer.change {
                val row = messages.rowNow(messageId)?.takeIf { it.fingerprint == done.fingerprint } ?: return@change
                val now = dao.correction(row.fingerprint)
                val back = correctionOf(now?.json)?.without(done.written, done.before) ?: return@change
                if (back == Correction()) dao.removeCorrection(row.fingerprint) else dao.put(CorrectionRow(row.fingerprint, correctionText(back), now?.at ?: clock.now()))
                val saved = dao.saved().associateBy { it.id }
                // What somebody taught the app after it stays.
                val mine = done.learned.filter { saved[it.id] == it.now }
                mine.forEach { it.write(it.before) }
                apply(listOf(row) + reach(mine))
            }
        }
    }

    /** What a correction did, for its undo. */
    private class Done(val fingerprint: Long, val before: Correction?, val written: Correction, val learned: List<Learned>)

    /** One saved correction before and after. Null = it was not there, or it is not there any more. */
    private class Learned(val before: SavedCorrectionRow?, val now: SavedCorrectionRow?) {
        val row get() = now ?: before!!
        val id get() = row.id
    }

    private suspend fun Learned.write(value: SavedCorrectionRow?) = if (value == null) dao.removeSaved(id) else dao.put(value)

    /**
     * Keeps [correction] for other payments. The category belongs to the shop, at every bank. The rest belongs to this sender
     * and payee, and so does the category of a payment that names nobody. [shown] = the name that the user saw when they said "always".
     */
    private suspend fun learn(row: MessageRow, correction: Correction, merged: Correction, shown: String?): List<Learned> {
        val saved = dao.saved().associateBy { it.id }
        val read = insightOf(row.insight)?.detail as? Detail.Transaction
        val seller = read?.counterparty
        val senderId = "fix:${row.chat}:${seller.orEmpty().lowercase()}"
        val old = saved[senderId]
        val was = correctionOf(old?.json)
        val name = shown ?: seller ?: merged.counterparty
        val shop = ShopName.of(name)?.takeIf { correction.spendCategory != null }
        // An amount or a date belongs to one message only, and a name without a payee would name every such payment.
        // A text that the engine could not read names no payee: what it says would then count for every such payment of the bank.
        val habit = if (read == null) was ?: Correction() else correction.over(was).copy(amount = null, at = null).let { if (seller == null) it.copy(counterparty = null) else it }.let { if (shop == null) it else it.copy(spendCategory = null) }
        return buildList {
            if (habit != (was ?: Correction())) add(Learned(old, if (habit == Correction()) null else SavedCorrectionRow(senderId, row.chat, seller, correctionText(habit), clock.now())))
            if (shop != null) {
                val id = ShopName.id(shop, book.incoming(merged, habit, read))
                add(Learned(saved[id], SavedCorrectionRow(id, row.chat, name, correctionText(Correction(spendCategory = correction.spendCategory)), clock.now())))
            }
        }.onEach { it.write(it.now) }
    }

    /** The payments that these saved corrections are for. */
    private suspend fun reach(learned: List<Learned>): List<MessageRow> = learned.flatMap { reach(it.row) }

    private suspend fun reach(saved: SavedCorrectionRow): List<MessageRow> {
        fun MessageRow.seller() = (insightOf(insight)?.detail as? Detail.Transaction)?.counterparty
        if (!ShopName.isShop(saved.id)) return texts.paymentsOf(saved.senderKey).filter { it.seller().equals(saved.counterparty, ignoreCase = true) }
        val shop = ShopName.ofId(saved.id)
        return dao.names().filter { ShopName.of(it) == shop }.chunked(500).flatMap { texts.paymentsTo(it) } + texts.paymentsCorrected().filter { ShopName.of(it.seller()) == shop }
    }

    /** Takes back what [written] says, field by field. What somebody chose after it stays. */
    private fun Correction.without(written: Correction, before: Correction?): Correction {
        val old = before ?: Correction()
        fun <T> back(now: T, wrote: T, was: T) = if (now == wrote) was else now
        return Correction(
            back(amount, written.amount, old.amount), back(incoming, written.incoming, old.incoming), back(at, written.at, old.at), back(accountId, written.accountId, old.accountId),
            back(counterparty, written.counterparty, old.counterparty), back(spendCategory, written.spendCategory, old.spendCategory), back(notMoney, written.notMoney, old.notMoney), back(ignored, written.ignored, old.ignored),
        )
    }

    private fun Correction.filledFrom(saved: Correction) = copy(
        amount = amount ?: saved.amount, incoming = incoming ?: saved.incoming, at = at ?: saved.at, accountId = accountId ?: saved.accountId,
        counterparty = counterparty ?: saved.counterparty, spendCategory = spendCategory ?: saved.spendCategory,
    )

    /** This correction on top of an earlier one. */
    private fun Correction.over(before: Correction?) = if (before == null) this else if (notMoney) copy(ignored = ignored || before.ignored) else Correction(
        amount ?: before.amount, incoming ?: before.incoming, at ?: before.at, accountId ?: before.accountId, counterparty ?: before.counterparty, spendCategory ?: before.spendCategory,
    )

    override fun correction(messageId: MessageId): Flow<Correction?> = combine(changes("correction", "message"), cover.chats, cover.money) { _, chats, locked -> messages.rowNow(messageId)?.takeIf { !locked && it.conversation !in chats }?.let { correctionOf(dao.correction(it.fingerprint)?.json) } }
        .distinctUntilChanged().flowOn(Dispatchers.Default)

    override fun spendCategory(messageId: MessageId): Flow<String?> = correction(messageId).map { it?.spendCategory }.distinctUntilChanged()

    /** Kept as a correction, so a backup carries it and a rebuild keeps it. */
    override suspend fun setSpendCategory(messageId: MessageId, key: String?) = withContext(Dispatchers.Default) {
        indexer.change {
            val row = messages.rowNow(messageId) ?: return@change
            val next = (correctionOf(dao.correction(row.fingerprint)?.json) ?: Correction()).copy(spendCategory = key)
            if (next == Correction()) dao.removeCorrection(row.fingerprint) else dao.put(CorrectionRow(row.fingerprint, correctionText(next), clock.now()))
            apply(listOf(row))
        }
    }

    /** Works out the money of these messages again. The book also forgets when there are none. */
    private suspend fun apply(rows: List<MessageRow>) {
        book.forget()
        if (rows.isNotEmpty()) refresh(rows)
    }

    /** The money, the reminders and the place of these messages after a change of their corrections. */
    internal suspend fun refresh(rows: List<MessageRow>) {
        val fixes = book.fixes()
        val fresh = rows.distinctBy { it.row }.map { one -> one.copy(spend = book.spendOf(one, insightOf(one.insight), fixes)) }
        // Many payments of one bank: their bills are matched and their chats are counted once, at the end.
        for ((spend, same) in fresh.groupBy({ it.spend }, { it.row })) same.chunked(500).forEach { texts.setSpend(it, spend) }
        indexer.facts(fresh)
        indexer.sortAgain(fresh.map { it.sortInput() })
    }

    override val corrections: Flow<List<SavedCorrection>> = open(emptyList<SavedCorrection>()) { chats ->
        val senders = chats.mapTo(HashSet(), Senders::chatOf)
        dao.watchSaved().map { list -> list.filter { it.senderKey !in senders }.mapNotNull { it.model() } }
    }.distinctUntilChanged()

    /** For a backup: also while Money is locked. */
    suspend fun allCorrections(): List<SavedCorrection> = dao.saved().mapNotNull { it.model() }

    private fun SavedCorrectionRow.model() = correctionOf(json)?.let { SavedCorrection(id, senderKey, counterparty, it, at) }

    override suspend fun forget(correctionId: String) = withContext(Dispatchers.Default) {
        val saved = dao.saved().firstOrNull { it.id == correctionId } ?: return@withContext
        indexer.change { dao.removeSaved(correctionId); apply(reach(saved)) }
        undo.offer(UndoKind.OTHER, 1) { indexer.change { dao.put(saved); apply(reach(saved)) } }
    }

    /** Apply a backup batch together, before one restored Ignore can spread to its follow-ups. Local choices win. */
    suspend fun keep(fixes: Map<Long, Correction>) = indexer.change {
        val fresh = ArrayList<Long>()
        for ((message, saved) in fixes) {
            // An earlier batch may already have hidden this message. Keep that Ignore and restore its own fields.
            val old = dao.correction(message)
            val here = correctionOf(old?.json)
            val fix = when {
                here == null -> saved
                decodeOrNull(CorrectionJson.serializer(), old?.json)?.inheritedDuringRestore == true -> saved.copy(notMoney = true, ignored = true)
                // The user corrected it here, also while the restore was stopped. The backup only fills what they left open.
                saved.notMoney && !here.notMoney -> continue
                else -> here.filledFrom(saved)
            }
            if (fix == here) continue
            dao.put(CorrectionRow(message, correctionText(fix), clock.now()))
            fresh += message
        }
        if (fresh.isNotEmpty()) apply(fresh.chunked(500).flatMap { texts.byFingerprints(it) })
    }

    suspend fun keep(saved: SavedCorrection) = indexer.change {
        if (dao.saved().any { it.id == saved.id }) return@change
        val row = SavedCorrectionRow(saved.id, saved.senderKey, saved.counterparty, correctionText(saved.correction), saved.madeAt)
        dao.put(row)
        apply(reach(row))
    }

    /** The first row is the account's own one; what the user said stands there, and only there. */
    private suspend fun change(id: AccountId, make: (AccountRow, first: Boolean) -> AccountRow) = indexer.change {
        val rows = rowsOf(dao.accountsNow(), id).ifEmpty { listOfNotNull(dao.account(id.value)) }
        rows.forEachIndexed { i, row -> dao.put(make(row, i == 0)) }
        book.forget()
    }

    override suspend fun rename(id: AccountId, name: String) = change(id) { row, first -> row.copy(userName = if (first) name.trim().ifEmpty { null } else null) }

    override suspend fun setHidden(id: AccountId, hidden: Boolean) = change(id) { row, _ -> row.copy(hidden = hidden) }

    override suspend fun setKind(id: AccountId, kind: AccountKind?) = change(id) { row, first -> row.copy(userKind = if (first) kind?.name else null) }

    private fun AccountFacts.Group.model(): MoneyAccount {
        val found = enumOr(rows.map { it.kind }.reduce(AccountFacts::surer), AccountKind.OTHER)
        val chosen = rows.firstNotNullOfOrNull { it.userKind }?.let { enumOr(it, AccountKind.OTHER) }
        val kind = chosen ?: found
        val closed = AccountFacts.isClosed(rows)
        val balance = rows.filter { it.balance != null }.maxByOrNull { it.balanceAt ?: 0 }?.takeIf { !closed }
        val due = rows.filter { it.due != null }.maxByOrNull { it.dueAt ?: 0 }?.takeIf { !closed }
        val left = rows.filter { it.available != null }.maxByOrNull { it.availableAt ?: 0 }?.takeIf { !closed }
        val owes = kind == AccountKind.CREDIT_CARD || kind == AccountKind.LOAN
        return MoneyAccount(
            id = AccountId(main.id), name = rows.firstNotNullOfOrNull { it.userName } ?: main.brand, kind = kind, ending = main.ending, balance = balance?.let { Money(it.balance!!, it.balanceCurrency ?: "INR") },
            due = due?.let { Money(it.due!!, it.dueCurrency ?: "INR") }, asOf = if (owes) due?.dueAt ?: balance?.balanceAt else balance?.balanceAt ?: due?.dueAt,
            simId = main.sim.takeIf { it != SimKey.UNKNOWN }?.let(::SimId), hidden = rows.any { it.hidden }, foundKind = found, kindByUser = chosen != null, closed = closed,
            available = left?.let { Money(it.available!!, it.availableCurrency ?: "INR") }, availableAt = left?.availableAt, paidAt = rows.mapNotNull { it.paidAt }.maxOrNull(), also = rows.drop(1).mapTo(HashSet()) { AccountId(it.id) },
        )
    }

    private fun MoneyWithMessage.model() = MoneyEntry(
        messageId = MessageIds.of(source, providerId, outbox), conversationId = ConversationId(conversation), accountId = money.account?.let(::AccountId), amount = Money(money.amount, money.currency),
        incoming = money.incoming, counterparty = money.counterparty, at = money.at, spendCategory = money.spend, status = enumOr(money.status.removePrefix(MoneyBook.UNSURE), Detail.Transaction.Status.DONE), corrected = money.corrected,
        directionSure = !money.status.startsWith(MoneyBook.UNSURE), sameAs = sameProviderId?.let { MessageIds.of(sameSource!!, it, sameOutbox) },
        teaches = !Senders.isPrivate(Senders.chatOf(conversation)),
    )
}
