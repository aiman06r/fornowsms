package com.dhananjaytech.messages.look.screen

import androidx.annotation.StringRes
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.look.preview.showOnHome
import com.dhananjaytech.messages.look.preview.ticketShown
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.HomeSectionKind

/** A group of Developer Options. [reset] takes the group's values from other settings and leaves everything else. */
internal enum class DevGroup(@param:StringRes val title: Int, val reset: AppSettings.(from: AppSettings) -> AppSettings) {
    TICKET(DesignR.string.common_code_ticket, { from ->
        showOnHome(HomeSectionKind.CODE_TICKET, from.ticketShown).copy(look = look.copy(ticketStyle = from.look.ticketStyle), otp = otp.copy(
            codeTicket = from.ticketShown, hideInList = from.otp.hideInList, grouping = from.otp.grouping, ticketMinutes = from.otp.ticketMinutes,
        ))
    }),
    CARDS(R.string.look_dev_cards, { from -> copy(look = look.copy(cardStyle = from.look.cardStyle, cardCorner = from.look.cardCorner)) }),
    ROWS(R.string.look_dev_rows, { from ->
        val f = from.screens.inbox
        copy(
            look = look.copy(avatarShape = from.look.avatarShape, previewLines = from.look.previewLines, pictures = from.look.pictures),
            language = language.copy(use24Hour = from.language.use24Hour),
            screens = screens.copy(inbox = screens.inbox.copy(rowFacts = f.rowFacts, time = f.time, simMark = f.simMark, senderId = f.senderId, relativeTime = f.relativeTime)),
        )
    }),
    INBOX(R.string.look_dev_inbox, { from ->
        val f = from.screens.inbox
        copy(screens = screens.copy(inbox = screens.inbox.copy(
            tabStyle = f.tabStyle, unreadCountOnTabs = f.unreadCountOnTabs, dayHeadings = f.dayHeadings, newMessageButton = f.newMessageButton,
            tabsAtBottom = f.tabsAtBottom, buttonSide = f.buttonSide, searchInHeader = f.searchInHeader,
        )))
    }),
    BAR(R.string.look_bottom_bar, { from -> copy(look = look.copy(glass = from.look.glass), screens = screens.copy(bottomBar = from.screens.bottomBar)) }),
    CHAT(R.string.look_dev_chat, { from -> copy(screens = screens.copy(chat = from.screens.chat)) }),
    PLAN(DesignR.string.common_reminders, { from -> copy(screens = screens.copy(plan = from.screens.plan)) }),
    MOTION(R.string.look_motion, { from -> copy(look = look.copy(motion = from.look.motion, haptics = from.look.haptics)) }),
    TESTING(R.string.look_dev_testing, { from -> copy(developer = from.developer.copy(shown = developer.shown)) });

    fun changed(settings: AppSettings) = settings.reset(AppSettings()) != settings
}
