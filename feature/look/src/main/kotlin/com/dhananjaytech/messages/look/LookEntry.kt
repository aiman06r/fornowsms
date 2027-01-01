package com.dhananjaytech.messages.look

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import com.dhananjaytech.messages.look.screen.CategoryPage
import com.dhananjaytech.messages.look.screen.ChatLookPage
import com.dhananjaytech.messages.look.screen.DeveloperPage
import com.dhananjaytech.messages.look.screen.DualSimPage
import com.dhananjaytech.messages.look.screen.HomeLayoutPage
import com.dhananjaytech.messages.look.screen.LookPage
import com.dhananjaytech.messages.look.screen.LookTab
import com.dhananjaytech.messages.look.screen.TabsPage
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationId

/* Public entry points of :feature:look. */

@Immutable
class LookNav(
    val back: () -> Unit,
    val openTabs: () -> Unit,
    val openDualSim: () -> Unit,
    val openHomeLayout: () -> Unit,
    val openDeveloperOptions: () -> Unit,
)

/** Controls below, live result above. With [text] it opens on the tab "Text", for "Text size" in Settings. */
@Composable
fun LookScreen(graph: AppGraph, nav: LookNav, modifier: Modifier = Modifier, text: Boolean = false) =
    LookPage(graph, nav, modifier, if (text) LookTab.TEXT else LookTab.PRESETS)

/** The look of one chat. Every control has "Same as app". */
@Composable
fun ChatLookScreen(graph: AppGraph, conversationId: ConversationId, back: () -> Unit, modifier: Modifier = Modifier) =
    ChatLookPage(graph, conversationId, back, modifier)

/** Order, hide and add tabs. [openCategory] with null makes a new category. */
@Composable
fun TabsScreen(graph: AppGraph, back: () -> Unit, openCategory: (CategoryId?) -> Unit, modifier: Modifier = Modifier) =
    TabsPage(graph, back, openCategory, modifier)

/** Name, colour, icon and rules (with live preview) of one category. Null = a new one. */
@Composable
fun CategoryScreen(graph: AppGraph, categoryId: CategoryId?, back: () -> Unit, modifier: Modifier = Modifier) =
    CategoryPage(graph, categoryId, back, modifier)

@Composable
fun DualSimScreen(graph: AppGraph, back: () -> Unit, modifier: Modifier = Modifier) = DualSimPage(graph, back, modifier)

/** Which sections Home shows, their order, size and count. */
@Composable
fun HomeLayoutScreen(graph: AppGraph, back: () -> Unit, modifier: Modifier = Modifier) = HomeLayoutPage(graph, back, modifier)

@Composable
fun DeveloperOptionsScreen(graph: AppGraph, back: () -> Unit, openHomeLayout: () -> Unit, modifier: Modifier = Modifier) =
    DeveloperPage(graph, back, openHomeLayout, modifier)
