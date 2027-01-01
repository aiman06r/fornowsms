package com.dhananjaytech.messages

import kotlinx.serialization.Serializable

/*
 * Every screen the navigation can open. Ids travel as plain strings.
 * The four *Tab routes are the bottom bar; everything else opens on top of it.
 */
@Serializable data object MessagesTab
@Serializable data object RemindersTab
@Serializable data object MoneyTab
@Serializable data object SettingsTab

@Serializable data class ChatRoute(val conversationId: String, val focusMessageId: String? = null)
/** [to] holds numbers separated by commas, [under] the names of the locks that [body] comes from. */
@Serializable data class NewMessageRoute(val to: String = "", val body: String = "", val under: String = "")
@Serializable data class MessageDetailRoute(val messageId: String)
@Serializable data class SearchRoute(val inConversationId: String? = null)
@Serializable data object ArchiveRoute
@Serializable data object StarredRoute
@Serializable data object BinRoute

@Serializable data class ReminderEditRoute(val reminderId: String? = null, val fromMessageId: String? = null)
@Serializable data class AccountRoute(val accountId: String)
@Serializable data object NotRecognisedRoute

/** [text] = open on the tab "Text" (the row "Text size" of Settings). */
@Serializable data class LookRoute(val text: Boolean = false)
@Serializable data class ChatLookRoute(val conversationId: String)
@Serializable data object TabsRoute
@Serializable data class CategoryRoute(val categoryId: String? = null)
@Serializable data object DualSimRoute
@Serializable data object HomeLayoutRoute
@Serializable data object DeveloperOptionsRoute

@Serializable data object NotificationsRoute
@Serializable data object SwipesRoute
@Serializable data object CleanUpRoute
@Serializable data object BlockedRoute
@Serializable data object LanguageRoute
@Serializable data object LockRoute
@Serializable data object BackupRoute
@Serializable data object HealthRoute
@Serializable data object AboutRoute
@Serializable data object SendingRoute
@Serializable data object MovingRoute
