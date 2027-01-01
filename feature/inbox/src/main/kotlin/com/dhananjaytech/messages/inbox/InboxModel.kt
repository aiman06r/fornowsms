package com.dhananjaytech.messages.inbox

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.filter
import androidx.paging.insertSeparators
import androidx.paging.map
import com.dhananjaytech.messages.design.component.SwipeDeparture
import com.dhananjaytech.messages.design.icon.icon
import com.dhananjaytech.messages.design.phone.SafeWrites
import com.dhananjaytech.messages.inbox.common.HomeMemory
import com.dhananjaytech.messages.inbox.common.PlaceCounts
import com.dhananjaytech.messages.inbox.common.placeCounts
import com.dhananjaytech.messages.inbox.home.CardUi
import com.dhananjaytech.messages.inbox.home.CardsUi
import com.dhananjaytech.messages.inbox.home.PinnedUi
import com.dhananjaytech.messages.inbox.home.SectionMaker
import com.dhananjaytech.messages.inbox.home.SectionUi
import com.dhananjaytech.messages.inbox.home.ShortcutsUi
import com.dhananjaytech.messages.inbox.home.TabUi
import com.dhananjaytech.messages.inbox.home.TicketUi
import com.dhananjaytech.messages.inbox.home.TripTicketUi
import com.dhananjaytech.messages.inbox.home.UnreadUi
import com.dhananjaytech.messages.inbox.row.ListItem
import com.dhananjaytech.messages.inbox.row.Makers
import com.dhananjaytech.messages.inbox.row.RowMaker
import com.dhananjaytech.messages.inbox.row.RowPrefs
import com.dhananjaytech.messages.inbox.row.RowUi
import com.dhananjaytech.messages.inbox.row.locks
import com.dhananjaytech.messages.inbox.select.Picks
import com.dhananjaytech.messages.inbox.select.Selection
import com.dhananjaytech.messages.inbox.select.picks
import com.dhananjaytech.messages.inbox.text.Words
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationAction
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.HomeContent
import com.dhananjaytech.messages.model.HomeShortcut
import com.dhananjaytech.messages.model.MessageAction
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.SimFilter
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.HomeSection
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.ListDensity
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.NotifyMode
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withTimeoutOrNull

/** Reads of the settings that change the words of a row. */
internal fun AppSettings.rowPrefs(marks: List<com.dhananjaytech.messages.model.Sim>) = RowPrefs(
    oneLine = look.density == ListDensity.ONE_LINE, facts = screens.inbox.rowFacts, headings = screens.inbox.dayHeadings, time = screens.inbox.time,
    senderId = screens.inbox.senderId, hideCodes = otp.hideInList, hideAmounts = money.hideAmounts, scamWarnings = spam.scamWarnings,
    simMarks = if (screens.inbox.simMark && marks.size > 1) marks else emptyList(), simNames = screens.inbox.simNames, keepDays = bin.keepDays,
    grouping = otp.grouping, ago = screens.inbox.relativeTime, ticketMinutes = otp.ticketMinutes,
    moneyLock = lock.locks(LockScope.MONEY), chatLock = lock.locks(LockScope.CHOSEN_CHATS),
)

internal fun AppSettings.densityOf(tab: CategoryId): ListDensity = tabs.density[tab] ?: look.density

/** The SIM that Home shows. One that is no longer in the phone counts as "all". */
internal fun AppSettings.effectiveSim(inPhone: List<com.dhananjaytech.messages.model.SimId>): SimFilter =
    sims.filter.takeIf { f -> f !is SimFilter.One || (inPhone.size > 1 && f.simId in inPhone) } ?: SimFilter.All

