package com.dhananjaytech.messages.fake

import androidx.paging.PagingData
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AccountKind
import com.dhananjaytech.messages.model.BlockRule
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryOrigin
import com.dhananjaytech.messages.model.CategoryRepository
import com.dhananjaytech.messages.model.CleanUpRepository
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.HomeContent
import com.dhananjaytech.messages.model.HomeRepository
import com.dhananjaytech.messages.model.HomeShortcut
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.MoneyRepository
import com.dhananjaytech.messages.model.MoneySummary
import com.dhananjaytech.messages.model.NotRecognised
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.ReminderRepository
import com.dhananjaytech.messages.model.Repeat
import com.dhananjaytech.messages.model.RulePreview
import com.dhananjaytech.messages.model.SavedCorrection
import com.dhananjaytech.messages.model.SearchHit
import com.dhananjaytech.messages.model.SearchQuery
import com.dhananjaytech.messages.model.SearchRepository
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.SpamRepository
import com.dhananjaytech.messages.model.UndoKind
import com.dhananjaytech.messages.model.defaultCategory
import com.dhananjaytech.messages.model.isMoney
import com.dhananjaytech.messages.model.settings.CleanUpRule
import com.dhananjaytech.messages.model.settings.CleanUpSettings
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.LockScope
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

internal class FakeCategories(private val graph: FakeAppGraph) : CategoryRepository {
    private val db get() = graph.db

    override val categories: Flow<List<Category>> = db.map { it.categories }.distinctUntilChanged()

    override fun messageCounts(): Flow<Map<CategoryId, Int>> = db.map { d ->
        val category = d.list(ConversationFilter()).associate { it.id to it.category }
        val counts = d.messages.filter { it.binnedAt == null }.mapNotNull { category[it.conversationId] }.groupingBy { it }.eachCount()
        counts + (CategoryId.ALL to counts.values.sum())
    }

    override fun unreadCounts(sim: SimFilter): Flow<Map<CategoryId, Int>> = db.map { d ->
        val inbox = d.list(ConversationFilter(sim = sim)) + d.list(ConversationFilter(category = CategoryId.SPAM, sim = sim))
        val perCategory = inbox.groupBy { it.category }.mapValues { (_, chats) -> chats.sumOf { it.unreadCount } }
        perCategory + (CategoryId.ALL to inbox.filter { it.category != CategoryId.SPAM }.sumOf { it.unreadCount })
    }.distinctUntilChanged()

    override suspend fun save(category: Category) = db.update { d ->
        if (d.categories.any { it.id == category.id }) d.copy(categories = d.categories.map { if (it.id == category.id) category else it })
        else if (d.categories.lastOrNull()?.id == CategoryId.SPAM) d.copy(categories = d.categories.dropLast(1) + category + d.categories.last())
        else d.copy(categories = d.categories + category)
    }

    override suspend fun reorder(ids: List<CategoryId>) = db.update { d ->
        d.copy(categories = d.categories.sortedBy { c -> ids.indexOf(c.id).let { if (it < 0) Int.MAX_VALUE else it } })
    }

    override suspend fun delete(id: CategoryId) = graph.change(UndoKind.CATEGORY_DELETE, 1) { d ->
        if (d.categories.firstOrNull { it.id == id }?.origin == CategoryOrigin.BUILT_IN) return@change d
        d.copy(
            categories = d.categories.filter { it.id != id },
            rules = d.rules.filter { it.target != id },
            conversations = d.conversations.map { c ->
                if (c.category == id) c.copy(category = d.view(c).last?.insight?.defaultCategory() ?: CategoryId.PERSONAL) else c
            },
        )
    }

    override val rules: Flow<List<SortRule>> = db.map { it.rules }.distinctUntilChanged()

    override suspend fun saveRule(rule: SortRule) = db.update { d ->
        val moved = if (!rule.enabled) emptySet() else d.conversations.filter { c -> d.view(c).last?.let(rule::matches) == true }.map { it.id }.toSet()
        d.copy(
            rules = if (d.rules.any { it.id == rule.id }) d.rules.map { if (it.id == rule.id) rule else it } else d.rules + rule,
            conversations = d.conversations.map { if (it.id in moved) it.copy(category = rule.target) else it },
        )
    }

    override suspend fun deleteRule(id: String) = graph.change(UndoKind.RULE_DELETE, 1) { d -> d.copy(rules = d.rules.filter { it.id != id }) }

