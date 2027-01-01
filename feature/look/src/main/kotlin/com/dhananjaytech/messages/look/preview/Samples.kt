package com.dhananjaytech.messages.look.preview

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.component.Money
import com.dhananjaytech.messages.design.component.SimStyle
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.text.Times
import com.dhananjaytech.messages.design.text.rememberTimes
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.look.common.Editor
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.CodeGrouping
import java.time.LocalTime

/** An invented message for the previews. Nothing here ever comes from the phone. */
@Immutable
internal data class Sample(
    @param:StringRes val name: Int,
    @param:StringRes val text: Int,
    /** Minutes after midnight. */
    val at: Int,
    val category: CategoryId,
    /** Null = a person. */
    val icon: IconRef? = null,
    val colour: Color = Color.Unspecified,
    val unread: Int = 0,
    /** First or second SIM. */
    val sim: Int = 0,
    val senderId: String? = null,
    val fact: Fact? = null,
    val pinned: Boolean = false,
)

internal sealed interface Fact {
    data class Code(val code: String) : Fact
    data class Sum(@param:StringRes val text: Int, val kind: Money) : Fact
}

internal object Samples {
    val Code = Sample(
        R.string.look_s_bank, R.string.look_s_code_text, 581, CategoryId.OTP, LineIcons.Code.ref, Color(0xFF5A48E0), unread = 1,
        senderId = "VM-HDFCBK", fact = Fact.Code(SampleCode),
    )
    val Aai = Sample(R.string.look_s_aai, R.string.look_s_aai_text, 572, CategoryId.PERSONAL, unread = 2, sim = 0, pinned = true)
    val Spent = Sample(
        R.string.look_s_shop, R.string.look_s_shop_text, 558, CategoryId.MONEY, CategoryIcon.Groceries.ref, Color(0xFF65A30D),
        senderId = "VM-HDFCBK", fact = Fact.Sum(R.string.look_s_shop_sum, Money.Out),
    )
    val Bill = Sample(
        R.string.look_s_power, R.string.look_s_power_text, 505, CategoryId.BILLS, CategoryIcon.Electricity.ref, Color(0xFFD97706), sim = 1,
        senderId = "AD-TATAPW", fact = Fact.Sum(R.string.look_s_power_sum, Money.Plain),
    )
    val Friend = Sample(R.string.look_s_rohan, R.string.look_s_rohan_text, 480, CategoryId.PERSONAL, sim = 1)
    val Parcel = Sample(
        R.string.look_s_parcel, R.string.look_s_parcel_text, 460, CategoryId.ORDERS, CategoryIcon.Shopping.ref, Color(0xFF9333EA), senderId = "VK-AMAZON",
    )
    val Train = Sample(
        R.string.look_s_train, R.string.look_s_train_text, 431, CategoryId.TRAVEL, CategoryIcon.Travel.ref, Color(0xFF0EA5E9), senderId = "JD-IRCTCi",
    )
    val School = Sample(
        R.string.look_s_school, R.string.look_s_school_text, 400, CategoryId.PERSONAL, CategoryIcon.Education.ref, Color(0xFF4F46E5), sim = 1, senderId = "BP-GVSCHL",
    )
    val Salary = Sample(
        DesignR.string.common_category_salary, R.string.look_s_salary_text, 380, CategoryId.MONEY, CategoryIcon.Salary.ref, Color(0xFF059669), senderId = "VM-HDFCBK",
        fact = Fact.Sum(R.string.look_s_salary_sum, Money.In),
    )

    val inbox = listOf(Code, Aai, Spent, Bill, Friend, Parcel, Train, School, Salary)

    /** The chats of the section with pinned chats. */
    val pinned = listOf(Aai, Friend, School, Salary, Parcel, Train, Bill, Spent)
}

/** What the previews need from the settings, next to the look itself. */
@Immutable
internal data class PreviewOptions(
    val sims: List<SimStyle>,
    val times: Times,
    val settings: AppSettings,
)

@Composable
internal fun previewOptions(clock: AppClock, settings: AppSettings, sims: List<Sim>): PreviewOptions =
    PreviewOptions(sims.map { it.style(settings) }, rememberTimes(clock, settings.language.use24Hour), settings)

@Composable
internal fun previewOptions(editor: Editor, sims: List<Sim>): PreviewOptions = previewOptions(editor.clock, editor.value, sims)

internal val Sim.style: SimStyle get() = SimStyle(label ?: carrier, Color(colour))

internal fun Sim.style(settings: AppSettings): SimStyle = style.copy(short = settings.sims.looks[id.value]?.shortName)

internal fun PreviewOptions.time(minutes: Int): String = times.time(LocalTime.of(minutes / 60, minutes % 60))

/** In the previews it is always 9:45. */
private const val Now = 585

/** The time at the right of a row, as the user wants it. */
@Composable
@ReadOnlyComposable
internal fun PreviewOptions.rowTime(sample: Sample): String {
    val inbox = settings.screens.inbox
    val ago = Now - sample.at
    return when {
        !inbox.time -> ""
        !inbox.relativeTime -> time(sample.at)
        ago < 60 -> pluralStringResource(DesignR.plurals.common_minutes, ago, ago)
        else -> pluralStringResource(DesignR.plurals.common_hours, ago / 60, ago / 60)
    }
}

internal const val SampleCode = "482913"

internal fun groupCode(code: String, grouping: CodeGrouping): String = when (grouping) {
    CodeGrouping.NONE -> code
    CodeGrouping.PAIRS -> code.chunked(2).joinToString(" ")
    CodeGrouping.AUTO, CodeGrouping.THREES -> code.chunked(3).joinToString(" ")
}

internal fun PreviewOptions.code(code: String = SampleCode): String = groupCode(code, settings.otp.grouping)

/** The code on Home and in the list, where the user can cover it. */
internal fun PreviewOptions.listCode(code: String = SampleCode): String = code(code).let { if (settings.otp.hideInList) it.replace(Regex("\\S"), "•") else it }

/** The SIM of a sample, or null when marks are off or the phone has one SIM. */
internal fun PreviewOptions.sim(sample: Sample, shown: Boolean): SimStyle? = if (shown && sims.size > 1) sims[sample.sim] else null
