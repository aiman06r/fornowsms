package com.dhananjaytech.messages.inbox

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import com.dhananjaytech.messages.inbox.home.Home
import com.dhananjaytech.messages.inbox.lists.ListKind
import com.dhananjaytech.messages.inbox.lists.ListScreen
import com.dhananjaytech.messages.inbox.row.WithLocks
import com.dhananjaytech.messages.inbox.search.Search
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.ReminderId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/* Public entry points of :feature:inbox. The app's navigation calls these and nothing else from this module. */

/** Where Home can lead. The app decides what each call opens. A null call hides the button for it. */
@Immutable
class InboxNav(
    val openChat: (ConversationId) -> Unit,
    /** The detail screen of one message: code, payment, bill, ticket, parcel or scam warning. */
    val openMessage: (MessageId) -> Unit,
    val openSearch: () -> Unit,
    val newMessage: () -> Unit,
    val openArchive: () -> Unit,
    val openStarred: () -> Unit,
    val openBin: () -> Unit,
    /** Null id = a new reminder. */
    val editReminder: (ReminderId?) -> Unit,
    /** The tabs and categories screen. */
    val openTabs: () -> Unit,
    /** The Home layout screen, for "Edit Home". */
    val openHomeLayout: (() -> Unit)? = null,
    /** The Money tab, for a tap on a balance. */
    val openMoney: (() -> Unit)? = null,
    /** A new reminder about a message, already filled in. Without it "Another time" opens an empty one. */
    val remindAbout: ((MessageId) -> Unit)? = null,
    /** The Backup page. Only with it Home shows "No backup yet" after a week without one. */
    val openBackup: (() -> Unit)? = null,
    /** The finger is on a chat, which can be read before the tap ends. Null: it moves or holds, so nothing opens. */
    val touchChat: (ConversationId?) -> Unit = {},
)

/** For the list screens behind Home. [openChat] with a message id scrolls the chat to that message. */
@Immutable
class ListNav(
    val back: () -> Unit,
    val openChat: (ConversationId, MessageId?) -> Unit,
    /** The other lists, from Search. */
    val openArchive: (() -> Unit)? = null,
    val openStarred: (() -> Unit)? = null,
    val openBin: (() -> Unit)? = null,
    /** As in [InboxNav]. */
    val touchChat: (ConversationId?) -> Unit = {},
)

/**
 * Home: code ticket and other sections, category tabs, the message list, select many. [contentPadding] keeps the list
 * clear of the bottom bar. The round button, the actions of a selection and a second tap on the open tab go through the
 * `LocalDock` around it. [scrollToTop] is the same tap for an app without a dock, which has no round button either. [onScrolled] says true
 * when the user moves down into the list, for a bar that hides.
 */
@Composable
fun InboxScreen(
    graph: AppGraph, nav: InboxNav, modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(), scrollToTop: Flow<Unit> = emptyFlow(), onScrolled: (down: Boolean) -> Unit = {},
) = WithLocks(graph) { Home(graph, nav, modifier, contentPadding, scrollToTop, onScrolled) }

/** Search in all messages, or inside one chat when [inChat] is set. */
@Composable
fun SearchScreen(graph: AppGraph, nav: ListNav, modifier: Modifier = Modifier, inChat: ConversationId? = null) = WithLocks(graph) { Search(graph, nav, modifier, inChat) }

@Composable
fun ArchiveScreen(graph: AppGraph, nav: ListNav, modifier: Modifier = Modifier) = WithLocks(graph) { ListScreen(graph, nav, ListKind.ARCHIVE, modifier) }

@Composable
fun StarredScreen(graph: AppGraph, nav: ListNav, modifier: Modifier = Modifier) = WithLocks(graph) { ListScreen(graph, nav, ListKind.STARRED, modifier) }

@Composable
fun BinScreen(graph: AppGraph, nav: ListNav, modifier: Modifier = Modifier) = WithLocks(graph) { ListScreen(graph, nav, ListKind.BIN, modifier) }
