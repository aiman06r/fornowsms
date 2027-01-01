package com.dhananjaytech.messages.chat.talk

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.chat.write.style
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.RadioRow
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.SolidTile
import com.dhananjaytech.messages.design.component.ToggleRow
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.settings.ChatOverrides
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** This chat's own sound, whether its notifications show the text, and the SIM that always answers here. */
@Composable
internal fun OwnSheet(own: ChatOverrides, /** False: the text of no chat is shown. */ showsText: Boolean, sims: List<Sim>, change: ((ChatOverrides) -> ChatOverrides) -> Unit, onNoApp: () -> Unit, onDismiss: () -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { answer ->
        if (answer.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        @Suppress("DEPRECATION") val sound = answer.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        // The phone's normal sound is what the app uses anyway.
        change { it.copy(sound = sound?.toString()?.takeUnless { chosen -> chosen == Normal.toString() }) }
    }
    AppSheet(onDismiss, title = stringResource(R.string.chat_notify_sim)) {
        AppCard {
            SettingRow(stringResource(R.string.chat_sound), value = soundName(own.sound), onClick = { runCatching { picker.launch(soundPicker(own.sound)) }.onFailure { onNoApp() } })
            ToggleRow(stringResource(R.string.chat_hide_text), own.hideText == true || !showsText, { on -> change { it.copy(hideText = true.takeIf { on }) } }, divider = true, enabled = showsText)
        }
        if (sims.size < 2 && own.simId == null) return@AppSheet
        AppText(stringResource(R.string.chat_always_reply), Modifier.padding(start = 4.dp, top = 16.dp, bottom = 8.dp).semantics { heading() }, AppTheme.type.label, AppTheme.colors.inkSoft)
        AppCard {
            RadioRow(stringResource(DesignR.string.common_same_sim), own.simId == null, { change { it.copy(simId = null) } })
            sims.forEach { sim ->
                RadioRow(sim.style.name, sim.id == own.simId, { change { it.copy(simId = sim.id) } }, leading = { SolidTile(LineIcons.Sim.ref, color = Color(sim.colour)) }, divider = true)
            }
        }
    }
}

private val Normal: Uri get() = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

/** Android's own list of sounds. */
private fun soundPicker(now: String?): Intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
    .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
    .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, Normal)
    .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, now?.let(Uri::parse) ?: Normal)

@Composable
private fun soundName(sound: String?): String {
    val same = stringResource(DesignR.string.common_same_as_app)
    val own = stringResource(R.string.chat_sound_own)
    val context = LocalContext.current.applicationContext
    val name by produceState(if (sound == null) same else own, sound) { value = if (sound == null) same else withContext(Dispatchers.IO) { context.titleOf(sound) } ?: own }
    return name
}

private fun Context.titleOf(sound: String): String? = runCatching { RingtoneManager.getRingtone(this, Uri.parse(sound))?.getTitle(this) }.getOrNull()