    override fun preview(rule: SortRule): Flow<RulePreview> = db.map { d ->
        val hits = d.messages.filter { it.binnedAt == null && !it.outgoing && rule.matches(it) }.sortedByDescending { it.at }
        RulePreview(hits.size, hits.take(3))
    }.distinctUntilChanged()
}

internal class FakeHome(private val graph: FakeAppGraph) : HomeRepository {
    override fun content(sim: SimFilter): Flow<List<HomeContent>> = combine(graph.db, graph.settings.settings) { d, s ->
        val now = graph.clock.now()
        // As the real one: only what surely came on another SIM is left out.
        val upcoming = d.reminders.filter { r -> !r.done && (sim == SimFilter.All || d.messages.firstOrNull { it.id == r.sourceMessageId }.let { it?.simId == null || sim.matches(it) }) }.sortedBy { it.at ?: Long.MAX_VALUE }
        fun of(vararg kinds: ReminderKind) = upcoming.filter { it.kind in kinds }
        s.home.sections.filter { it.on }.mapNotNull { section ->
            val n = section.count.coerceAtLeast(1)
            when (section.kind) {
                HomeSectionKind.CODE_TICKET -> d.messages
                    .filter { it.binnedAt == null && sim.matches(it) && s.otp.codeTicket }
                    .sortedByDescending { it.at }
                    .firstNotNullOfOrNull { m -> (m.insight?.detail as? Detail.Otp)?.takeIf { (it.expiresAt ?: Long.MAX_VALUE) > now }?.let { m to it } }
                    ?.let { (m, otp) -> HomeContent.Code(section, m, otp, d.conversations.first { it.id == m.conversationId }.title) }
                HomeSectionKind.BILLS -> of(ReminderKind.BILL, ReminderKind.CARD, ReminderKind.INSURANCE).take(n).ifEmpty { null }?.let { HomeContent.Bills(section, it) }
                HomeSectionKind.TRIPS -> of(ReminderKind.TRAIN, ReminderKind.FLIGHT, ReminderKind.BUS).take(n).ifEmpty { null }?.let { HomeContent.Trips(section, it) }
                HomeSectionKind.PARCELS -> of(ReminderKind.PARCEL).take(n).ifEmpty { null }?.let { HomeContent.Parcels(section, it) }
                HomeSectionKind.REMINDERS -> of(ReminderKind.FILM, ReminderKind.EVENT, ReminderKind.DOCTOR, ReminderKind.CALL_BACK, ReminderKind.OWN)
                    .take(n).ifEmpty { null }?.let { HomeContent.Reminders(section, it) }
                HomeSectionKind.BALANCES -> d.accounts.filter { a -> !a.hidden && s.money.balances && (sim == SimFilter.All || a.simId == (sim as? SimFilter.One)?.simId) }.take(n).ifEmpty { null }?.let { HomeContent.Balances(section, it) }
                HomeSectionKind.PINNED -> d.list(ConversationFilter(sim = sim, pinned = true)).take(n).ifEmpty { null }?.let { HomeContent.Pinned(section, it) }
                HomeSectionKind.UNREAD -> d.list(ConversationFilter(sim = sim, unreadOnly = true)).ifEmpty { null }?.let { HomeContent.Unread(section, it.take(n), it.size) }
                HomeSectionKind.SHORTCUTS -> HomeContent.Shortcuts(section, HomeShortcut.entries.take(n))
            }
        }
    }.distinctUntilChanged()
}

internal class FakeReminders(private val graph: FakeAppGraph) : ReminderRepository {
    private val db get() = graph.db
    private var nextId = 100

    override fun reminders(filter: ReminderFilter): Flow<List<Reminder>> = db.map { d ->
        when (filter) {
            ReminderFilter.UPCOMING -> d.reminders.filter { !it.done }.sortedBy { it.at ?: Long.MAX_VALUE }
            ReminderFilter.DONE -> d.reminders.filter { it.done }.sortedByDescending { it.doneAt ?: it.at ?: 0 }
            ReminderFilter.ALL -> d.reminders.sortedBy { it.at ?: Long.MAX_VALUE }
        }
    }.distinctUntilChanged()

    override fun reminder(id: ReminderId): Flow<Reminder?> = db.map { d -> d.reminders.firstOrNull { it.id == id } }.distinctUntilChanged()

    override fun forMessage(id: MessageId): Flow<Reminder?> = db.map { d -> d.reminders.firstOrNull { it.sourceMessageId == id } }.distinctUntilChanged()

