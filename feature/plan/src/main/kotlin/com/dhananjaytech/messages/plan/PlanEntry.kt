package com.dhananjaytech.messages.plan

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.plan.edit.EditPage
import com.dhananjaytech.messages.plan.money.AccountPage
import com.dhananjaytech.messages.plan.money.MoneyPage
import com.dhananjaytech.messages.plan.money.NotRecognisedPage
import com.dhananjaytech.messages.plan.reminders.RemindersPage

/* Public entry points of :feature:plan (Reminders and Money). Their signatures are final. */

@Immutable
class RemindersNav(
    /** Null = a new reminder. */
    val editReminder: (ReminderId?) -> Unit,
    /** The message a reminder came from. */
    val openMessage: (MessageId) -> Unit,
    /** Opens a new SMS with this text; the user chooses the contact and presses Send. Null hides "Send my ticket" and "Send to…". */
    val sendText: ((String) -> Unit)? = null,
)

@Immutable
class MoneyNav(
    val openAccount: (AccountId) -> Unit,
    val openMessage: (MessageId) -> Unit,
    val openNotRecognised: () -> Unit,
    /** The line at the bottom: opens SpendSense Pro's Play page. */
    val openSpendSense: () -> Unit,
    /** The row "To pay". Null = it cannot be tapped. */
    val openReminders: (() -> Unit)? = null,
)

@Composable
fun RemindersScreen(
    graph: AppGraph, nav: RemindersNav, modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(),
    onScrolled: (down: Boolean) -> Unit = {},
) = RemindersPage(graph, nav, modifier, contentPadding, onScrolled)

/** Add or edit. Both ids null = an empty new reminder; [fromMessage] = a new reminder filled from that message. [openMessage] opens the SMS that stands on it. */
@Composable
fun ReminderEditScreen(
    graph: AppGraph, back: () -> Unit, modifier: Modifier = Modifier, reminderId: ReminderId? = null, fromMessage: MessageId? = null, openMessage: ((MessageId) -> Unit)? = null,
) = EditPage(graph, back, modifier, reminderId, fromMessage, openMessage)

@Composable
fun MoneyScreen(
    graph: AppGraph, nav: MoneyNav, modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(),
    onScrolled: (down: Boolean) -> Unit = {},
) = MoneyPage(graph, nav, modifier, contentPadding, onScrolled)

@Composable
fun AccountScreen(graph: AppGraph, accountId: AccountId, back: () -> Unit, openMessage: (MessageId) -> Unit, modifier: Modifier = Modifier) =
    AccountPage(graph, accountId, back, openMessage, modifier)

@Composable
fun NotRecognisedScreen(graph: AppGraph, back: () -> Unit, openMessage: (MessageId) -> Unit, modifier: Modifier = Modifier) =
    NotRecognisedPage(graph, back, openMessage, modifier)
