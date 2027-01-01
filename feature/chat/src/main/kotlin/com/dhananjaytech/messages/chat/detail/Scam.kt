package com.dhananjaytech.messages.chat.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.text.words
import com.dhananjaytech.messages.chat.write.style
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.intel.ScamReason
import com.dhananjaytech.messages.model.ConversationAction

/** The warning, whole and at once: no motion, so the danger can be read before anything can be tapped. */
@Composable
internal fun ScamTop(ui: DetailUi, reasons: List<ScamReason>) {
    val colors = AppTheme.colors
    val white = colors.onDanger
    Column(
        Modifier.fillMaxWidth().drawBehind {
            drawRoundRect(Brush.linearGradient(listOf(colors.danger, colors.dangerBright), Offset(0f, size.height), Offset(size.width, 0f)), cornerRadius = CornerRadius(24.dp.toPx()))
        }.padding(18.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(LineIcons.strong(LineIcons.Alert), size = 48.dp, tint = white)
            AppText(stringResource(R.string.chat_likely_a_scam), Modifier.weight(1f).semantics { heading() }, AppTheme.type.figure.capped(1.5f), white)
        }
        Spacer(Modifier.padding(top = 18.dp, bottom = 14.dp).fillMaxWidth().height(1.dp).drawBehind { drawRect(white.copy(alpha = 0.35f)) })
        reasons.forEach { reason ->
            Row(Modifier.padding(vertical = 5.dp), Arrangement.spacedBy(10.dp)) {
                AppIcon(LineIcons.strong(LineIcons.Close), Modifier.padding(top = 1.dp), 20.dp, white)
                AppText(stringResource(reason.words()), Modifier.weight(1f), AppTheme.type.bodyStrong, white)
            }
        }
        ButtonPair(
            Modifier.padding(top = 14.dp),
            { each -> WarningButton(stringResource(DesignR.string.common_block), LineIcons.ShieldAlert, true, each) { ui.leave(ConversationAction.BLOCK) } },
            { each -> WarningButton(stringResource(R.string.chat_report), LineIcons.Flag, false, each) { ui.show(DetailOver.Report) } },
        )
    }
}

@Composable
private fun WarningButton(text: String, icon: ImageVector, filled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = AppTheme.colors
    val ink = if (filled) colors.danger else colors.onDanger
    Row(
        modifier.clip(CircleShape).tap(onClick = onClick).drawBehind {
            if (filled) drawRect(colors.onDanger)
            else {
                val line = 1.5.dp.toPx()
                drawRoundRect(colors.onDanger.copy(alpha = 0.8f), Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(size.height / 2), Stroke(line))
            }
        }.heightIn(min = 50.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        AppIcon(icon, size = 20.dp, tint = ink)
        AppText(text, style = AppTheme.type.button, color = ink)
    }
}

/** For a message in Spam that is a nuisance and not a trap. */
@Composable
internal fun SpamButtons(ui: DetailUi) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AppButton(stringResource(DesignR.string.common_block), { ui.leave(ConversationAction.BLOCK) }, Modifier.fillMaxWidth(), icon = LineIcons.ShieldAlert)
        ButtonPair(
            first = { each -> AppButton(stringResource(R.string.chat_report), { ui.show(DetailOver.Report) }, each, ButtonKind.Quiet, LineIcons.Flag) },
            second = { each -> AppButton(stringResource(DesignR.string.common_not_spam), { ui.model.notScam() }, each, ButtonKind.Quiet) },
        )
    }
}
