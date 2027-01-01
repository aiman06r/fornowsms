package com.dhananjaytech.messages.plan.money

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.ToggleRow
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.component.withText
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.plan.common.spendPicture

/** All spending categories with SpendSense's pictures. A tap chooses and closes. */
@Composable
internal fun CategorySheet(entry: MoneyEntry, onDismiss: () -> Unit, onCorrect: () -> Unit, onPick: (CategoryIcon, Boolean) -> Unit) {
    var always by rememberSaveable { mutableStateOf(false) }
    val name = entry.counterparty?.takeIf { it.isNotBlank() && entry.teaches }
    val now = spendPicture(entry.spendCategory)
    val haptics = AppTheme.haptics
    AppSheet(onDismiss, title = stringResource(DesignR.string.common_category), scrolls = false) { closer ->
        LazyVerticalGrid(
            GridCells.Adaptive(82.dp.withText(1.6f)), Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(CategoryIcon.entries, key = { it.key }) { each ->
                Choice(each, each == now) {
                    haptics.tick()
                    closer.close { }
                    if (each != now || always && name != null) onPick(each, always && name != null)
                }
            }
        }
        AppCard(Modifier.padding(top = 12.dp)) {
            if (name != null) ToggleRow(stringResource(DesignR.string.common_always_for, name), always, { always = it })
            SettingRow(stringResource(DesignR.string.common_correct_the_details), onClick = { closer.close(onCorrect) }, divider = name != null)
        }
    }
}

@Composable
private fun Choice(category: CategoryIcon, on: Boolean, onClick: () -> Unit) {
    val colors = AppTheme.colors
    Column(
        Modifier.clip(RoundedCornerShape(18.dp)).tap(role = Role.RadioButton, haptic = false, onClick = onClick).semantics { selected = on }
            .drawBehind {
                if (!on) return@drawBehind
                val line = 1.5.dp.toPx()
                val r = CornerRadius(18.dp.toPx())
                drawRoundRect(colors.accentSoft, cornerRadius = r)
                drawRoundRect(colors.accent, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), r, Stroke(line))
            }.fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = 1.dp, vertical = 8.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
    ) {
        IconTile(category.ref)
        AppText(stringResource(category.label), style = AppTheme.type.section, color = if (on) colors.onAccentSoft else colors.ink, maxLines = 2, align = TextAlign.Center)
    }
}
