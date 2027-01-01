package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.model.settings.LookSettings

/**
 * Everything a screen may use. Made once in the app (the real one) or in a test (FakeAppGraph) and passed
 * by hand to each screen's entry composable. No Hilt, no global state.
 */
interface AppGraph {
    val clock: AppClock
    val settings: SettingsRepository
    val conversations: ConversationRepository
    val messages: MessageRepository
    val composer: ComposerRepository
    val sims: SimRepository
    val categories: CategoryRepository
    val home: HomeRepository
    val reminders: ReminderRepository
    val ignored: IgnoredRepository
    val money: MoneyRepository
    val search: SearchRepository
    val spam: SpamRepository
    val cleanUp: CleanUpRepository
    val contacts: ContactRepository
    val backup: BackupRepository
    val lock: LockRepository
    val system: SystemRepository
    val undo: UndoRepository
}

suspend fun SettingsRepository.updateLook(change: (LookSettings) -> LookSettings) =
    update { it.copy(look = change(it.look)) }

/** Changes one chat's own choices. A chat whose choices are all "same as app" is removed from the map. */
suspend fun SettingsRepository.updateChat(id: ConversationId, change: (ChatOverrides) -> ChatOverrides) = update {
    val next = change(it.chats[id] ?: ChatOverrides())
    it.copy(chats = if (next == ChatOverrides()) it.chats - id else it.chats + (id to next))
}

fun AppSettings.chat(id: ConversationId): ChatOverrides = chats[id] ?: ChatOverrides()
