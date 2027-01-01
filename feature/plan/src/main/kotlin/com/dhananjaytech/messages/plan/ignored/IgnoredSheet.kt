package com.dhananjaytech.messages.plan.ignored

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.rowDivider
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Ignored
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.plan.R
import com.dhananjaytech.messages.plan.common.failure
import com.dhananjaytech.messages.plan.edit.covered
import com.dhananjaytech.messages.plan.edit.guarded
import com.dhananjaytech.messages.plan.text.Dates
import com.dhananjaytech.messages.plan.text.rememberDates
import java.time.LocalDate
import kotlinx.coroutines.launch

/** Every SMS that the user ignored, newest first, each with a way back. */
@Composable
internal fun IgnoredSheet(graph: AppGraph, openMessage: (MessageId) -> Unit, onDismiss: () -> Unit) {
    val list by graph.ignored.ignored.collectAsStateWithLifecycle(null)
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val dates = rememberDates(graph.clock, settings.language.use24Hour)
    val today = remember(dates) { dates.date(graph.clock.now()) }
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf<Int?>(null) }
    val items = list ?: return
    AppSheet(onDismiss, title = stringResource(DesignR.string.common_ignored), scrolls = false) { closer ->
        // The last one went back.
        LaunchedEffect(items.isEmpty()) { if (items.isEmpty()) closer.close { } }
        failed?.let { AppText(stringResource(it), Modifier.padding(horizontal = 4.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Assertive }, AppTheme.type.label, AppTheme.colors.error) }
        LazyColumn(Modifier.weight(1f, fill = false)) {
            itemsIndexed(items, key = { _, it -> it.id }) { i, item ->
                IgnoredRow(
                    item, remember(item, settings) { item.message?.covered(settings) }, dates, today, divider = i > 0, item.message?.let { { closer.close { openMessage(it.id) } } },
                ) { scope.launch { failed = failure { graph.ignored.bringBack(item) } } }
            }
        }
    }
}

@Composable
private fun IgnoredRow(item: Ignored, text: String?, dates: Dates, today: LocalDate, divider: Boolean, open: (() -> Unit)?, back: () -> Unit) {
    val colors = AppTheme.colors
    val name = stringResource(DesignR.string.common_pair, item.title, dates.day(dates.date(item.at), today))
    val restore = stringResource(DesignR.string.common_restore)
    val button = @Composable { SmallButton(restore, back, spoken = stringResource(DesignR.string.common_pair, restore, item.title)) }
    Column(
        Modifier.fillMaxWidth().then(item.message?.let { Modifier.guarded(it) } ?: Modifier).rowDivider(divider, start = 0.dp)
            .then(if (open == null) Modifier else Modifier.tap(stringResource(R.string.plan_open_message), onClick = open)).heightIn(min = 60.dp).padding(vertical = 10.dp),
        Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AppText(name, Modifier.weight(1f), AppTheme.type.cardTitle, maxLines = 2)
            if (!AppTheme.bigText) button()
        }
        if (text != null) AppText(text, style = AppTheme.type.words, color = colors.inkSoft, maxLines = 3)
        if (AppTheme.bigText) button()
    }
}
