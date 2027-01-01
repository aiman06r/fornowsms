package com.dhananjaytech.messages.inbox.row

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.inbox.home.CardUi
import com.dhananjaytech.messages.inbox.home.CardsUi
import com.dhananjaytech.messages.inbox.home.PinnedUi
import com.dhananjaytech.messages.inbox.home.SectionUi
import com.dhananjaytech.messages.inbox.home.ShortcutsUi
import com.dhananjaytech.messages.inbox.home.TicketUi
import com.dhananjaytech.messages.inbox.home.TripTicketUi
import com.dhananjaytech.messages.inbox.home.UnreadUi
import com.dhananjaytech.messages.inbox.search.HitUi
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.isMoney
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** The locks that are closed now. Rows are made in the background with their words; what a lock hides is taken out here, when they are drawn. */
@Immutable
internal data class Locks(val app: Boolean = false, val money: Boolean = false, val chats: Set<ConversationId> = emptySet(), val word: String = "") {
    fun hides(chat: ConversationId, money: Boolean) = chat in chats || (this.money && money)

    /** A locked chat keeps its name, so it can be found and opened. Nothing of its messages is left, not even their picture. */
    fun row(row: RowUi): RowUi = when {
        hides(row.id, row.money) -> row.copy(
            snippet = AnnotatedString(word), fact = null, brief = null, picture = row.picture.locked(), spoken = spoken(row.title, row.time), locked = true, quiet = null, spokenOld = null,
        )
        money -> row.quiet ?: row
        else -> row
    }

    fun hit(hit: HitUi): HitUi = when {
        hides(hit.chat, hit.money) -> hit.copy(text = word, matches = emptyList(), picture = hit.picture.locked(), spoken = spoken(hit.title, hit.time), quiet = null)
        money && hit.quiet != null -> hit.copy(text = hit.quiet, matches = emptyList(), spoken = spoken(hit.title, hit.time, hit.quiet), quiet = null)
        else -> hit
    }

    fun text(message: Message, maker: RowMaker): String =
        if (hides(message.conversationId, message.isMoney)) word else maker.plain(message.body, message.insight?.detail, maker.prefs.hideAmounts || money)

    fun sections(list: List<SectionUi>): List<SectionUi> = if (!money && chats.isEmpty()) list else list.mapNotNull { section ->
        when (section) {
            is TicketUi -> if (section.chat in chats) null else if (money) section.copy(purpose = AnnotatedString(section.quiet)) else section
            is TripTicketUi -> section.takeIf { chats.isEmpty() || (it.chat != null && it.chat !in chats) }
            is CardsUi -> if (money && section.kind == HomeSectionKind.BALANCES) null else section.cards.mapNotNull(::card).let { cards -> if (cards.isEmpty()) null else section.copy(cards = cards) }
            is PinnedUi -> section.copy(rows = section.rows.map(::row))
            is UnreadUi -> section.copy(rows = section.rows.map(::row))
            is ShortcutsUi -> section
        }
    }

    /** A card whose chat is not known goes too: its message may be from a locked chat. */
    private fun card(card: CardUi): CardUi? = when {
        chats.isNotEmpty() && card.message != null && (card.chat == null || card.chat in chats) -> null
        money -> card.quiet?.copy(leaving = card.leaving) ?: card
        else -> card
    }

    private fun Picture.locked(): Picture = if (this is Picture.Person) this else Picture.Icon(LineIcons.Lock.ref, TileTint.Grey)
    private fun spoken(title: String, time: String, text: String = word) = listOf(title, text, time).filter { it.isNotEmpty() }.joinToString(", ")

    /** True when a page that was made for [shown] shows nothing that is locked now. */
    fun coveredBy(shown: Locks) = !app && (!money || shown.money) && shown.chats.containsAll(chats)
}

/** A payment or a balance is Money as a whole. A bill keeps its day; only its amount goes, as on the Reminders page. */
internal val Message.isMoney: Boolean get() = insight?.isMoney == true

internal val LocalLocks = staticCompositionLocalOf { Locks() }

private fun LockSettings.closed(app: Boolean, money: Boolean, chats: Boolean, word: String = "") = Locks(
    locks(LockScope.WHOLE_APP) && !app, locks(LockScope.MONEY) && !money, if (locks(LockScope.CHOSEN_CHATS) && !chats) this.chats else emptySet(), word,
)

internal fun AppGraph.locksNow(): Locks =
    settings.settings.value.lock.closed(lock.unlocked(LockScope.WHOLE_APP).value, lock.unlocked(LockScope.MONEY).value, lock.unlocked(LockScope.CHOSEN_CHATS).value)

internal fun AppGraph.locks(): Flow<Locks> =
    combine(settings.settings, lock.unlocked(LockScope.WHOLE_APP), lock.unlocked(LockScope.MONEY), lock.unlocked(LockScope.CHOSEN_CHATS)) { s, app, money, chats -> s.lock.closed(app, money, chats) }.distinctUntilChanged()

/** Around every page of this module. Nothing is there while the whole app is locked; the other locks go to [LocalLocks]. */
@Composable
internal fun WithLocks(graph: AppGraph, content: @Composable () -> Unit) {
    // Not collectAsStateWithLifecycle: a lock often closes while the app is away, and the first frame after that must know it.
    val settings by graph.settings.settings.collectAsState()
    val app by remember(graph) { graph.lock.unlocked(LockScope.WHOLE_APP) }.collectAsState()
    val money by remember(graph) { graph.lock.unlocked(LockScope.MONEY) }.collectAsState()
    val chats by remember(graph) { graph.lock.unlocked(LockScope.CHOSEN_CHATS) }.collectAsState()
    val word = stringResource(DesignR.string.common_locked)
    val lock = settings.lock
    val locks = remember(lock, app, money, chats, word) { lock.closed(app, money, chats, word) }
    if (locks.app) return
    CompositionLocalProvider(LocalLocks provides locks) {
        // Even a frame that is drawn again before the words have changed shows nothing.
        Box(Modifier.drawWithContent { if (graph.locksNow().coveredBy(locks)) drawContent() }, propagateMinConstraints = true) { content() }
    }
}
