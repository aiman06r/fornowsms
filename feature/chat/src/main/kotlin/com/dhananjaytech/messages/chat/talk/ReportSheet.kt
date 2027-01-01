package com.dhananjaytech.messages.chat.talk

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.common.AccessNotice
import com.dhananjaytech.messages.chat.text.LocalTimeText
import com.dhananjaytech.messages.chat.write.SimChip
import com.dhananjaytech.messages.chat.write.style
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.AppTextField
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.text.Times
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** India's number for unwanted messages and calls (TRAI). */
internal const val ReportNumber = "1909"

internal suspend fun AppGraph.report(text: String, sim: SimId) {
    composer.send(SendRequest(conversations.findOrCreate(listOf(ReportNumber)), text, sim, fromDraft = false, unsigned = true))
}

/** What India's number for unwanted messages wants to read: the text, who sent it and the day. */
internal fun reportText(message: Message, time: Times): String =
    message.body.trim() + ", " + message.address + ", " + DateTimeFormatter.ofPattern("dd/MM/yy", Locale.ENGLISH).format(time.dateTime(message.at))

/** The report is an SMS from the user. They read it, can change it, and send it themselves. */
@Composable
internal fun ReportSheet(graph: AppGraph, message: Message, onSend: (String, SimId) -> Unit, onDismiss: () -> Unit) {
    val time = LocalTimeText.current
    val colors = AppTheme.colors
    var text by rememberSaveable { mutableStateOf(reportText(message, time)) }
    val sims by graph.sims.sims.collectAsStateWithLifecycle()
    val system by graph.system.state.collectAsStateWithLifecycle()
    var picked by remember { mutableStateOf(message.simId) }
    val sim = sims.firstOrNull { it.id == picked } ?: sims.firstOrNull()
    val allowed = system.isDefaultSmsApp && AppPermission.SMS in system.granted
    AppSheet(onDismiss, title = stringResource(R.string.chat_report_to, ReportNumber)) { closer ->
        AccessNotice(graph, Modifier.padding(bottom = 10.dp))
        AppTextField(text, { text = it }, stringResource(DesignR.string.common_message), Modifier.fillMaxWidth(), AppTheme.type.bubble, singleLine = false, error = text.isBlank())
        if (sims.isEmpty()) AppText(stringResource(R.string.chat_error_no_sim), Modifier.padding(top = 10.dp), AppTheme.type.value, colors.error)
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (sims.size > 1) SimChip(sim, sims, { picked = sims[(sims.indexOf(sim) + 1) % sims.size].id }, swaps = true)
            AppButton(
                if (sim == null || sims.size < 2) stringResource(R.string.chat_send_sms) else stringResource(R.string.chat_send_sms_with, sim.style.name),
                { if (sim != null) closer.act { onSend(text.trim(), sim.id) } },
                Modifier.weight(1f), icon = LineIcons.Send, enabled = allowed && sim != null && text.isNotBlank(),
            )
        }
    }
}
