package com.dhananjaytech.messages.data.repo

import com.dhananjaytech.messages.data.dataJson
import com.dhananjaytech.messages.data.db.BlockRow
import com.dhananjaytech.messages.data.db.SortInput
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.data.index.Prepared
import com.dhananjaytech.messages.data.index.Sorter
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.BlockKind
import com.dhananjaytech.messages.model.BlockRule
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryOrigin
import com.dhananjaytech.messages.model.CategoryRepository
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.RulePreview
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.SpamRepository
import com.dhananjaytech.messages.model.UndoKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext

class RealCategories(private val indexer: Indexer, private val store: CategoryStore, private val mapper: Mapper, private val undo: UndoCenter, private val cover: Cover) : CategoryRepository {
    private val user = indexer.db.user()
    private val messages = indexer.db.messages()

    override val categories: Flow<List<Category>> = user.watchCategories().map(store::decode).distinctUntilChanged()

    override fun unreadCounts(sim: SimFilter): Flow<Map<CategoryId, Int>> = indexer.db.conversations().unread(sim.key()).map { rows ->
        rows.associate { CategoryId(it.category) to it.unread } + (CategoryId.ALL to rows.filter { it.category != CategoryId.SPAM.value }.sumOf { it.unread })
    }.distinctUntilChanged()

    /** From the rows of the chats, so it reads no message. During a long read a chat may be behind until the end. */
    override fun messageCounts(): Flow<Map<CategoryId, Int>> = indexer.db.conversations().totals().map { rows ->
        rows.associate { CategoryId(it.category) to it.total } + (CategoryId.ALL to rows.sumOf { it.total })
    }.distinctUntilChanged()

    override suspend fun save(category: Category): Unit = withContext(Dispatchers.Default) {
        indexer.change {
            val old = store.all()
            val before = old.firstOrNull { it.id == category.id }
            store.store(
                if (before != null) old.map { if (it.id == category.id) category else it }
                else old.toMutableList().apply { add(if (lastOrNull()?.id == CategoryId.SPAM) size - 1 else size, category) },
            )
            indexer.forgetRules()
            // A restored tab finds the messages that were moved to it.
            if (before == null) {
                messages.rowsMovedTo(category.id.value).chunked(500).forEach { indexer.sortAgain(messages.sortInputsOf(it)) }
                indexer.summarise(user.statesMovedTo(category.id.value).map { it.conversation })
            }
            // A spending tab collects its payments at once.
            listOfNotNull(before?.spendCategory, category.spendCategory).distinct().takeIf { before?.spendCategory != category.spendCategory || before?.hidden != category.hidden }
                ?.forEach { spend -> indexer.sortAgain(messages.sortInputsOfSpend(spend)) }
            Unit
        }
    }

    override suspend fun reorder(ids: List<CategoryId>) = indexer.change {
        store.store(store.all().sortedBy { c -> ids.indexOf(c.id).let { if (it < 0) Int.MAX_VALUE else it } })
        indexer.forgetRules()
    }

    override suspend fun delete(id: CategoryId) = withContext(Dispatchers.Default) {
        val tabs = store.all()
        val target = tabs.firstOrNull { it.id == id } ?: return@withContext
        if (target.origin == CategoryOrigin.BUILT_IN) return@withContext
        val rules = user.rules()
        val moved = messages.rowsMovedTo(id.value)
        val states = user.statesMovedTo(id.value)
        indexer.change {
            store.store(tabs - target)
            rules.filter { store.rule(it)?.target == id }.forEach { user.removeRule(it.id) }
            moved.chunked(500).forEach { messages.setMoved(it, null) }
            states.forEach { user.put(it.copy(movedTo = null)) }
            indexer.forgetRules()
            indexer.sortAgain(messages.sortInputsOfCategory(id.value))
            // Also a chat with nothing but a draft or texts of the user.
            indexer.summarise(states.map { it.conversation })
        }
        undo.offer(UndoKind.CATEGORY_DELETE, 1) {
            indexer.change {
                // Only this tab comes back; what the user changed after deleting it stays.
                store.store(store.all().filter { it.id != id }.toMutableList().apply { add(tabs.indexOf(target).coerceAtMost(size), target) })
                rules.filter { store.rule(it)?.target == id }.forEach { user.put(it) }
                moved.chunked(500).forEach { messages.setMoved(it, id.value) }
                states.forEach { user.put((user.state(it.conversation) ?: it).copy(movedTo = id.value)) }
                indexer.forgetRules()
                rules.mapNotNull(store::rule).filter { it.target == id }.forEach { indexer.sortAgain(messages.sortInputs(Queries.candidates(it, Queries.SORT_COLUMNS, keyOf = indexer.senders::chat))) }
                target.spendCategory?.let { indexer.sortAgain(messages.sortInputsOfSpend(it)) }
                moved.chunked(500).forEach { indexer.sortAgain(messages.sortInputsOf(it)) }
                indexer.summarise(states.map { it.conversation })
            }
        }
    }

