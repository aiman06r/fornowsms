package com.dhananjaytech.messages.look.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.sky
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.settings.BottomTab
import com.dhananjaytech.messages.model.settings.HomeSection
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import java.time.LocalDate

/** The day of the invented messages. */
private val Today: LocalDate = LocalDate.of(2026, 12, 25)

/** Reminders in small: the dates, a trip, a parcel and a bill, as the user wants them. */
@Composable
internal fun PlanSample(options: PreviewOptions, modifier: Modifier = Modifier) {
    val plan = options.settings.screens.plan
    val kinds = listOfNotNull(HomeSectionKind.TRIPS.takeIf { plan.showTrips }, HomeSectionKind.PARCELS.takeIf { plan.showParcels }, HomeSectionKind.BILLS)
    Box(modifier.fillMaxSize().background(AppTheme.colors.background).sky()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = HomeEdge, vertical = 14.dp), Arrangement.spacedBy(12.dp)) {
            AppText(stringResource(DesignR.string.common_reminders), Modifier.padding(horizontal = 4.dp), AppTheme.type.pageTitle, maxLines = 1)
            if (plan.dateStrip) Days(options)
            for (kind in kinds) CardStack(HomeSection(kind, count = 1), options, null)
        }
        MiniDock(options.settings, null, Modifier.align(Alignment.BottomCenter), BottomTab.REMINDERS)
    }
}

@Composable
private fun Days(options: PreviewOptions) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
    val colors = AppTheme.colors
    val type = AppTheme.type
    for (ahead in 0L..6L) {
        val day = Today.plusDays(ahead)
        val on = ahead == 0L
        Column(
            Modifier.weight(1f).drawBehind { if (on) drawRoundRect(colors.accent, cornerRadius = CornerRadius(18.dp.toPx())) }.padding(vertical = 10.dp),
            Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally,
        ) {
            AppText(options.times.weekday(day), style = type.meta, color = if (on) colors.onAccent else colors.inkSoft, maxLines = 1)
            AppText(day.dayOfMonth.toString(), style = type.bodyStrong, color = if (on) colors.onAccent else colors.ink, maxLines = 1)
        }
    }
}