    override suspend fun save(reminder: Reminder): ReminderId {
        val exists = db.value.reminders.any { it.id == reminder.id }
        val saved = reminder.copy(id = if (exists || reminder.id.value.isNotBlank()) reminder.id else ReminderId("own-${nextId++}"), edited = true)
        db.update { d -> d.copy(reminders = if (exists) d.reminders.map { if (it.id == saved.id) saved else it } else d.reminders + saved) }
        return saved.id
    }

    override suspend fun delete(id: ReminderId) = graph.change(UndoKind.REMINDER_DELETE, 1) { d -> d.copy(reminders = d.reminders.filter { it.id != id }) }

    override suspend fun setDone(id: ReminderId, done: Boolean) = graph.change(UndoKind.REMINDER_DONE, 1) { d ->
        val old = d.reminders.firstOrNull { it.id == id } ?: return@change d
        val changed = old.copy(done = done, doneAt = graph.clock.now().takeIf { done }, snoozedUntil = null, maybePaidByMessageId = null)
        val next = if (done && old.repeat != Repeat.NONE && old.at != null) {
            old.copy(id = ReminderId("${old.id.value}-next-${nextId++}"), at = old.repeat.after(old.at!!), sourceMessageId = null, paidByMessageId = null, maybePaidByMessageId = null)
        } else null
        d.copy(reminders = d.reminders.map { if (it.id == id) changed else it } + listOfNotNull(next))
    }

    private fun Repeat.after(time: Long): Long {
        val t = Instant.ofEpochMilli(time).atZone(ZoneId.of(graph.clock.zone))
        return when (this) {
            Repeat.NONE -> t
            Repeat.DAILY -> t.plusDays(1)
            Repeat.WEEKLY -> t.plusWeeks(1)
            Repeat.EVERY_28_DAYS -> t.plusDays(28)
            Repeat.MONTHLY -> t.plusMonths(1)
            Repeat.EVERY_84_DAYS -> t.plusDays(84)
            Repeat.YEARLY -> t.plusYears(1)
        }.toInstant().toEpochMilli()
    }

    override suspend fun snooze(id: ReminderId, until: Long) =
        db.update { d -> d.copy(reminders = d.reminders.map { if (it.id == id) it.copy(snoozedUntil = until) else it }) }
}

internal class FakeMoney(private val graph: FakeAppGraph) : MoneyRepository {
    private val db get() = graph.db

    override val accounts: Flow<List<MoneyAccount>> = db.map { it.accounts }.distinctUntilChanged()

    private fun FakeDb.sorted(accountId: AccountId?) = entries.filter { accountId == null || it.accountId == accountId }.sortedByDescending { it.at }

    override fun entries(accountId: AccountId?): Flow<PagingData<MoneyEntry>> = db.map { it.sorted(accountId) }.distinctUntilChanged().map { onePage(it) }

    override fun recent(limit: Int): Flow<List<MoneyEntry>> = db.map { it.sorted(null).take(limit) }.distinctUntilChanged()

    override fun entry(messageId: MessageId): Flow<MoneyEntry?> = db.map { d -> d.entries.firstOrNull { it.messageId == messageId } }.distinctUntilChanged()

    override fun summary(from: Long, until: Long): Flow<MoneySummary> = db.map { d ->
        val range = d.entries.filter { it.at in from until until }
        // A payment whose direction is not sure counts in neither sum.
        MoneySummary(Money(range.filter { it.incoming && it.directionSure }.sumOf { it.amount.minor }), Money(range.filter { !it.incoming && it.directionSure }.sumOf { it.amount.minor }), range.size)
    }.distinctUntilChanged()

    override val notRecognised: Flow<List<NotRecognised>> = db.map { it.notRecognised }.distinctUntilChanged()

    private val fixes = MutableStateFlow<Map<MessageId, Correction>>(emptyMap())
    private val ownCategories = MutableStateFlow<Map<MessageId, String>>(emptyMap())

    override fun correction(messageId: MessageId): Flow<Correction?> = fixes.map { it[messageId] }.distinctUntilChanged()
    override fun spendCategory(messageId: MessageId): Flow<String?> = ownCategories.map { it[messageId] }.distinctUntilChanged()
    override suspend fun setSpendCategory(messageId: MessageId, key: String?) = ownCategories.update { if (key == null) it - messageId else it + (messageId to key) }

    override suspend fun correct(messageId: MessageId, correction: Correction, remember: Boolean) {
        val before = fixes.value
        fixes.update { it + (messageId to correction) }
        val dbBefore = db.value
        change(messageId, correction, remember)
        if (db.value != dbBefore) graph.offerUndo(UndoKind.OTHER, 1) { db.value = dbBefore; fixes.value = before }
    }

