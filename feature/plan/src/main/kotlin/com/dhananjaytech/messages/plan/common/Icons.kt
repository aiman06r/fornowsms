package com.dhananjaytech.messages.plan.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.component.OrdersColor
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.color
import com.dhananjaytech.messages.design.icon.spendIcon
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderKind

internal fun Detail.Trip.Mode.icon(): ImageVector = when (this) {
    Detail.Trip.Mode.TRAIN, Detail.Trip.Mode.METRO -> LineIcons.Train
    Detail.Trip.Mode.FLIGHT -> LineIcons.Plane
    Detail.Trip.Mode.BUS -> LineIcons.Bus
    Detail.Trip.Mode.CAB -> LineIcons.Car
    Detail.Trip.Mode.SHIP -> LineIcons.Ship
}

/** The picture of a reminder: a bill has its spending category, everything else its kind. */
internal fun Reminder.icon(): IconRef = when (kind) {
    ReminderKind.BILL, ReminderKind.CARD -> (spendIcon((detail as? Detail.Bill)?.spendCategory) ?: CategoryIcon.Bills).ref
    ReminderKind.TRAIN, ReminderKind.FLIGHT, ReminderKind.BUS -> CategoryIcon.Travel.ref
    ReminderKind.FILM -> CategoryIcon.Entertainment.ref
    // A ship has no kind of its own. Everything else is a meeting, a drill, a visit; :feature:inbox shows the same calendar.
    ReminderKind.EVENT -> if (detail is Detail.Trip) CategoryIcon.Travel.ref else LineIcons.Calendar.ref
    ReminderKind.DOCTOR -> CategoryIcon.Health.ref
    ReminderKind.PARCEL -> CategoryIcon.Shopping.ref
    ReminderKind.INSURANCE -> CategoryIcon.Insurance.ref
    ReminderKind.CALL_BACK -> LineIcons.Phone.ref
    ReminderKind.OWN -> when {
        title.contains("insur", ignoreCase = true) -> CategoryIcon.Insurance.ref
        Regex("\\brent\\b", RegexOption.IGNORE_CASE).containsMatchIn(title) -> CategoryIcon.Rent.ref
        amount != null -> CategoryIcon.Bills.ref
        else -> CategoryIcon.Services.ref
    }
}

/** The colours of reminders. Bills, trips and parcels follow the colour the user gave to that tab. */
@Immutable
class KindColours(private val bills: Color, private val travel: Color, private val orders: Color, private val own: () -> Color) {
    fun of(kind: ReminderKind): Color = when (kind) {
        ReminderKind.BILL, ReminderKind.CARD, ReminderKind.INSURANCE -> bills
        ReminderKind.TRAIN, ReminderKind.FLIGHT, ReminderKind.BUS -> travel
        ReminderKind.PARCEL -> orders
        ReminderKind.FILM -> TileTint.Pink
        ReminderKind.EVENT -> TileTint.Sky
        ReminderKind.DOCTOR -> TileTint.Blue
        ReminderKind.OWN, ReminderKind.CALL_BACK -> own()
    }
}

@Composable
internal fun kindColours(categories: List<Category>): KindColours {
    val colors = AppTheme.colors
    return remember(categories, colors) {
        fun of(id: CategoryId, other: Color) = categories.firstOrNull { it.id == id }?.color ?: other
        KindColours(of(CategoryId.BILLS, CategoryIcon.Bills.color), of(CategoryId.TRAVEL, CategoryIcon.Travel.color), of(CategoryId.ORDERS, OrdersColor.Category)) { colors.accentTone }
    }
}

/** SpendSense's picture for a payment. */
internal fun spendPicture(key: String): CategoryIcon = spendIcon(key) ?: CategoryIcon.Other
