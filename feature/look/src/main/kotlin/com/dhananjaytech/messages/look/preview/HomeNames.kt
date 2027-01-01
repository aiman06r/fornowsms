package com.dhananjaytech.messages.look.preview

import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.HomeSection
import com.dhananjaytech.messages.model.settings.HomeSectionKind

internal val HomeSectionKind.icon: IconRef
    get() = when (this) {
        HomeSectionKind.CODE_TICKET -> LineIcons.Code.ref
        HomeSectionKind.BILLS -> CategoryIcon.Bills.ref
        HomeSectionKind.TRIPS -> CategoryIcon.Travel.ref
        HomeSectionKind.PARCELS -> CategoryIcon.Shopping.ref
        HomeSectionKind.REMINDERS -> TileIcon.DailyReminder.ref
        HomeSectionKind.BALANCES -> TileIcon.AccountsCards.ref
        HomeSectionKind.PINNED -> LineIcons.PinFilled.ref
        HomeSectionKind.UNREAD -> TileIcon.NewSmsAlerts.ref
        HomeSectionKind.SHORTCUTS -> TileIcon.HomeLayout.ref
    }

internal val HomeSectionKind.label: Int
    get() = when (this) {
        HomeSectionKind.CODE_TICKET -> DesignR.string.common_code_ticket
        HomeSectionKind.BILLS -> DesignR.string.common_category_bills
        HomeSectionKind.TRIPS -> DesignR.string.common_trips
        HomeSectionKind.PARCELS -> DesignR.string.common_parcels
        HomeSectionKind.REMINDERS -> DesignR.string.common_reminders
        HomeSectionKind.BALANCES -> DesignR.string.common_balances
        HomeSectionKind.PINNED -> R.string.look_home_pinned
        HomeSectionKind.UNREAD -> DesignR.string.common_unread_messages
        HomeSectionKind.SHORTCUTS -> DesignR.string.common_shortcuts
    }

/** How many things a section can show. */
internal val HomeSectionKind.counts: IntRange
    get() = when (this) {
        HomeSectionKind.PINNED, HomeSectionKind.SHORTCUTS -> 1..8
        HomeSectionKind.UNREAD -> 1..10
        else -> 1..5
    }

/** Home shows a section only when its own switch is on and the setting of its subject does not hide it. */
internal fun AppSettings.homeShows(section: HomeSection): Boolean = section.on && when (section.kind) {
    HomeSectionKind.CODE_TICKET -> otp.codeTicket
    HomeSectionKind.BALANCES -> money.balances
    else -> true
}

/** Switches a section on or off so that Home really follows: both settings of a section go together. */
internal fun AppSettings.showOnHome(kind: HomeSectionKind, on: Boolean): AppSettings = copy(
    home = home.copy(sections = home.sections.map { if (it.kind == kind) it.copy(on = on) else it }),
    otp = if (kind == HomeSectionKind.CODE_TICKET) otp.copy(codeTicket = on) else otp,
    // Off keeps the balances of the Money page.
    money = if (kind == HomeSectionKind.BALANCES && on) money.copy(balances = true) else money,
)

internal val AppSettings.ticketShown: Boolean get() = home.sections.any { it.kind == HomeSectionKind.CODE_TICKET && homeShows(it) }