    private fun change(messageId: MessageId, correction: Correction, remember: Boolean) = db.update { d ->
        val unread = d.notRecognised.firstOrNull { it.message.id == messageId }
        val old = d.entries.firstOrNull { it.messageId == messageId }
            ?: unread?.let { MoneyEntry(messageId, it.message.conversationId, null, Money(0), false, null, it.message.at, "other") }
            ?: return@update d
        val fixed = old.copy(
            amount = correction.amount ?: old.amount, incoming = correction.incoming ?: old.incoming, at = correction.at ?: old.at,
            accountId = correction.accountId ?: old.accountId, counterparty = correction.counterparty ?: old.counterparty,
            spendCategory = correction.spendCategory ?: old.spendCategory, corrected = true,
            directionSure = old.directionSure || correction.incoming != null,
        )
        val message = d.messages.firstOrNull { it.id == messageId } ?: unread?.message
        val learns = remember && old.teaches
        // As the real one: the category of a shop reaches its other payments, but not one that the user has fixed itself.
        val shop = correction.spendCategory?.takeIf { learns && old.counterparty != null }
        fun MoneyEntry.learned() = if (shop == null || corrected || incoming != fixed.incoming || !counterparty.equals(old.counterparty, ignoreCase = true)) this else copy(spendCategory = shop)
        val saved = if (!learns || message == null) emptyList() else listOf(
            SavedCorrection("fix-${messageId.value}", message.insight?.sender?.groupKey ?: message.address, old.counterparty, correction, graph.clock.now()),
        )
        d.copy(
            entries = d.entries.filter { it.messageId != messageId }.map { it.learned() } + listOfNotNull(fixed.takeIf { !correction.notMoney }),
            notRecognised = d.notRecognised.filter { it.message.id != messageId },
            corrections = d.corrections.filter { old2 -> saved.none { it.id == old2.id } } + saved,
        )
    }

    override val corrections: Flow<List<SavedCorrection>> = db.map { it.corrections }.distinctUntilChanged()

    override suspend fun forget(correctionId: String) = graph.change(UndoKind.OTHER, 1) { d -> d.copy(corrections = d.corrections.filter { it.id != correctionId }) }

    override suspend fun rename(id: AccountId, name: String) = db.update { d -> d.copy(accounts = d.accounts.map { if (it.id == id) it.copy(name = name) else it }) }

    override suspend fun setHidden(id: AccountId, hidden: Boolean) = db.update { d -> d.copy(accounts = d.accounts.map { if (it.id == id) it.copy(hidden = hidden) else it }) }

    override suspend fun setKind(id: AccountId, kind: AccountKind?) =
        db.update { d -> d.copy(accounts = d.accounts.map { if (it.id == id) it.copy(kind = kind ?: it.foundKind, kindByUser = kind != null) else it }) }
}

internal class FakeSearch(private val graph: FakeAppGraph) : SearchRepository {
    private val db get() = graph.db

    private fun FakeDb.hits(q: SearchQuery): List<SearchHit> {
        if (q.isEmpty) return emptyList()
        val chats = conversations.associateBy { it.id }
        val text = q.text.trim()
        // As the real one: a hit would tell what is in a locked chat.
        val lock = graph.settings.settings.value.lock
        val closed = if (lock.locks(LockScope.CHOSEN_CHATS) && !graph.lock.unlocked(LockScope.CHOSEN_CHATS).value) lock.chats else emptySet()
        return messages.asSequence().filter { m ->
            val chat = chats[m.conversationId] ?: return@filter false
            val amount = m.amount()?.minor
            m.binnedAt == null && m.conversationId !in closed &&
                (text.isEmpty() || m.body.contains(text, true) || chat.title.contains(text, true) || m.address.contains(text, true)) &&
                (q.category == null || q.category == CategoryId.ALL || chat.category == q.category) &&
                q.sim.matches(m) &&
                (q.conversationId == null || m.conversationId == q.conversationId) &&
                (q.groupKey == null || chat.groupKey == q.groupKey) &&
                (q.from == null || m.at >= q.from!!) && (q.until == null || m.at < q.until!!) &&
                (q.minAmount == null || (amount != null && amount >= q.minAmount!!.minor)) &&
                (q.maxAmount == null || (amount != null && amount <= q.maxAmount!!.minor)) &&
                (!q.hasCode || m.insight?.detail is Detail.Otp || (m.insight?.detail as? Detail.Parcel)?.deliveryCode != null) &&
                (!q.hasLink || m.insight?.links?.isNotEmpty() == true) &&
                (!q.starredOnly || m.starred) &&
                (!q.withoutPayments || m.insight?.isMoney != true) &&
                (q.includeArchive || chat.folder != Folder.ARCHIVE)
        }.sortedByDescending { it.at }.map { m ->
            val at = if (text.isEmpty()) -1 else m.body.indexOf(text, ignoreCase = true)
            SearchHit(m, chats.getValue(m.conversationId).title, if (at < 0) emptyList() else listOf(at until at + text.length))
        }.toList()
    }

