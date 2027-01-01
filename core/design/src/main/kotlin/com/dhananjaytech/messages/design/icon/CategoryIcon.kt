package com.dhananjaytech.messages.design.icon

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import com.dhananjaytech.messages.design.R

/** SpendSense's categories with their 3D icons, base colours and tile backgrounds. [key] is SpendSense's own key. */
enum class CategoryIcon(
    val key: String,
    @param:DrawableRes val image: Int,
    @param:StringRes val label: Int,
    color: Long,
    lightTile: Long,
    darkTile: Long,
) {
    Food("food", R.drawable.ic_cat_food, R.string.design_cat_food, 0xFFF43F5E, 0xFFFFE9DE, 0xFF632500),
    Travel("travel", R.drawable.ic_cat_travel, R.string.common_category_travel, 0xFF0EA5E9, 0xFFE3F4FF, 0xFF003C6E),
    Bills("bills", R.drawable.ic_cat_bills, R.string.common_category_bills, 0xFFFACC15, 0xFFF1E8FF, 0xFF4B2B59),
    Education("education", R.drawable.ic_cat_education, R.string.design_cat_education, 0xFF4F46E5, 0xFFECE9FF, 0xFF3A2370),
    Health("health", R.drawable.ic_cat_health, R.string.design_cat_health, 0xFFDC2626, 0xFFFFE4EA, 0xFF5D2537),
    Salary("salary", R.drawable.ic_cat_salary, R.string.common_category_salary, 0xFF059669, 0xFFE8EEFF, 0xFF373852),
    Entertainment("entertainment", R.drawable.ic_cat_entertainment, R.string.design_cat_entertainment, 0xFFC026D3, 0xFFFFE5EE, 0xFF572647),
    Shopping("shopping", R.drawable.ic_cat_shopping, R.string.design_cat_shopping, 0xFF9333EA, 0xFFF7E7F0, 0xFF4B3142),
    Groceries("groceries", R.drawable.ic_cat_groceries, R.string.design_cat_groceries, 0xFF65A30D, 0xFFE6F4E7, 0xFF2A412E),
    Fuel("fuel", R.drawable.ic_cat_fuel, R.string.design_cat_fuel, 0xFFF59E0B, 0xFFFFF1CC, 0xFF573100),
    Recharge("recharge", R.drawable.ic_cat_recharge, R.string.design_cat_recharge, 0xFF06B6D4, 0xFFE2FAFC, 0xFF194246),
    Upi("upi", R.drawable.ic_cat_upi, R.string.design_cat_upi, 0xFF0D9488, 0xFFE7F1FF, 0xFF243571),
    Transfer("transfer", R.drawable.ic_cat_transfer, R.string.design_cat_transfer, 0xFF2563EB, 0xFFE7ECFF, 0xFF343366),
    EmiLoan("emi/loan", R.drawable.ic_cat_emi_loan, R.string.design_cat_emi_loan, 0xFFBE123C, 0xFFEDE8FF, 0xFF3F3258),
    Rent("rent", R.drawable.ic_cat_rent, R.string.design_cat_rent, 0xFFB45309, 0xFFE8EEF1, 0xFF004061),
    Cash("cash", R.drawable.ic_cat_cash, R.string.design_cat_cash, 0xFF15803D, 0xFFE4F7EC, 0xFF094535),
    GiftsRewards("gifts & rewards", R.drawable.ic_cat_gifts_rewards, R.string.design_cat_gifts_rewards, 0xFFEC4899, 0xFFF3E8FF, 0xFF462967),
    Refund("refund", R.drawable.ic_cat_refund, R.string.design_cat_refund, 0xFF14B8A6, 0xFFE0F7F3, 0xFF064725),
    Cashback("cashback", R.drawable.ic_cat_cashback, R.string.design_cat_cashback, 0xFF10B981, 0xFFE2FBF5, 0xFF004A45),
    PartTimeWork("part-time work", R.drawable.ic_cat_part_time_work, R.string.design_cat_part_time_work, 0xFF6366F1, 0xFFE1F7FB, 0xFF004556),
    Commission("commission", R.drawable.ic_cat_commission, R.string.design_cat_commission, 0xFFEA580C, 0xFFFFECD9, 0xFF4A3621),
    Interest("interest", R.drawable.ic_cat_interest, R.string.design_cat_interest, 0xFF84CC16, 0xFFF2F0D9, 0xFF3E3E00),
    SipInvestment("sip/investment", R.drawable.ic_cat_sip_investment, R.string.design_cat_sip_investment, 0xFFDB2777, 0xFFE4F1FF, 0xFF273A5D),
    Business("business", R.drawable.ic_cat_business, R.string.design_cat_business, 0xFF0E7490, 0xFFE8EDF1, 0xFF243E51),
    Other("other", R.drawable.ic_cat_other, R.string.common_category_other, 0xFFF97316, 0xFFF3EBDD, 0xFF49380C),
    Pets("pets", R.drawable.ic_cat_pets, R.string.design_cat_pets, 0xFFA16207, 0xFFF3EBDF, 0xFF473116),
    Services("services", R.drawable.ic_cat_services, R.string.common_category_services, 0xFF4F46E5, 0xFFE8E7FC, 0xFF292766),
    Gas("gas", R.drawable.ic_cat_gas, R.string.design_cat_gas, 0xFFEA580C, 0xFFFCE9DF, 0xFF612E18),
    Electricity("electricity", R.drawable.ic_cat_electricity, R.string.design_cat_electricity, 0xFFD97706, 0xFFFFF3D6, 0xFF4A3A10),
    Internet("internet", R.drawable.ic_cat_internet, R.string.design_cat_internet, 0xFF0284C7, 0xFFE3F1FF, 0xFF0E3A63),
    Insurance("insurance", R.drawable.ic_cat_insurance, R.string.common_category_insurance, 0xFF2563EB, 0xFFE4F1FF, 0xFF273A5D),
    Subscriptions("subscriptions", R.drawable.ic_cat_subscriptions, R.string.design_cat_subscriptions, 0xFFDB2777, 0xFFFAE3ED, 0xFF5C1C3F),
    Fitness("fitness", R.drawable.ic_cat_fitness, R.string.design_cat_fitness, 0xFF16A34A, 0xFFE1F3E7, 0xFF15492E),
    PersonalCare("personal care", R.drawable.ic_cat_personal_care, R.string.design_cat_personal_care, 0xFFDB2777, 0xFFFAE3ED, 0xFF5C1C3F),
    Kids("kids", R.drawable.ic_cat_kids, R.string.design_cat_kids, 0xFFF59E0B, 0xFFFEF2DF, 0xFF654718),
    Household("household", R.drawable.ic_cat_household, R.string.design_cat_household, 0xFF0D9488, 0xFFE0F1F0, 0xFF114345),
    Repairs("repairs", R.drawable.ic_cat_repairs, R.string.design_cat_repairs, 0xFF57534E, 0xFFE9E9E8, 0xFF2C2C30),
    Clothing("clothing", R.drawable.ic_cat_clothing, R.string.design_cat_clothing, 0xFF7C3AED, 0xFFEEE5FD, 0xFF392369),
    Electronics("electronics", R.drawable.ic_cat_electronics, R.string.design_cat_electronics, 0xFF475569, 0xFFE7E9EC, 0xFF262D3A),
    Taxi("taxi", R.drawable.ic_cat_taxi, R.string.design_cat_taxi, 0xFFCA8A04, 0xFFFFF1CC, 0xFF573100),
    Medical("medical", R.drawable.ic_cat_medical, R.string.design_cat_medical, 0xFFDC2626, 0xFFFAE3E3, 0xFF5C1C22),
    Donations("donations", R.drawable.ic_cat_donations, R.string.design_cat_donations, 0xFFE11D48, 0xFFFBE2E7, 0xFF5E192E),
    Taxes("taxes", R.drawable.ic_cat_taxes, R.string.design_cat_taxes, 0xFF475569, 0xFFE7E9EC, 0xFF262D3A),
    Coffee("coffee", R.drawable.ic_cat_coffee, R.string.design_cat_coffee, 0xFF92400E, 0xFFF1E6E0, 0xFF412519),
    Sports("sports", R.drawable.ic_cat_sports, R.string.design_cat_sports, 0xFFEA580C, 0xFFFCE9DF, 0xFF612E18),
    Gold("gold", R.drawable.ic_cat_gold, R.string.design_cat_gold, 0xFFCA8A04, 0xFFF8F0DE, 0xFF564015);

    val color = Color(color)
    val lightTile = Color(lightTile)
    val darkTile = Color(darkTile)

    companion object {
        private val keys = entries.associateBy { it.key }

        /** The category with this key, or [Other]. */
        fun of(key: String?): CategoryIcon = find(key) ?: Other

        fun find(key: String?): CategoryIcon? = keys[key?.lowercase()]
    }
}
