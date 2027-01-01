package com.dhananjaytech.messages.design.sample

import com.dhananjaytech.messages.design.component.cardSlice
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.Amount
import com.dhananjaytech.messages.design.component.Avatar
import com.dhananjaytech.messages.design.component.CopyChip
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.MessageRow
import com.dhananjaytech.messages.design.component.Money
import com.dhananjaytech.messages.design.component.OrdersColor
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.SimStyle
import com.dhananjaytech.messages.design.component.composeExpandsOn
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.glass.BarItem
import com.dhananjaytech.messages.design.glass.BottomDock
import com.dhananjaytech.messages.design.glass.DockButton
import com.dhananjaytech.messages.design.glass.glassBackdrop
import com.dhananjaytech.messages.design.glass.glassBarTop
import com.dhananjaytech.messages.design.glass.rememberGlassBackdrop
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.defaultSimColour

/** One row, made ready before the list shows: nothing is looked up, formatted or built while a finger scrolls. */
@Immutable
class SampleRow(
    val id: Long, val title: String, val snippet: AnnotatedString, val time: String, val unread: Int, val sim: SimStyle,
    val category: CategoryIcon?, val amount: String?, val money: Money, val code: String?,
)

private val Names = listOf("HDFC Bank", "Tata Power", "Rohan Kulkarni", "Amazon", "Priya", "IRCTC", "Swiggy", "Aai")
private val Sims = listOf(SimStyle("Airtel", Color(defaultSimColour(0))), SimStyle("Jio", Color(defaultSimColour(1))))

/** Invented rows with every kind of content: amounts, codes, people, one and two lines. */
fun sampleRows(count: Int): List<SampleRow> = List(count) { i ->
    val kind = i % Names.size
    SampleRow(
        id = i.toLong(), title = Names[kind], time = "${1 + i % 12}:${10 + i % 50} AM", unread = if (i % 5 == 0) 1 + i % 3 else 0, sim = Sims[i % 2],
        snippet = AnnotatedString(
            when (kind) {
                0 -> "Paid to DMart"
                1 -> "Due 28 Dec, in 3 days"
                2 -> "Sent you the final deck. Can you check it before the call?"
                3 -> "Desk lamp, today by 7 PM"
                4 -> "See you there"
                5 -> "Pune to Mumbai CSMT, 26 Dec"
                6 -> "Order delivered"
                else -> "Reach by 1, everyone is coming for lunch"
            },
        ),
        category = when (kind) {
            0 -> CategoryIcon.Groceries
            1 -> CategoryIcon.Electricity
            3 -> CategoryIcon.Shopping
            5 -> CategoryIcon.Travel
            6 -> CategoryIcon.Food
            else -> null
        },
        amount = when (kind) {
            0 -> "−₹1,856"
            1 -> "₹2,084"
            6 -> "−₹459"
            else -> null
        },
        money = if (kind == 1) Money.Plain else Money.Out,
        code = if (kind == 3) "6071" else null,
    )
}

/**
 * A long list under the glass dock, built the way every list in the app should be. A macrobenchmark can drive it: the
 * list is `sample_list`, and test tags are resource ids. It holds invented rows only; a release build drops it when
 * nothing calls it.
 */
@Composable
fun SampleInbox(rows: List<SampleRow> = remember { sampleRows(600) }, list: LazyListState = rememberLazyListState()) {
    val backdrop = rememberGlassBackdrop()
    val expanded = composeExpandsOn(list)
    val copy = remember { { _: String -> } }
    Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
        Page(Modifier.glassBackdrop(backdrop)) {
            LazyColumn(Modifier.fillMaxSize().testTag("sample_list"), list, PaddingValues(bottom = glassBarTop() + 12.dp)) {
                items(rows, key = { it.id }, contentType = { if (it.code != null) 2 else if (it.category != null) 1 else 0 }) { SampleRowView(it, it.id == rows.last().id, copy) }
            }
        }
        BottomDock(
            remember {
                listOf(BarItem("messages", LineIcons.Message, "Messages", 12), BarItem("reminders", LineIcons.Bell, "Reminders"), BarItem("money", LineIcons.Wallet, "Money"), BarItem("settings", LineIcons.Gear, "Settings"))
            },
            0, {}, remember { DockButton(LineIcons.Pencil, "New message") {} }, Modifier.align(Alignment.BottomCenter), backdrop,
            hidden = false, dock = null, tucked = { !expanded.value },
        )
    }
}

/** One composable for one row, with only stable parameters, so a row that has not changed is skipped. */
@Composable
internal fun SampleRowView(row: SampleRow, last: Boolean, onCopy: (String) -> Unit) {
    val size = AppTheme.sizes.avatar
    MessageRow(
        row.title, row.snippet, row.time,
        leading = { if (row.category == null) Avatar(row.title, size = size) else IconTile(row.category.ref, size = size) },
        onClick = {}, modifier = Modifier.padding(horizontal = 12.dp).cardSlice(row.id == 0L, last), unread = row.unread, sim = row.sim, divider = row.id > 0,
        trailing = trailing(row, onCopy),
    )
}

@Composable
private fun trailing(row: SampleRow, onCopy: (String) -> Unit): (@Composable RowScope.() -> Unit)? = when {
    row.code != null -> remember(row, onCopy) { { CopyChip(row.code, OrdersColor.Category, { onCopy(row.code) }) } }
    row.amount != null -> remember(row) { { Amount(row.amount, row.money) } }
    else -> null
}
