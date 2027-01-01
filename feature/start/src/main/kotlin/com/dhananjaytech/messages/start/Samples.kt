package com.dhananjaytech.messages.start

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.component.Money
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.model.CategoryId

// Everything first start shows before the real messages are read. All of it is invented.

internal class Pocket(@param:StringRes val label: Int, val icon: IconRef, val color: Color, @param:StringRes val fact: Int = 0)

internal val WelcomePockets = listOf(
    Pocket(DesignR.string.common_category_transactions, CategoryIcon.Groceries.ref, CategoryIcon.Groceries.color, R.string.start_fact_paid),
    Pocket(DesignR.string.common_category_bills, CategoryIcon.Electricity.ref, CategoryIcon.Electricity.color, R.string.start_fact_due),
    Pocket(DesignR.string.common_category_travel, CategoryIcon.Travel.ref, CategoryIcon.Travel.color, R.string.start_fact_train),
    Pocket(DesignR.string.common_category_orders, CategoryIcon.Shopping.ref, CategoryIcon.Shopping.color, R.string.start_fact_order),
    Pocket(DesignR.string.common_category_offers, CategoryIcon.GiftsRewards.ref, CategoryIcon.GiftsRewards.color, R.string.start_fact_offer),
    Pocket(R.string.start_tab_school, CategoryIcon.Education.ref, CategoryIcon.Education.color, R.string.start_fact_school),
)

/** The pockets that fill with the real counts while the old messages are read. */
internal val ImportPockets = listOf(
    CategoryId.MONEY to Pocket(DesignR.string.common_category_transactions, CategoryIcon.Groceries.ref, CategoryIcon.Groceries.color),
    CategoryId.BILLS to Pocket(DesignR.string.common_category_bills, CategoryIcon.Electricity.ref, CategoryIcon.Electricity.color),
    CategoryId.TRAVEL to Pocket(DesignR.string.common_category_travel, CategoryIcon.Travel.ref, CategoryIcon.Travel.color),
    CategoryId.ORDERS to Pocket(DesignR.string.common_category_orders, CategoryIcon.Shopping.ref, CategoryIcon.Shopping.color),
    CategoryId.OFFERS to Pocket(DesignR.string.common_category_offers, CategoryIcon.GiftsRewards.ref, CategoryIcon.GiftsRewards.color),
    CategoryId.PERSONAL to Pocket(DesignR.string.common_category_personal, LineIcons.User.ref, CategoryIcon.Transfer.color),
)

/**
 * A raw message that flies into a pocket. [x] and [y] are where it lies at first, as shares of the free room on the
 * stage; [turn] is its tilt in degrees; [start] is when it leaves, in milliseconds.
 *
 * [fact] marks the message that the fact on its pocket is read from. It is the last one into its pocket, and the fact
 * comes up when it lands: a salary never brings up a debit.
 */
internal class Slip(
    @param:StringRes val sender: Int,
    @param:StringRes val text: Int,
    val pocket: Int,
    val x: Float,
    val y: Float,
    val turn: Float,
    val start: Float,
    val fact: Boolean = false,
)

internal val Slips = listOf(
    Slip(R.string.start_raw_bank_sender, R.string.start_raw_bank, 0, 0.04f, 0.09f, -9f, 325f, fact = true),
    Slip(R.string.start_raw_power_sender, R.string.start_raw_power, 1, 0.92f, 0.01f, 7f, 455f, fact = true),
    Slip(R.string.start_raw_train_sender, R.string.start_raw_train, 2, 0.44f, 0.28f, -4f, 130f, fact = true),
    Slip(R.string.start_raw_food_sender, R.string.start_raw_food, 4, 1f, 0.41f, 10f, 195f, fact = true),
    Slip(R.string.start_raw_order_sender, R.string.start_raw_order, 3, 0f, 0.56f, 6f, 260f, fact = true),
    Slip(R.string.start_raw_salary_sender, R.string.start_raw_salary, 0, 0.76f, 0.71f, -7f, 0f),
    Slip(R.string.start_raw_school_sender, R.string.start_raw_school, 5, 0.12f, 0.88f, -11f, 390f, fact = true),
    Slip(R.string.start_raw_card_sender, R.string.start_raw_card, 1, 0.92f, 1f, 5f, 65f),
)

/** The debit whose amount is the fact on the Transactions pocket. A green mark follows it there. */
internal val DebitSlip = Slips.first { it.fact && it.pocket == 0 }

/** One line of page 2: the raw message below the seam and what the app makes of it above. */
internal class SortedRow(
    @param:StringRes val sender: Int,
    @param:StringRes val raw: Int,
    val icon: CategoryIcon,
    @param:StringRes val name: Int,
    @param:StringRes val fact: Int,
    val money: Money = Money.Plain,
)

internal val SortedRows = listOf(
    SortedRow(R.string.start_raw_bank_sender, R.string.start_raw_bank, CategoryIcon.Groceries, R.string.start_sorted_shop, R.string.start_fact_paid, Money.Out),
    SortedRow(R.string.start_raw_power_sender, R.string.start_raw_power, CategoryIcon.Electricity, R.string.start_sorted_power, R.string.start_sorted_power_fact),
    SortedRow(R.string.start_raw_train_sender, R.string.start_raw_train, CategoryIcon.Travel, R.string.start_sorted_train, R.string.start_fact_train),
    SortedRow(R.string.start_raw_order_sender, R.string.start_raw_order, CategoryIcon.Shopping, R.string.start_sorted_order, R.string.start_fact_order),
    SortedRow(R.string.start_raw_food_sender, R.string.start_raw_food, CategoryIcon.Food, R.string.start_sorted_food, R.string.start_sorted_food_fact),
    SortedRow(R.string.start_raw_salary_sender, R.string.start_raw_salary, CategoryIcon.Salary, DesignR.string.common_category_salary, R.string.start_sorted_salary_fact, Money.In),
)
