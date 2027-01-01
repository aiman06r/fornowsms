package com.dhananjaytech.messages.inbox.row

import androidx.compose.ui.graphics.Color
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.component.OrdersColor
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.initials
import com.dhananjaytech.messages.design.component.personColor
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.icon
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.SmsInsight
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderKind

private val spendKeys = CategoryIcon.entries.map { it.key }.toSet()

private fun spend(key: String?, other: CategoryIcon): CategoryIcon = if (key?.lowercase() in spendKeys) CategoryIcon.of(key) else other

/** People get their face, companies the picture of what the message is about. */
internal fun pictureOf(c: Conversation, tab: Category?): Picture {
    val insight = c.last?.insight
    if (insight?.kind == MessageKind.SCAM) return Picture.Icon(LineIcons.ShieldAlert.ref, TileTint.Red)
    if (c.kind != ConversationKind.COMPANY) {
        return Picture.Person(c.title, c.participants.firstOrNull()?.photoUri.takeIf { c.kind == ConversationKind.PERSON }, c.kind == ConversationKind.GROUP)
    }
    val colour = tab?.let { Color(it.colour) } ?: TileTint.Grey
    val own = insight?.let { iconOf(it) }
    return when {
        // A tab the user made says more than our guess.
        tab?.spendCategory != null || tab?.name != null -> Picture.Icon(tab.icon, colour)
        // The same general picture on many rows would tell nothing, so the company shows its letters.
        own == null -> companyLetters(c.title)?.let { Picture.Letters(it, personColor(c.title)) } ?: Picture.Icon(tab?.icon ?: LineIcons.Message.ref, colour)
        own == LineIcons.Calendar.ref -> Picture.Icon(own, TileTint.Sky)
        own == LineIcons.Wallet.ref -> Picture.Icon(own, TileTint.Teal)
        else -> Picture.Icon(own, (own as? IconRef.Category)?.category?.color ?: colour)
    }
}

/** "Star Health" is SH, "Swiggy" is Sw: one letter alone is the same for too many companies. */
internal fun companyLetters(name: String): String? {
    val words = name.trim().split(' ', '-', '_').filter { it.isNotEmpty() && it.first().isLetter() }
    return when {
        words.isEmpty() -> null
        words.size > 1 -> initials(words[0] + " " + words[1])
        else -> words[0].let { it.substring(0, it.offsetByCodePoints(0, minOf(2, it.codePointCount(0, it.length)))) }.replaceFirstChar { it.uppercase() }
    }
}

private fun iconOf(insight: SmsInsight): IconRef? = when (val d = insight.detail) {
    is Detail.Otp -> LineIcons.Code.ref
    is Detail.Transaction -> spend(d.spendCategory, CategoryIcon.Cash).takeIf { it != CategoryIcon.Other }?.ref
    is Detail.Bill -> spend(d.spendCategory, CategoryIcon.Bills).ref
    is Detail.Trip -> CategoryIcon.Travel.ref
    is Detail.Parcel -> spend(insight.topic, CategoryIcon.Shopping).ref
    is Detail.Offer -> CategoryIcon.GiftsRewards.ref
    // What the user, or else the message, says it is about; then the kind of the date.
    is Detail.Event -> CategoryIcon.find(insight.topic)?.ref ?: when (d.type) {
        Detail.Event.Type.DOCTOR -> CategoryIcon.Health.ref
        Detail.Event.Type.FILM, Detail.Event.Type.SHOW -> CategoryIcon.Entertainment.ref
        // Stored before the engine knew the type. Only a film or a show has seats.
        null -> if (d.seats.isNotEmpty()) CategoryIcon.Entertainment.ref else if (insight.kind == MessageKind.APPOINTMENT) CategoryIcon.Health.ref else LineIcons.Calendar.ref
        else -> LineIcons.Calendar.ref
    }
    is Detail.Balance -> LineIcons.Wallet.ref
    null -> CategoryIcon.find(insight.topic)?.ref
}

/** The same pictures and colours as on Reminders. [orders] is the colour of the Orders tab. */
internal fun Reminder.picture(orders: Color = OrdersColor.Category): Picture.Icon {
    val icon = when (kind) {
        ReminderKind.BILL, ReminderKind.CARD -> spend((detail as? Detail.Bill)?.spendCategory, CategoryIcon.Bills)
        ReminderKind.TRAIN, ReminderKind.FLIGHT, ReminderKind.BUS -> CategoryIcon.Travel
        ReminderKind.FILM -> CategoryIcon.Entertainment
        // A ship has no kind of its own.
        ReminderKind.EVENT -> if (detail is Detail.Trip) CategoryIcon.Travel else return Picture.Icon(LineIcons.Calendar.ref, TileTint.Sky)
        ReminderKind.DOCTOR -> CategoryIcon.Health
        ReminderKind.PARCEL -> return Picture.Icon(CategoryIcon.Shopping.ref, orders)
        ReminderKind.INSURANCE -> CategoryIcon.Insurance
        ReminderKind.CALL_BACK -> return Picture.Icon(LineIcons.Phone.ref, CategoryIcon.Recharge.color)
        ReminderKind.OWN -> if (amount != null) CategoryIcon.Bills else return Picture.Icon(LineIcons.Bell.ref, CategoryIcon.Services.color)
    }
    return Picture.Icon(icon.ref, icon.color)
}
