package com.dhananjaytech.messages

import android.annotation.SuppressLint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.toRoute
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.MessageId

/**
 * One page for each chat. A chat that is open below the present page is shown again and not opened a second time: two pages
 * would each keep what the user writes, and each would bring back or mix what the other one stored.
 */
@Stable
internal class OpenChats(private val nav: NavHostController) {
    // Keep the request with the entry. Asking for the same message twice is two jumps.
    private fun request(page: NavBackStackEntry) = page.savedStateHandle.getStateFlow("chatFocus", page.toRoute<ChatRoute>().focusMessageId to 0)

    @SuppressLint("RestrictedApi")
    private fun page(chat: ConversationId): NavBackStackEntry? =
        nav.currentBackStack.value.lastOrNull { it.destination.hasRoute(ChatRoute::class) && it.toRoute<ChatRoute>().conversationId == chat.value }

    fun isOpen(chat: ConversationId): Boolean = page(chat) != null

    /** Goes back to the page of [chat]. False: it has none. */
    fun backTo(chat: ConversationId, focus: MessageId?): Boolean {
        val page = page(chat) ?: return false
        if (focus != null) page.savedStateHandle["chatFocus"] = focus.value to (request(page).value.second + 1)
        nav.popBackStack(page.toRoute<ChatRoute>(), inclusive = false)
        return true
    }

    @Composable
    fun focus(page: NavBackStackEntry) = remember(page) { request(page) }.collectAsState().value
}

/**
 * The models of all open pages. A lock throws the pages away and these with them. Without that the page of a chat went on
 * listening behind its new page, and put its old words back into the draft.
 */
internal class PageModels : ViewModel(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    fun clear() = viewModelStore.clear()
    override fun onCleared() = clear()
}