/** The state of Home. Words are written on [work], never on the main thread. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class InboxModel(private val graph: AppGraph, val memory: HomeMemory = HomeMemory(), private val work: CoroutineContext = Dispatchers.Default) : ViewModel() {
    val settings: StateFlow<AppSettings> = graph.settings.settings
    val sims = graph.sims.sims
    val selection = Selection<ConversationId>()
    val writes = SafeWrites(viewModelScope)

    /** Rows whose hidden amount or code the user has tapped. Forgotten when Home closes. */
    var revealed by mutableStateOf<Set<ConversationId>>(emptySet())
        private set

    /** The code that was copied last, for the torn ticket and the check on a chip. */
    var copied by mutableStateOf<String?>(null)

    /** The ticket whose code was copied three seconds ago: it is one line now, and stays so until another code comes. */
    var slim by mutableStateOf<MessageId?>(null)

    /** The sender under whose row "Mute" and "Block" stand. One at a time, and once for each sender. */
    var offer by mutableStateOf<ConversationId?>(null)

    private val departures = HashMap<ConversationId, SwipeDeparture>()

    /** When "Mark all read" was pressed. Dots that go within a second leave one after another. */
    var allReadAt = 0L
        private set

    /** True after "Show all" under a shortened list. */
    private val showAll = MutableStateFlow(false)

    private val expired = MutableStateFlow<Set<MessageId>>(emptySet())
    private val leaving = MutableStateFlow<List<Leaving>>(emptyList())
    private val picking = MutableStateFlow(false)

    private fun <T> Flow<T>.keep(first: T): StateFlow<T> = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), first)

    /** A SIM that is no longer in the phone must not hide messages. */
    val sim: StateFlow<SimFilter> = combine(settings, sims) { s, inPhone -> s.effectiveSim(inPhone.map { it.id }) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, settings.value.effectiveSim(sims.value.map { it.id }))

    private val makers = Makers(graph, viewModelScope, work, sim)
    val maker: StateFlow<RowMaker?> = makers.maker
    fun speak(words: Words, today: LocalDate) = makers.speak(words, today)

    // Accessing the real backup for the first time can read files. Only the reminder card needs it here.
    val needsBackup = flow { emitAll(graph.backup.state) }.map { it.lastLocalAt == null && it.lastDriveAt == null }.flowOn(work).keep(false)

    /** When the app was installed. Null until the phone has said it. */
    val since: StateFlow<Long?> = flow { emit(memory.installedAt()) }.flowOn(work).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The words of a row depend on its size, and a tab can have its own. */
    private fun makerOf(tab: CategoryId): Flow<RowMaker> =
        combine(maker.filterNotNull(), settings.map { it.densityOf(tab) == ListDensity.ONE_LINE }.distinctUntilChanged()) { m, one -> m.lines(one) }.distinctUntilChanged()

    /** Null until the first read. */
    val tabs: StateFlow<List<TabUi>?> = combine(maker.filterNotNull(), sim.flatMapLatest { graph.categories.unreadCounts(it) }) { m, unread ->
        val shown = m.categories.filter { !it.hidden }.ifEmpty { m.categories.take(1) }
        shown.map { TabUi(it.id, m.words.name(it), it.icon, Color(it.colour), unread[it.id] ?: 0) }
    }.distinctUntilChanged().flowOn(work).keep(null)

    // ---------- sections ----------

    private val content: StateFlow<List<HomeContent>?> = sim.flatMapLatest { graph.home.content(it) }.keep(null)

    /** What the words of a section were made from, so a message that changes one section writes only that one again. */
    private class Written(val maker: RowMaker, val chats: Map<MessageId, ConversationId>, val parts: List<Pair<HomeContent, SectionUi>>)

    private var written: Written? = null

    val sections: StateFlow<List<SectionUi>?> = combine(sourced(), makerOf(CategoryId.ALL), expired, leaving, counts(), ::Parts).transformLatest { parts ->
        while (true) {
            val now = graph.clock.now()
            val made = write(parts, now)
            emit(made)
            // A trip that is over goes by itself.
            val end = made.firstNotNullOfOrNull { it as? TripTicketUi }?.endsAt ?: break
            delay((end - now).coerceAtLeast(1_000))
        }
    }.distinctUntilChanged().flowOn(work).keep(null)

    /** Everything that [sections] is made from. */
    private class Parts(val content: Pair<List<HomeContent>, Map<MessageId, ConversationId>>, val maker: RowMaker, val expired: Set<MessageId>, val leaving: List<Leaving>, val counts: Map<HomeShortcut, Int>)

    private fun write(from: Parts, now: Long): List<SectionUi> {
        val (list, chats) = from.content
        val m = from.maker
        val make = SectionMaker(m)
        val before = written?.takeIf { it.maker === m && it.chats == chats }?.parts.orEmpty().associateBy { it.first.section.kind }
        val parts = list.map { c -> before[c.section.kind]?.takeIf { it.first == c } ?: (c to section(c, m, make, chats)) }
        written = Written(m, chats, parts)
        val sections = parts.mapNotNull { (_, part) ->
            when (part) {
                is TicketUi -> part.takeIf { it.messageId !in from.expired && (it.leavesAt ?: Long.MAX_VALUE) > now }
                is ShortcutsUi -> part.copy(items = part.items.map { (which, _) -> which to (from.counts[which] ?: 0) })
                else -> part
            }
        }
        return tripOfToday(withLeaving(sections, from.leaving, settings.value.home.sections), list, make, now, chats)
    }

    private fun section(c: HomeContent, m: RowMaker, make: SectionMaker, chats: Map<MessageId, ConversationId>): SectionUi = when (c) {
        is HomeContent.Code -> make.ticket(c)
        is HomeContent.Bills -> cards(c, c.items, make, chats)
        is HomeContent.Trips -> cards(c, c.items, make, chats)
        is HomeContent.Parcels -> cards(c, c.items, make, chats)
        is HomeContent.Reminders -> cards(c, c.items, make, chats)
        is HomeContent.Balances -> CardsUi(c.section.kind, c.section.size, c.items.map(make::account), c.section.title, c.section.colour?.let(::Color))
        is HomeContent.Pinned -> PinnedUi(c.section.size, c.items.map(m::row), c.section.title)
        is HomeContent.Unread -> UnreadUi(c.section.size, c.items.map(m::row), c.total, c.section.title)
        is HomeContent.Shortcuts -> ShortcutsUi(c.section.size, c.items.map { it to 0 }, c.section.colour?.let(::Color))
    }

    /** While no code is live, the trip that leaves today takes the place of the code ticket. Its card goes: one fact, one place. */
    private fun tripOfToday(sections: List<SectionUi>, content: List<HomeContent>, make: SectionMaker, now: Long, chats: Map<MessageId, ConversationId>): List<SectionUi> {
        if (sections.any { it is TicketUi }) return sections
        val order = settings.value.home.sections
        val place = order.firstOrNull { it.kind == HomeSectionKind.CODE_TICKET && it.on } ?: return sections
        val trips = content.firstNotNullOfOrNull { it as? HomeContent.Trips }?.items.orEmpty()
        val ticket = make.tripOfToday(trips, place, now, null)?.let { it.copy(chat = chats[it.messageId]) } ?: return sections
        val rest = sections.mapNotNull { s -> if (s !is CardsUi) s else s.copy(cards = s.cards.filter { it.reminder != ticket.reminder || it.leaving }).takeIf { it.cards.isNotEmpty() } }
        val rank = order.indexOf(place)
        val before = rest.indexOfFirst { s -> order.indexOfFirst { it.kind == s.kind } > rank }.takeIf { it >= 0 } ?: rest.size
        return rest.take(before) + ticket + rest.drop(before)
    }

    private fun cards(c: HomeContent, items: List<Reminder>, make: SectionMaker, chats: Map<MessageId, ConversationId>) =
        CardsUi(c.section.kind, c.section.size, items.map { make.reminder(it, c.section.kind, chats[it.sourceMessageId]) }, c.section.title, c.section.colour?.let(::Color))

    /** The content with the chats that its cards came from, which only the lock on chosen chats asks for. A message can move to another chat, so they are watched. */
    private fun sourced(): Flow<Pair<List<HomeContent>, Map<MessageId, ConversationId>>> =
        combine(content.filterNotNull(), settings.map { it.lock.locks(LockScope.CHOSEN_CHATS) }.distinctUntilChanged(), ::Pair).flatMapLatest { (list, asks) ->
            val ids = if (asks) list.flatMapTo(LinkedHashSet()) { c -> c.reminders().mapNotNull { it.sourceMessageId } } else emptySet()
            if (ids.isEmpty()) flowOf(list to emptyMap())
            else combine(ids.map { id -> graph.messages.message(id).map { it?.conversationId }.distinctUntilChanged() }) { chats -> list to ids.zip(chats).mapNotNull { (id, chat) -> chat?.let { id to it } }.toMap() }
        }.distinctUntilChanged()

    private fun HomeContent.reminders(): List<Reminder> = when (this) {
        is HomeContent.Bills -> items
        is HomeContent.Trips -> items
        is HomeContent.Parcels -> items
        is HomeContent.Reminders -> items
        else -> emptyList()
    }

    private fun counts(): Flow<Map<HomeShortcut, Int>> = settings.map { s -> s.home.sections.any { it.kind == HomeSectionKind.SHORTCUTS && it.on } }
        .distinctUntilChanged().flatMapLatest { shown ->
            if (!shown) flowOf(emptyMap()) else combine(graph.placeCounts(), graph.composer.scheduled()) { n, scheduled ->
                mapOf(HomeShortcut.ARCHIVE to n.archive, HomeShortcut.STARRED to n.starred, HomeShortcut.BIN to n.bin, HomeShortcut.SCHEDULED to scheduled.size)
            }
        }

    /** A finished card stays until its stamp and fold are over, at the place where it was. */
    private class Leaving(val card: CardUi, val section: HomeSection, val index: Int, val seenGone: Boolean = false)

    private fun withLeaving(sections: List<SectionUi>, left: List<Leaving>, order: List<HomeSection>): List<SectionUi> {
        var result = sections
        for (one in left) {
            val card = one.card.copy(leaving = true)
            val at = result.indexOfFirst { it.kind == one.section.kind }
            result = if (at >= 0) {
                val section = result[at] as CardsUi
                val rest = section.cards.filter { it.key != card.key }
                result.toMutableList().also { it[at] = section.copy(cards = rest.toMutableList().apply { add(one.index.coerceAtMost(size), card) }) }
            } else {
                val rank = order.indexOfFirst { it.kind == one.section.kind }
                val before = result.indexOfFirst { s -> order.indexOfFirst { it.kind == s.kind } > rank }.takeIf { it >= 0 } ?: result.size
                result.toMutableList().also { it.add(before, CardsUi(one.section.kind, one.section.size, listOf(card), one.section.title, one.section.colour?.let(::Color))) }
            }
        }
        return result
    }

    /** Marks a bill paid or a reminder done at once. With [show] the card stays on screen for its stamp and fold. */
    fun finish(card: CardUi, show: Boolean) {
        val id = card.reminder ?: return
        if (card.leaving || leaving.value.any { it.card.key == card.key }) return
        val section = settings.value.home.sections.firstOrNull { it.kind == card.kind }
        val index = (sections.value?.firstOrNull { it.kind == card.kind } as? CardsUi)?.cards?.indexOfFirst { it.key == card.key } ?: 0
        writes.write(onFull = { folded(card.key) }) {
            if (show && section != null) leaving.update { it + Leaving(card, section, index.coerceAtLeast(0)) }
            graph.reminders.setDone(id, true)
            // Undo brings the reminder back: then the card must not fold.
            if (show) {
                if (withTimeoutOrNull(UNDO_WINDOW) { graph.reminders.reminder(id).first { it != null && !it.done } } != null) folded(card.key)
            }
        }
    }

    /** The payment that looked like this bill was for something else. */
    fun notPaid(card: CardUi) { card.reminder?.let { id -> writes.write { graph.reminders.setDone(id, false) } } }

    /** Scrolling or leaving Home consumes every pending fold. */
    fun stopFarewells() { leaving.value = emptyList() }
    fun folded(key: String) = leaving.update { list -> list.filter { it.card.key != key } }

    fun expire(id: MessageId) = expired.update { it + id }

    // ---------- the message list ----------

    private data class Above(val pinned: Set<ConversationId> = emptySet(), val code: MessageId? = null) {
        fun hides(chat: Conversation) = chat.id in pinned || code != null && chat.last?.id == code
    }

    /** Compare the ticket with the newest message in the row of the chosen SIM. */
    private val above = combine(sections.filterNotNull(), picking, graph.locks()) { shown, pick, locks ->
        val ticket = shown.filterIsInstance<TicketUi>().firstOrNull()
        val pins = shown.filterIsInstance<PinnedUi>().firstOrNull()?.rows.orEmpty()
        Above(pins.mapTo(HashSet()) { it.id }, ticket?.takeUnless { pick || it.chat in locks.chats }?.messageId)
    }.distinctUntilChanged()

    // Keep the current list and its neighbours warm. A page still being drawn during a swipe cannot be evicted.
    private val pages = LinkedHashMap<CategoryId, Page>(4, 0.75f, true)
    private val positions = mutableMapOf<CategoryId, Pair<Int, Int>>()

    fun page(id: CategoryId): Page = pages.getOrPut(id) { Page(id) }.also { trimPages(it) }

    private fun trimPages(keep: Page? = null) {
        while (pages.size > 3) {
            val old = pages.values.firstOrNull { it !== keep && !it.attached } ?: break
            pages.remove(old.category)
            old.close()
        }
    }

    /** The page that Home opens with, known before the tabs are read. */
    fun firstPage(): Page = page(settings.value.tabs.let { tabs -> tabs.last.takeIf { tabs.rememberLast } ?: tabs.start })

    inner class Page(val category: CategoryId) {
        private val scope = viewModelScope + SupervisorJob(viewModelScope.coroutineContext.job)
        private fun <T> Flow<T>.keep(first: T): StateFlow<T> = stateIn(scope, SharingStarted.WhileSubscribed(5_000), first)
        var attached = false
            private set
        fun attach() { attached = true }
        fun detach(index: Int, offset: Int) {
            attached = false
            if (index == 0 && offset == 0) positions.remove(category) else positions[category] = index to offset
            trimPages()
        }
        val position get() = positions[category]
        fun close() = scope.cancel()

        val home = category == CategoryId.ALL
        private val filter = sim.map { ConversationFilter(category = category, sim = it) }.distinctUntilChanged()

        private val maker = makerOf(category)
        private val limit = combine(settings, showAll, picking) { s, all, pick -> s.screens.inbox.maxRows.takeIf { home && !all && !pick } }.distinctUntilChanged()

        /** What stands above the list of Home. The list of a category is read without its pinned chats. */
        private val skipped = if (home) above else flowOf(Above())

        /** Null until known; 0 shows the empty page. A list from memory has no load state, so the count decides. */
        val count: StateFlow<Int?> = filter.flatMapLatest { graph.conversations.count(it) }.keep(null)

        /** Pinned chats of a category tab, null until they are read. On Home the Pinned section shows them. */
        val pinned: StateFlow<List<RowUi>?> = if (home) MutableStateFlow(emptyList()) else
            combine(filter.flatMapLatest { graph.conversations.top(it.copy(pinned = true), Int.MAX_VALUE) }, maker) { list, m -> list.map(m::row) }
                .distinctUntilChanged().flowOn(work).keep(null)

        val shortened = MutableStateFlow(false)

        private val source: Flow<PagingData<Conversation>> = combine(filter, limit) { f, n -> f to n }.flatMapLatest { (f, n) ->
            if (n == null) {
                shortened.value = false
                graph.conversations.paged(if (home) f else f.copy(pinned = false))
            } else combine(graph.conversations.top(f, n + PINNED_MAX + 2), skipped) { list, skip ->
                val rows = list.filterNot(skip::hides)
                shortened.value = rows.size > n
                PagingData.from(rows.take(n), whole)
            }
        }.cachedIn(scope)

        /** Bands and rows. The last step is cached on [work], so the words are written there. */
        val items: Flow<PagingData<ListItem>> = combine(source, maker, skipped) { data, m, skip ->
            data.filter { !skip.hides(it) }.map { ListItem.Row(m.row(it)) }.insertSeparators<ListItem.Row, ListItem> { a, b ->
                if (b == null || !m.prefs.headings || a?.row?.group?.key == b.row.group.key) null else ListItem.Band(b.row.group)
            }
        }.cachedIn(scope + work)

        val picks: StateFlow<Picks?> = picking.flatMapLatest { on ->
            if (!on) flowOf(null) else combine(filter.flatMapLatest { graph.conversations.marks(it) }, skipped, maker) { list, skip, m -> m.picks(list) { it.id in skip.pinned || (!home && it.pinned) } }
        }.distinctUntilChanged().flowOn(work).keep(null)
    }

    /** The row of one chat, for a sheet about it. */
    suspend fun row(id: ConversationId): RowUi? = graph.conversations.conversation(id).first()?.let { c -> maker.value?.row(c) }

    /** Waiting messages, for the Scheduled shortcut. */
    val scheduled = graph.composer.scheduled()

    fun showAll() { showAll.value = true }

    /** A new visit starts with the short list again. */
    fun shorten() { showAll.value = false }

    // ---------- actions ----------

    fun pick(id: ConversationId? = null) { picking.value = true; selection.start(id) }
    fun stopPicking() { selection.stop(); picking.value = false }

    /** Check the whole tab again at the tap, including rows that are not loaded. */
    private suspend fun current(ids: Set<ConversationId>, tab: CategoryId?, shown: SimFilter) =
        if (tab == null) ids else ids intersect graph.conversations.ids(ConversationFilter(category = tab, sim = shown)).first()

    /** Only on the SIM whose list the user sees. */
    fun act(ids: Set<ConversationId>, action: ConversationAction, tab: CategoryId? = null) {
        if (ids.isEmpty()) return
        val shown = sim.value
        val id = ids.singleOrNull()
        val departure = id?.let(departures::get)
        writes.write(onFull = { departure?.reverse() }) {
            val here = current(ids, tab, shown)
            if (here.isEmpty()) return@write
            graph.conversations.apply(here, action, shown)
            if (id != null && departure != null && departures[id] === departure) {
                // Undo can win before Paging has even removed the original row.
                viewModelScope.launch {
                    withTimeoutOrNull(UNDO_WINDOW) {
                        graph.conversations.conversation(id).first { chat ->
                            chat != null && (chat.last != null || chat.draft != null) && chat.folder == com.dhananjaytech.messages.model.Folder.INBOX &&
                                (chat.category == CategoryId.SPAM) == (action == ConversationAction.NOT_SPAM)
                        }
                        if (departures[id] === departure) departure.reverse()
                    }
                }
            }
        }
    }
    fun move(ids: Set<ConversationId>, to: CategoryId, always: Boolean, tab: CategoryId?, moved: () -> Unit) = writes.write {
        val here = current(ids, tab, sim.value)
        if (here.isNotEmpty()) { graph.conversations.move(here, to, always); moved() }
    }

    /** The payment that the newest message of a company is about. Null for all others, and behind a lock. */
    suspend fun payment(row: RowUi): MoneyEntry? = row.messageId?.takeIf { row.split && !row.locked }?.let { id -> withTimeoutOrNull(500) { graph.money.entry(id).first() } }
    fun spend(payment: MoneyEntry, key: String, always: Boolean) = writes.write { graph.money.correct(payment.messageId, Correction(spendCategory = key), always) }

    fun star(row: RowUi) { row.messageId?.let { id -> writes.write { graph.messages.apply(setOf(id), if (row.starred) MessageAction.UNSTAR else MessageAction.STAR) } } }
    fun markAllRead(tab: CategoryId = CategoryId.ALL) {
        allReadAt = android.os.SystemClock.uptimeMillis()
        writes.write { graph.conversations.markAllRead(ConversationFilter(category = tab, sim = sim.value)) }
    }

    /** A muted tab still shows its messages and notifications, without a sound. */
    fun mute(tab: CategoryId, on: Boolean) = change { s ->
        s.copy(notifications = s.notifications.copy(categories = s.notifications.categories + (tab to if (on) NotifyMode.SILENT else NotifyMode.SOUND)))
    }
    fun hideBackupCard() = change { it.copy(backup = it.backup.copy(reminderHidden = true)) }

    /** The dot of a company is gone, so its new message is bold: until it was in view, or, when it matters, until the chat is opened. */
    fun isBold(row: RowUi): Boolean = row.unread > 0 && (!row.company || row.loud || !settings.value.screens.inbox.boldUntilSeen || row.messageId?.value !in memory.seen)
    fun saw(id: MessageId) = memory.see(id)

    fun depart(id: ConversationId, departure: SwipeDeparture) {
        departures[id] = departure
        viewModelScope.launch {
            delay(UNDO_WINDOW)
            departures.remove(id, departure)
        }
    }

    fun takeDeparture(id: ConversationId) = departures.remove(id)

    val places: StateFlow<PlaceCounts> = graph.placeCounts().keep(PlaceCounts())
    fun reveal(id: ConversationId) { revealed = if (id in revealed) revealed - id else revealed + id }

    /** A reminder about a chat. [made] gets its id, for Undo. */
    fun remind(row: RowUi, at: Long, made: (ReminderId) -> Unit) = writes.write {
        made(graph.reminders.save(Reminder(ReminderId(""), ReminderKind.OWN, row.title, at, allDay = false, note = row.snippet.text.take(80).takeIf { !row.locked }, sourceMessageId = row.messageId)))
    }
    fun forget(id: ReminderId) = writes.write { graph.reminders.delete(id) }

    fun choose(filter: SimFilter) = change { it.copy(sims = it.sims.copy(filter = filter)) }
    fun remember(tab: CategoryId) { if (settings.value.tabs.let { it.rememberLast && it.last != tab }) change(tell = false) { it.copy(tabs = it.tabs.copy(last = tab)) } }

    /** The switch in the first band. A tab with a size of its own keeps it to itself. */
    fun setLine(tab: CategoryId, oneLine: Boolean) = change { s ->
        val size = if (oneLine) ListDensity.ONE_LINE else ListDensity.NORMAL
        if (tab in s.tabs.density) s.copy(tabs = s.tabs.copy(density = s.tabs.density + (tab to size))) else s.copy(look = s.look.copy(density = size))
    }

    fun show(kind: HomeSectionKind, on: Boolean, done: () -> Unit = {}) = change(done = done) { s ->
        s.copy(home = s.home.copy(sections = s.home.sections.map { if (it.kind == kind) it.copy(on = on) else it }))
    }

    /** Moves a section past the next one that is on screen, so every press changes what the user sees. */
    fun shift(kind: HomeSectionKind, up: Boolean) {
        val shown = sections.value?.map { it.kind } ?: return
        val at = shown.indexOf(kind)
        val other = shown.getOrNull(if (up) at - 1 else at + 1) ?: return
        change { s ->
            val list = s.home.sections.toMutableList()
            val from = list.indexOfFirst { it.kind == kind }
            if (from < 0) return@change s
            val moved = list.removeAt(from)
            val to = list.indexOfFirst { it.kind == other }
            if (to < 0) return@change s
            list.add(if (up) to else to + 1, moved)
            s.copy(home = s.home.copy(sections = list))
        }
    }

    private fun change(tell: Boolean = true, done: () -> Unit = {}, edit: (AppSettings) -> AppSettings) = writes.write(tell) { graph.settings.update(edit); done() }

    companion object {
        /** A list that is all there. Without this Paging puts no band over the first row. */
        private val whole = LoadState.NotLoading(endOfPaginationReached = true).let { LoadStates(it, it, it) }
        private const val PINNED_MAX = 100
        private const val UNDO_WINDOW = 15_000L
    }
}