    override val rules: Flow<List<SortRule>> = user.watchRules().map { list -> list.mapNotNull(store::rule) }.distinctUntilChanged()

    override suspend fun saveRule(rule: SortRule) = withContext(Dispatchers.Default) {
        indexer.change {
            val before = user.rules().firstOrNull { it.id == rule.id }?.let(store::rule)
            store.putRule(rule)
            sortFor(listOfNotNull(before, rule))
        }
    }

    override suspend fun deleteRule(id: String) = withContext(Dispatchers.Default) {
        val row = user.rules().firstOrNull { it.id == id } ?: return@withContext
        val rule = store.rule(row)
        indexer.change { user.removeRule(id); sortFor(listOfNotNull(rule)) }
        undo.offer(UndoKind.RULE_DELETE, 1) { indexer.change { user.put(row); sortFor(listOfNotNull(rule)) } }
    }

    /** Only messages that an old or new form of the rule can touch are looked at again. */
    private suspend fun sortFor(rules: List<SortRule>) {
        indexer.forgetRules()
        val seen = HashSet<Long>()
        for (rule in rules) {
            val inputs = messages.sortInputs(Queries.candidates(rule, Queries.SORT_COLUMNS, keyOf = indexer.senders::chat)).filter { seen.add(it.row) }
            indexer.sortAgain(inputs)
        }
    }

    /** Counts what would really move: a message that another rule, a block or the user's own hand holds is left out, and what a closed lock covers. */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun preview(rule: SortRule): Flow<RulePreview> = combine(messages.watchAny(), cover.chats, cover.money) { _, locked, money -> locked to money }.conflate().mapLatest { (locked, money) ->
        val sorter = indexer.sorterWith(rule.copy(enabled = true))
        val prepared = Prepared(rule, indexer.senders::chat)
        val hits = messages.sortInputs(Queries.candidates(rule, Queries.SORT_COLUMNS, locked, withoutPayments = money, indexer.senders::chat))
            .filter { it.category != rule.target.value && prepared.matches(it, sorter.base(it)) && sorter.place(it).category == rule.target.value }
        val samples = messages.byRows(hits.take(3).map(SortInput::row)).sortedByDescending { it.at }.map { mapper.message(it) }
        RulePreview(hits.size, samples)
    }.distinctUntilChanged().flowOn(Dispatchers.Default)
}

class RealSpam(private val indexer: Indexer, private val store: CategoryStore, private val mapper: Mapper, private val clock: AppClock, private val cover: Cover) : SpamRepository {
    private val user = indexer.db.user()
    private val messages = indexer.db.messages()

    override val blockRules: Flow<List<BlockRule>> = user.watchBlocks().map { list -> list.map(store::block) }.distinctUntilChanged()

    override suspend fun save(rule: BlockRule) = withContext(Dispatchers.Default) {
        indexer.change {
            val before = user.blocks().firstOrNull { it.id == rule.id }?.let(store::block)
            user.put(BlockRow(rule.id, rule.kind.name, rule.value.trim(), rule.allow, clock.now()))
            sortFor(listOfNotNull(before, rule))
        }
    }

    override suspend fun delete(id: String) = withContext(Dispatchers.Default) {
        indexer.change {
            val before = user.blocks().firstOrNull { it.id == id }?.let(store::block)
            user.removeBlock(id)
            sortFor(listOfNotNull(before))
        }
    }

    private suspend fun sortFor(rules: List<BlockRule>) {
        indexer.forgetRules()
        for (rule in rules) when (rule.kind) {
            BlockKind.NUMBER, BlockKind.SENDER_ID -> indexer.sortChats(setOf(indexer.senders.chat(rule.value), rule.value))
            BlockKind.WORD -> indexer.sortAgain(messages.sortInputs(Queries.candidates(SortRule("", CategoryId.SPAM, listOf(RuleCondition.BodyContains(rule.value))), Queries.SORT_COLUMNS) { it }))
            BlockKind.PATTERN -> indexer.sortAll()
        }
    }

    override fun blockedSince(since: Long): Flow<List<Conversation>> =
        combine(indexer.db.conversations().blockedSince(since), cover.chats) { list, _ -> list.map { mapper.conversation(it) } }.distinctUntilChanged().flowOn(Dispatchers.Default)
}
