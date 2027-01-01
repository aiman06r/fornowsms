package com.dhananjaytech.messages.model.settings

import com.dhananjaytech.messages.model.Argb
import kotlinx.serialization.Serializable

@Serializable
enum class HomeSectionKind { CODE_TICKET, BILLS, TRIPS, PARCELS, REMINDERS, BALANCES, PINNED, UNREAD, SHORTCUTS }

@Serializable
enum class SectionSize { SMALL, MEDIUM, LARGE }

@Serializable
data class HomeSection(
    val kind: HomeSectionKind,
    val on: Boolean = true,
    val size: SectionSize = SectionSize.MEDIUM,
    /** How many items it shows at most. */
    val count: Int = 3,
    /** The user's own heading. Null = the normal name of the section. */
    val title: String? = null,
    /** Null = the colour of the look. */
    val colour: Argb? = null,
)

/** What Home shows above the message list. The list order is the order on screen. Developer Options edits it. */
@Serializable
data class HomeLayoutSettings(
    val sections: List<HomeSection> = listOf(
        HomeSection(HomeSectionKind.CODE_TICKET, size = SectionSize.MEDIUM, count = 1),
        HomeSection(HomeSectionKind.BILLS, count = 2),
        HomeSection(HomeSectionKind.TRIPS, count = 1),
        HomeSection(HomeSectionKind.PARCELS, count = 1),
        HomeSection(HomeSectionKind.PINNED, size = SectionSize.MEDIUM, count = 6),
        HomeSection(HomeSectionKind.REMINDERS, on = false),
        HomeSection(HomeSectionKind.BALANCES, on = false),
        HomeSection(HomeSectionKind.UNREAD, on = false, count = 5),
        HomeSection(HomeSectionKind.SHORTCUTS, on = false, size = SectionSize.SMALL, count = 4),
    ),
    /** Sections side by side in one row that scrolls, instead of one below the other. */
    val sectionsInOneRow: Boolean = true,
    /** Cards side by side when the sections stand below each other: 1 or 2. */
    val columns: Int = 1,
) {
    /** A kind added in a later app version is missing from an old file: it is added at the end, switched off. */
    fun complete(): HomeLayoutSettings {
        val missing = HomeSectionKind.entries.filter { kind -> sections.none { it.kind == kind } }
        return if (missing.isEmpty()) this else copy(sections = sections + missing.map { HomeSection(it, on = false) })
    }
}

@Serializable
enum class TabStyle { TEXT, ICON, ICON_AND_TEXT }

@Serializable
data class InboxOptions(
    /** Today / Yesterday headings in the list. */
    val dayHeadings: Boolean = true,
    val tabStyle: TabStyle = TabStyle.ICON_AND_TEXT,
    val unreadCountOnTabs: Boolean = true,
    /** The small SIM mark on each row (only with two SIMs). */
    val simMark: Boolean = true,
    /** The raw sender ID under a company's name. */
    val senderId: Boolean = false,
    /** Amount, code or due date at the right of a row. */
    val rowFacts: Boolean = true,
    val newMessageButton: Boolean = true,
    /** The time at the right of a row. */
    val time: Boolean = true,
    /** Messages on Home before "Show all". Null = all. */
    val maxRows: Int? = null,
    /** The category tabs lie above the bottom bar instead of under the heading. */
    val tabsAtBottom: Boolean = false,
    /** The side of the new-message button. END = right in English. */
    val buttonSide: Side = Side.END,
    val searchInHeader: Boolean = true,
    /** "5 min" instead of "9:41". */
    val relativeTime: Boolean = false,
    /** A company's row is bold only until it was in view for two seconds. Off = bold until the chat is opened. */
    val boldUntilSeen: Boolean = true,
    /** The whole name of the SIM in a row, in place of the small mark with its first letter. */
    val simNames: Boolean = false,
)

@Serializable
enum class Side { START, END }

@Serializable
data class ChatOptions(
    val readyReplies: Boolean = true,
    /** "Remind me at…" under a message that names a time. */
    val remindSuggestion: Boolean = true,
    val simOnBubble: Boolean = true,
    val timeOnEveryBubble: Boolean = false,
    val pinchToZoom: Boolean = true,
    /** Enter sends; off = Enter makes a new line. */
    val enterSends: Boolean = false,
    val linkPreviewWarning: Boolean = true,
    /** Widest bubble as a part of the screen width: 0.6 to 0.9. */
    val bubbleWidth: Float = 0.78f,
    /** Space between two bubbles in dp. */
    val bubbleGap: Int = 4,
    /** Several pictures in one message show as one grid. */
    val groupPictures: Boolean = true,
)

@Serializable
data class PlanOptions(
    val dateStrip: Boolean = true,
    val showTrips: Boolean = true,
    val showParcels: Boolean = true,
)

@Serializable
data class BottomBarOptions(
    val labels: Boolean = true,
    /** The bar hides while the list scrolls down. */
    val hideOnScroll: Boolean = false,
    val unreadBadge: Boolean = true,
    /** Height of the bar in dp: 54 to 76. */
    val height: Int = 60,
)

/** Options of single screens. Developer Options shows them all. */
@Serializable
data class ScreenOptions(
    val inbox: InboxOptions = InboxOptions(),
    val chat: ChatOptions = ChatOptions(),
    val plan: PlanOptions = PlanOptions(),
    val bottomBar: BottomBarOptions = BottomBarOptions(),
)
