package com.dhananjaytech.messages.chat.common

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.chat.R
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.AppPermission
import kotlinx.coroutines.launch

/** A flow that has not spoken yet is not the same as a flow that said "nothing". */
internal class Loaded<out T>(val value: T)

/** One line that says what stops the screen from working, with the button that repairs it. */
@Composable
internal fun Notice(text: String, action: String, onAction: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector = LineIcons.Info) {
    val colors = AppTheme.colors
    val body: @Composable (Modifier) -> Unit = { each ->
        Row(each, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            AppIcon(icon, size = 20.dp, tint = colors.warn)
            AppText(text, Modifier.weight(1f), AppTheme.type.value, colors.warn)
        }
    }
    val button: @Composable (Modifier) -> Unit = { each -> AppButton(action, onAction, each, ButtonKind.Primary) }
    val frame = modifier.fillMaxWidth().drawBehind { drawRoundRect(colors.warnSoft, cornerRadius = CornerRadius(18.dp.toPx())) }.padding(12.dp)
    if (AppTheme.bigText) Column(frame, Arrangement.spacedBy(10.dp)) { body(Modifier.fillMaxWidth()); button(Modifier.fillMaxWidth()) }
    else Row(frame, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { body(Modifier.weight(1f)); button(Modifier) }
}

/** Shown while the app may not send: another app is the SMS app, or the SMS permission is missing. */
@Composable
internal fun AccessNotice(graph: AppGraph, modifier: Modifier = Modifier) {
    val state by graph.system.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val role = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { scope.launch { graph.system.refresh() } }
    LifecycleResumeEffect(graph) {
        scope.launch { graph.system.refresh() }
        onPauseOrDispose { }
    }
    when {
        !state.isDefaultSmsApp -> Notice(
            stringResource(R.string.chat_not_default), stringResource(DesignR.string.common_set_default_short),
            { runCatching { role.launch(context.defaultAppRequest()) }.onFailure { context.openAppPermissions() } }, modifier,
        )
        AppPermission.SMS !in state.granted ->
            Notice(stringResource(DesignR.string.common_sms_access_is_off), stringResource(DesignR.string.common_allow), { context.openAppPermissions() }, modifier)
    }
}

/** Asks for the contacts permission; opens the app's page in Settings when Android no longer asks. */
@Composable
internal fun ContactsNotice(graph: AppGraph, modifier: Modifier = Modifier) {
    val state by graph.system.state.collectAsStateWithLifecycle()
    if (AppPermission.CONTACTS in state.granted) return
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && context.activity()?.shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS) == false) context.openAppPermissions()
        scope.launch { graph.system.refresh() }
    }
    Notice(stringResource(R.string.chat_no_contacts_permission), stringResource(DesignR.string.common_allow), { ask.launch(Manifest.permission.READ_CONTACTS) }, modifier)
}

/** Grey bubbles while the first messages are read. */
@Composable
internal fun LoadingBubbles(modifier: Modifier = Modifier) {
    val loading = stringResource(R.string.chat_loading)
    Column(modifier.fillMaxWidth().padding(16.dp).clearAndSetSemantics { contentDescription = loading }, Arrangement.spacedBy(10.dp)) {
        Blank(190.dp, false); Blank(230.dp, true); Blank(150.dp, false); Blank(210.dp, false, 62.dp); Blank(120.dp, true)
    }
}

@Composable
private fun Blank(width: Dp, mine: Boolean, height: Dp = 40.dp) {
    val colors = AppTheme.colors
    Box(Modifier.fillMaxWidth(), if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(Modifier.width(width).height(height).drawBehind { drawRoundRect(colors.trackStrong, cornerRadius = CornerRadius(20.dp.toPx())) })
    }
}

@Composable
internal fun LoadingCards(modifier: Modifier = Modifier) {
    val colors = AppTheme.colors
    val loading = stringResource(R.string.chat_loading)
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp).clearAndSetSemantics { contentDescription = loading }, Arrangement.spacedBy(12.dp)) {
        listOf(168.dp, 64.dp, 180.dp).forEach { height ->
            Box(Modifier.fillMaxWidth().heightIn(min = height).drawBehind { drawRoundRect(colors.trackStrong, cornerRadius = CornerRadius(22.dp.toPx())) })
        }
    }
}
