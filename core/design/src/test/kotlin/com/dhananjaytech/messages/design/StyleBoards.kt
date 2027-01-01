package com.dhananjaytech.messages.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.*
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.theme.AppFont
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.AvatarShape
import com.dhananjaytech.messages.design.theme.BubbleFill
import com.dhananjaytech.messages.design.theme.BubbleShape
import com.dhananjaytech.messages.design.theme.CardStyle
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.TicketStyle

/** Every card, ticket, picture and font style of the Look screen. */
@Composable
internal fun Styles(spec: DesignSpec) = Page {
    Column(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(12.dp)) {
        TicketStyle.entries.forEach {
            AppTheme(spec.copy(ticketStyle = it)) { CodeTicket(MyntraPay, "482 916", it.name, {}, timeLeft = 0.6f) }
        }
        CardStyle.entries.forEachIndexed { i, it ->
            AppTheme(spec.copy(cardStyle = it, avatarShape = AvatarShape.entries[i], cardCorner = if (it == CardStyle.Flat) 4.dp else null)) {
                AppCard {
                    SectionBand(it.name, action = "Select")
                    MessageRow("HDFC Bank", androidx.compose.ui.text.AnnotatedString("Paid to DMart"), "9:18 AM", { IconTile(CategoryIcon.Groceries.ref) }, {}, trailing = { Amount("−₹1,856", Money.Out) })
                    MessageRow("Rohan Kulkarni", androidx.compose.ui.text.AnnotatedString("See you there"), "8:41 AM", { Avatar("Rohan Kulkarni") }, {}, divider = true)
                }
            }
        }
        AppFont.entries.forEach {
            AppTheme(spec.copy(font = it)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppText(it.name, style = AppTheme.type.pageTitle)
                    AppText("Paid ₹1,856 at 9:18", style = AppTheme.type.bodyStrong)
                }
            }
        }
    }
}

/** Every bubble shape and fill, over every wallpaper. */
@Composable
internal fun Bubbles(spec: DesignSpec) = Page {
    Column {
        BubbleShape.entries.forEachIndexed { i, shape ->
            val fill = BubbleFill.entries[i % 3]
            val own = shape == BubbleShape.Square
            AppTheme(spec.copy(bubble = shape, bubbleFill = fill, sentBubble = if (own) Color(0xFFFFD54F) else null, receivedBubble = if (own) Color(0xFF263238) else null)) {
                Column(
                    Modifier.fillMaxWidth().height(212.dp).clipToBounds().chatWallpaper(ChatPattern.entries.getOrNull(i), 0.5f).padding(14.dp),
                    Arrangement.spacedBy(3.dp),
                ) {
                    ChatBubble(false, tail = false) { AppText("${shape.name}, ${fill.name}", style = AppTheme.type.bubble, color = it) }
                    ChatBubble(false) { AppText("Reach by 1?", style = AppTheme.type.bubble, color = it) }
                    ChatBubble(true, Modifier.align(Alignment.End).padding(start = 60.dp)) { AppText("Yes, leaving now. I will bring the cake with me", style = AppTheme.type.bubble, color = it) }
                }
            }
        }
        Box(Modifier.padding(14.dp)) { ChatBubble(true, waiting = true) { AppText("Today, 6:00 PM", style = AppTheme.type.bubble, color = it) } }
    }
}