    private fun found(q: SearchQuery) = combine(db, graph.settings.settings, graph.lock.unlocked(LockScope.CHOSEN_CHATS)) { d, _, _ -> d.hits(q) }

    override fun search(query: SearchQuery): Flow<PagingData<SearchHit>> = found(query).distinctUntilChanged().map { onePage(it) }

    override fun count(query: SearchQuery): Flow<Int> = found(query).map { it.size }.distinctUntilChanged()

    override suspend fun all(query: SearchQuery): Map<MessageId, ConversationId> = db.value.hits(query).associate { it.message.id to it.message.conversationId }

    override suspend fun hit(query: SearchQuery, place: Int): SearchHit? = db.value.hits(query).getOrNull(place)

    override val recent: Flow<List<String>> = db.map { it.recentSearches }.distinctUntilChanged()

    override suspend fun remember(text: String) {
        if (text.isNotBlank()) db.update { d -> d.copy(recentSearches = (listOf(text.trim()) + d.recentSearches).distinct().take(8)) }
    }

    override suspend fun clearRecent() = db.update { it.copy(recentSearches = emptyList()) }
}

internal class FakeSpam(private val graph: FakeAppGraph) : SpamRepository {
    private val db get() = graph.db

    override val blockRules: Flow<List<BlockRule>> = db.map { it.blockRules }.distinctUntilChanged()

    override suspend fun save(rule: BlockRule) = db.update { d ->
        d.copy(blockRules = if (d.blockRules.any { it.id == rule.id }) d.blockRules.map { if (it.id == rule.id) rule else it } else d.blockRules + rule)
    }

    override suspend fun delete(id: String) = db.update { d -> d.copy(blockRules = d.blockRules.filter { it.id != id }) }

    override fun blockedSince(since: Long): Flow<List<Conversation>> =
        db.map { d -> d.list(ConversationFilter(category = CategoryId.SPAM)).filter { (it.last?.at ?: 0) >= since } }.distinctUntilChanged()
}

internal class FakeCleanUp(private val graph: FakeAppGraph) : CleanUpRepository {
    private fun FakeDb.targets(rule: CleanUpRule): Set<MessageId> {
        val before = graph.clock.now() - rule.olderThanDays * 86_400_000L
        val chats = conversations.filter { it.category == rule.category }.map { it.id }.toSet()
        return messages.filter { it.conversationId in chats && it.binnedAt == null && !it.starred && it.at < before }.map { it.id }.toSet()
    }

    override fun preview(rule: CleanUpRule): Flow<Int> = graph.db.map { it.targets(rule).size }.distinctUntilChanged()

    private fun FakeDb.targets(choice: CleanUpSettings): Set<MessageId> {
        val ids = choice.rules.filter { it.on }.flatMapTo(mutableSetOf()) { targets(it) }
        if (choice.deleteExpiredOffers) {
            val offers = conversations.filter { it.category == CategoryId.OFFERS }.map { it.id }.toSet()
            for (message in messages) {
                val end = (message.insight?.detail as? Detail.Offer)?.expiresAt ?: continue
                if (end < graph.clock.now() && message.conversationId in offers && message.binnedAt == null && !message.starred) ids += message.id
            }
        }
        return ids
    }

    override fun preview(choice: CleanUpSettings): Flow<Int> = graph.db.map { it.targets(choice).size }.distinctUntilChanged()

    override suspend fun runNow(maximum: Int): Int {
        val ids = graph.db.value.targets(graph.settings.settings.value.cleanUp)
        if (ids.size > maximum) return 0
        val now = graph.clock.now()
        graph.change(UndoKind.CLEAN_UP, ids.size) { d -> d.copy(messages = d.messages.map { if (it.id in ids) it.copy(binnedAt = now) else it }) }
        return ids.size
    }
}
