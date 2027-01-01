package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.settings.HomeSection

/**
 * One section of Home with its data, in the order and size the user chose in Home layout.
 * Sections that are switched off or empty are not in the list.
 */
sealed interface HomeContent {
    val section: HomeSection

    /** The code ticket: the newest code that has not expired. */
    data class Code(override val section: HomeSection, val message: Message, val otp: Detail.Otp, val senderTitle: String) : HomeContent
    data class Bills(override val section: HomeSection, val items: List<Reminder>) : HomeContent
    data class Trips(override val section: HomeSection, val items: List<Reminder>) : HomeContent
    data class Parcels(override val section: HomeSection, val items: List<Reminder>) : HomeContent
    data class Reminders(override val section: HomeSection, val items: List<Reminder>) : HomeContent
    data class Balances(override val section: HomeSection, val items: List<MoneyAccount>) : HomeContent
    data class Pinned(override val section: HomeSection, val items: List<Conversation>) : HomeContent
    data class Unread(override val section: HomeSection, val items: List<Conversation>, val total: Int) : HomeContent
    data class Shortcuts(override val section: HomeSection, val items: List<HomeShortcut>) : HomeContent
}

enum class HomeShortcut { STARRED, ARCHIVE, BIN, SCHEDULED, NEW_MESSAGE, SEARCH, NEW_REMINDER, MARK_ALL_READ }
