package com.dhananjaytech.messages.design.icon

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.dhananjaytech.messages.design.R
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId

// One name, icon and colour for a category on every screen, in notifications and in widgets.

/** The user's own name, or the translated one. */
@Composable
@ReadOnlyComposable
fun Category.label(): String = name ?: when (id) {
    CategoryId.ALL -> stringResource(R.string.common_all)
    CategoryId.PERSONAL -> stringResource(R.string.common_category_personal)
    CategoryId.MONEY -> stringResource(R.string.common_category_transactions)
    CategoryId.OTP -> stringResource(R.string.common_category_otp)
    CategoryId.BILLS -> stringResource(R.string.common_category_bills)
    CategoryId.TRAVEL -> stringResource(R.string.common_category_travel)
    CategoryId.ORDERS -> stringResource(R.string.common_category_orders)
    CategoryId.OFFERS -> stringResource(R.string.common_category_offers)
    CategoryId.SPAM -> stringResource(R.string.common_category_spam)
    CategoryId.SERVICES -> stringResource(R.string.common_category_services)
    else -> spendIcon(spendCategory ?: iconKey)?.let { stringResource(it.label) } ?: iconKey
}

val Category.icon: IconRef get() = categoryIcon(iconKey)

/** The user can change the colour of every category, so it is always the saved one. */
val Category.color: Color get() = Color(colour)

/** The icon that a saved key stands for: a built-in tab, a SpendSense category or a line icon. */
fun categoryIcon(key: String): IconRef = when (key) {
    "all" -> TileIcon.SmsInbox.ref
    "personal" -> LineIcons.User.ref
    "money" -> CategoryIcon.Cash.ref
    "otp" -> LineIcons.Code.ref
    "bills" -> CategoryIcon.Bills.ref
    "travel" -> CategoryIcon.Travel.ref
    "orders" -> CategoryIcon.Shopping.ref
    "offers" -> CategoryIcon.GiftsRewards.ref
    "spam" -> LineIcons.ShieldAlert.ref
    else -> spendIcon(key)?.ref ?: IconRef.of(key)
}

/** SpendSense's picture for a payment, also for the words that the reading engine uses. Null = no such category. */
fun spendIcon(key: String?): CategoryIcon? = when (val plain = key?.lowercase()?.replace('_', ' ')) {
    null -> null
    "transport", "cab" -> CategoryIcon.Taxi
    "credit card bill", "credit card", "card" -> CategoryIcon.Bills
    else -> CategoryIcon.find(plain)
}

/** The line icon nearest to a category's picture, for users who chose thin lines. */
val CategoryIcon.line: ImageVector
    get() = when (this) {
        CategoryIcon.Food, CategoryIcon.Coffee -> LineIcons.Bowl
        CategoryIcon.Travel -> LineIcons.Plane
        CategoryIcon.Fuel, CategoryIcon.Taxi -> LineIcons.Car
        CategoryIcon.Bills, CategoryIcon.Taxes -> LineIcons.Bill
        CategoryIcon.Electricity -> LineIcons.Bolt
        CategoryIcon.Education -> LineIcons.Cap
        CategoryIcon.Health, CategoryIcon.Medical, CategoryIcon.Fitness, CategoryIcon.PersonalCare, CategoryIcon.Donations, CategoryIcon.Pets -> LineIcons.Health
        CategoryIcon.Entertainment -> LineIcons.Film
        CategoryIcon.Shopping, CategoryIcon.Groceries, CategoryIcon.Clothing -> LineIcons.Basket
        CategoryIcon.Recharge, CategoryIcon.Electronics -> LineIcons.SaveToPhone
        CategoryIcon.Internet -> LineIcons.Globe
        CategoryIcon.Upi, CategoryIcon.Transfer -> LineIcons.Swap
        CategoryIcon.EmiLoan, CategoryIcon.Subscriptions -> LineIcons.Card
        CategoryIcon.Rent, CategoryIcon.Household -> LineIcons.Home
        CategoryIcon.Insurance -> LineIcons.ShieldCheck
        CategoryIcon.Salary, CategoryIcon.Business, CategoryIcon.PartTimeWork, CategoryIcon.Services -> LineIcons.Work
        CategoryIcon.SipInvestment, CategoryIcon.Interest -> LineIcons.Chart
        CategoryIcon.Refund, CategoryIcon.Cashback -> LineIcons.Reset
        CategoryIcon.Cash, CategoryIcon.Commission, CategoryIcon.Gold -> LineIcons.Rupee
        CategoryIcon.GiftsRewards, CategoryIcon.Kids, CategoryIcon.Sports -> LineIcons.Star
        CategoryIcon.Gas, CategoryIcon.Repairs -> LineIcons.Gear
        CategoryIcon.Other -> LineIcons.Tag
    }

/** Most tiles belong to settings pages and stay as they are; two of them also stand for a tab. */
internal val TileIcon.line: ImageVector?
    get() = when (this) {
        TileIcon.PrivacyLock -> LineIcons.Lock
        TileIcon.SmsInbox -> LineIcons.Message
        else -> null
    }
