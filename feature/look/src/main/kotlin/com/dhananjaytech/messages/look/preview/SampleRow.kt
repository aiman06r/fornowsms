package com.dhananjaytech.messages.look.preview

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import com.dhananjaytech.messages.design.component.Amount
import com.dhananjaytech.messages.design.component.Avatar
import com.dhananjaytech.messages.design.component.CopyChip
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.MessageRow
import com.dhananjaytech.messages.design.theme.AppTheme

/** One invented message in the list, drawn with the user's own row options. */
@Composable
internal fun SampleRow(sample: Sample, options: PreviewOptions, onClick: () -> Unit, modifier: Modifier = Modifier, divider: Boolean = false) {
    val inbox = options.settings.screens.inbox
    val name = stringResource(sample.name)
    val text = stringResource(sample.text)
    MessageRow(
        title = name,
        snippet = AnnotatedString(if (inbox.senderId && sample.senderId != null) "${sample.senderId} · $text" else text),
        time = options.rowTime(sample),
        leading = { SamplePicture(sample, name) },
        onClick = onClick,
        modifier = modifier,
        unread = if (sample.fact is Fact.Code) 0 else sample.unread,
        pinned = sample.pinned,
        sim = options.sim(sample, inbox.simMark),
        divider = divider,
        trailing = sample.fact?.takeIf { inbox.rowFacts }?.let { fact ->
            {
                when (fact) {
                    is Fact.Code -> CopyChip(options.listCode(fact.code), AppTheme.colors.accent, onClick)
                    is Fact.Sum -> Amount(stringResource(fact.text), fact.kind)
                }
            }
        },
    )
}

@Composable
internal fun SamplePicture(sample: Sample, name: String = stringResource(sample.name), size: Dp = AppTheme.sizes.avatar) {
    if (sample.icon == null) Avatar(name, size = size)
    else IconTile(sample.icon, color = if (sample.fact is Fact.Code) AppTheme.colors.accentTone else sample.colour, size = size)
}
