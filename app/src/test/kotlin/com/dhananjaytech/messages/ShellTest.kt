package com.dhananjaytech.messages

import com.dhananjaytech.messages.model.settings.BottomTab
import org.junit.Assert.assertEquals
import org.junit.Test

class ShellTest {
    @Test
    fun theBarKeepsTheUsersOrder() {
        assertEquals(listOf(BottomTab.MONEY, BottomTab.MESSAGES, BottomTab.SETTINGS), shownTabs(listOf(BottomTab.MONEY, BottomTab.MESSAGES, BottomTab.SETTINGS)))
    }

    @Test
    fun messagesAndSettingsCannotBeHidden() {
        assertEquals(listOf(BottomTab.MESSAGES, BottomTab.SETTINGS), shownTabs(emptyList()))
        assertEquals(listOf(BottomTab.MESSAGES, BottomTab.REMINDERS, BottomTab.SETTINGS), shownTabs(listOf(BottomTab.REMINDERS, BottomTab.REMINDERS)))
    }

    @Test
    fun theOverlayShowsTheShortScreenName() {
        assertEquals("ChatRoute", screenName("com.dhananjaytech.messages.ChatRoute/{conversationId}?focusMessageId={focusMessageId}"))
        assertEquals("MessagesTab", screenName("com.dhananjaytech.messages.MessagesTab"))
        assertEquals("-", screenName(null))
    }
}
