package com.dhananjaytech.messages.inbox.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.WholeWords
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.Folder
import com.dhananjaytech.messages.model.SearchQuery
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** How much lies in the places that are not tabs. */
@Immutable
internal data class PlaceCounts(val archive: Int = 0, val starred: Int = 0, val bin: Int = 0, val spam: Int = 0)

internal fun AppGraph.placeCounts(): Flow<PlaceCounts> = combine(
    conversations.count(ConversationFilter(Folder.ARCHIVE)), search.count(SearchQuery(starredOnly = true)),
    conversations.count(ConversationFilter(Folder.BIN)), conversations.count(ConversationFilter(category = CategoryId.SPAM)), ::PlaceCounts,
)

/** Archive, Starred, Bin: a picture, a name and how many. */
@Composable
internal fun RowScope.Place(icon: ImageVector, name: String, count: Int, onClick: () -> Unit) {
    val colors = AppTheme.colors
    Column(
        Modifier.weight(1f).clip(AppTheme.shapes.field).tap(press = 0.96f, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = "$name, $count" }.heightIn(min = 82.dp).padding(vertical = 10.dp, horizontal = 2.dp),
        Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally,
    ) {
        AppIcon(icon, size = 21.dp, tint = colors.inkSoft)
        WholeWords(name, AppTheme.type.section.copy(textAlign = TextAlign.Center), { colors.inkSoft }, maxLines = if (AppTheme.bigText) 2 else 1)
        AppText(count.toString(), style = AppTheme.type.section, color = colors.ink, maxLines = 1)
    }
}
