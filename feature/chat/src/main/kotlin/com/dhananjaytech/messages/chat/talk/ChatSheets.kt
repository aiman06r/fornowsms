package com.dhananjaytech.messages.chat.talk

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.selectAll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.PersonAvatar
import com.dhananjaytech.messages.chat.common.addOrShowContact
import com.dhananjaytech.messages.chat.common.copyText
import com.dhananjaytech.messages.chat.common.dial
import com.dhananjaytech.messages.chat.common.markSecret
import com.dhananjaytech.messages.chat.common.openAddress
import com.dhananjaytech.messages.chat.text.LinkKind
import com.dhananjaytech.messages.chat.text.TextLink
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.Conversation

/** Choose some words of a message and copy only them. */
@Composable
internal fun CopyPartSheet(text: String, /** The text as the chat shows it: "Hide amounts" may cover a part. */ shown: String, /** The text shows a code, or an amount that is hidden elsewhere. */ secret: Boolean, onCopied: () -> Unit, onDismiss: () -> Unit) {
    val colors = AppTheme.colors
    val context = LocalContext.current
    var open by remember { mutableStateOf(shown == text) }
    val now = if (open) text else shown
    val state = remember(now) { TextFieldState(now) }
    val focus = remember { FocusRequester() }
    var whole by remember { mutableStateOf(true) }
    LaunchedEffect(state) {
        runCatching { focus.requestFocus() }
        if (whole) state.edit { selectAll() }
    }
    AppSheet(onDismiss, title = stringResource(R.string.chat_copy_part)) { closer ->
        Box(Modifier.hiddenWhenShared(secret).fillMaxWidth().drawBehind { drawRoundRect(colors.track, cornerRadius = CornerRadius(18.dp.toPx())) }.padding(16.dp)) {
            val label = stringResource(DesignR.string.common_message)
            val clipboard = LocalClipboard.current
            // The phone's own "Copy" above the chosen words follows the same rule as the button.
            CompositionLocalProvider(LocalClipboard provides remember(clipboard, secret) { if (secret) SecretClipboard(clipboard) else clipboard }) {
                BasicTextField(
                    state, Modifier.fillMaxWidth().heightIn(min = 60.dp).focusRequester(focus).semantics { contentDescription = label }, readOnly = true,
                    textStyle = AppTheme.type.bubble.copy(color = colors.ink), cursorBrush = SolidColor(colors.accent),
                )
            }
        }
        if (!open) {
            Spacer(Modifier.height(10.dp))
            AppButton(stringResource(R.string.chat_show_amount), {
                // A part that was chosen in the covered text is chosen again in the open one, so "Copy" never takes more.
                whole = state.selection.length == now.length
                open = true
            }, Modifier.fillMaxWidth(), ButtonKind.Quiet)
        }
        Spacer(Modifier.height(14.dp))
        val chosen = state.selection
        AppButton(stringResource(DesignR.string.common_copy), {
            context.copyText(now.substring(chosen.min.coerceIn(0, now.length), chosen.max.coerceIn(0, now.length)), secret)
            onCopied()
            closer.close { }
        }, Modifier.fillMaxWidth(), icon = LineIcons.Copy, enabled = !chosen.collapsed)
    }
}

/** Marks all that is copied, so no preview of the phone or the keyboard shows it. */
private class SecretClipboard(private val phone: Clipboard) : Clipboard by phone {
    override suspend fun setClipEntry(clipEntry: ClipEntry?) = phone.setClipEntry(clipEntry?.also { it.clipData.markSecret() })
}

/** Shows where a link really goes before it opens. */
@Composable
internal fun LinkSheet(link: TextLink, stranger: Boolean, onProblem: (Int) -> Unit, onCopied: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val colors = AppTheme.colors
    val title = when (link.kind) {
        LinkKind.WEB -> R.string.chat_open_link
        LinkKind.PHONE -> R.string.chat_call_number
        LinkKind.EMAIL -> R.string.chat_write_email
    }
    AppSheet(onDismiss, title = stringResource(title)) { closer ->
        val address = if (link.kind == LinkKind.WEB) link.target else link.target.substringAfter(':')
        if (link.host != null) AppText(link.host, style = AppTheme.type.figureSmall, color = if (stranger) colors.error else colors.ink)
        AppText(address, Modifier.padding(top = 4.dp), AppTheme.type.value.copy(textDecoration = TextDecoration.None), colors.inkSoft, maxLines = 6)
        if (stranger) AppText(stringResource(R.string.chat_link_stranger), Modifier.padding(top = 10.dp), AppTheme.type.bodyMedium, colors.error)
        Row(Modifier.fillMaxWidth().padding(top = 18.dp), Arrangement.spacedBy(10.dp)) {
            AppButton(stringResource(DesignR.string.common_copy), { context.copyText(address); onCopied(); closer.close { } }, Modifier.weight(1f), ButtonKind.Quiet, LineIcons.Copy)
            val open = when (link.kind) {
                LinkKind.WEB -> R.string.chat_open
                LinkKind.PHONE -> DesignR.string.common_call
                LinkKind.EMAIL -> R.string.chat_open
            }
            AppButton(
                stringResource(open), { closer.act { if (!context.openAddress(link.target)) onProblem(R.string.chat_no_app) } }, Modifier.weight(1f),
                if (stranger) ButtonKind.Danger else ButtonKind.Primary,
            )
        }
    }
}

/** Who is in a group. */
@Composable
internal fun GroupSheet(chat: Conversation, onProblem: (Int) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AppSheet(onDismiss, title = chat.title) { _ ->
        AppCard {
            chat.participants.forEachIndexed { i, person ->
                SettingRow(
                    person.shown, divider = i > 0, leading = { PersonAvatar(person, size = 32.dp) }, arrow = false,
                    value = person.address.takeIf { it != person.shown && !AppTheme.bigText },
                    onClick = { if (!context.addOrShowContact(person.address)) onProblem(R.string.chat_no_app) },
                    trailing = { RoundButton(LineIcons.Phone, stringResource(R.string.chat_call, person.shown), { if (!context.dial(person.address)) onProblem(R.string.chat_no_app) }, filled = false) },
                )
            }
        }
    }
}
