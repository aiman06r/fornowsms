package com.dhananjaytech.messages.settings

import android.content.Context
import android.content.Intent
import android.net.TrafficStats
import android.net.Uri
import android.os.Build
import android.os.Process
import android.text.format.Formatter
import androidx.annotation.RawRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppDialog
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.SolidTile
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.HealthResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Names of works and licences are proper names, so they are not translated. */
private enum class Work(val title: String, val licence: String, @param:RawRes val text: Int?, val ofModel: Boolean = false, val ofGoogle: Boolean = false) {
    INTER("Inter", "SIL OFL 1.1", DesignR.raw.licence_inter),
    SORA("Sora", "SIL OFL 1.1", DesignR.raw.licence_sora),
    NUNITO("Nunito", "SIL OFL 1.1", DesignR.raw.licence_nunito),
    BALOO("Baloo 2", "SIL OFL 1.1", DesignR.raw.licence_baloo),
    SYMBOLS("Material Symbols", "Apache 2.0", DesignR.raw.licence_material_symbols),
    ANDROIDX("AndroidX, Jetpack Compose", "Apache 2.0", null),
    KOTLIN("Kotlin, kotlinx", "Apache 2.0", null),
    PLAY("Google Play services", "Android SDK Licence", null, ofGoogle = true),
    PLAY_UPDATE("Google Play In-App Updates", "Play Core SDK Terms", null, ofGoogle = true),
    GEMMA("Gemma 3 270M", "Gemma Terms", null, ofModel = true),
    LITERT("LiteRT", "Apache 2.0", null, ofModel = true),
}

/** Google's notice, what was changed, and the terms. The build puts it beside the model; an app without a model has no such file. */
private const val MODEL_LICENCE = "model10/licence.txt"

private enum class AboutSheet { PRIVACY, LICENCES }

/**
 * The addresses outside the app, all in this one place. A row without its
 * address is not shown.
 */
internal data class Addresses(
    /** The page with the source code. */
    val source: String? = null,
    /** The privacy policy on the web, as Google Play asks for. The same text is in the app. */
    val policy: String? = null,
    /** Takes the reports about problems. */
    val mail: String? = null,
    /** The page of the app in the store. */
    val store: String? = null,
) {
    companion object {
        private const val CODE = "https://github.com/DhananjayBhosale/messages"
        val Release = Addresses(source = CODE, policy = "$CODE/blob/main/PRIVACY.md")
    }
}

@Composable
internal fun AboutPage(graph: AppGraph, back: () -> Unit, openSpendSense: () -> Unit, modifier: Modifier, addresses: Addresses = Addresses.Release, withGoogle: Boolean = BuildConfig.GOOGLE, sentBytes: () -> Long? = ::bytesSent) {
    val page = rememberPageState(graph)
    val owner = rememberOwnerGate(graph)
    val settings = graph.settingsNow()
    val context = LocalContext.current
    val version = remember(context) { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() }
    var sheet by remember { mutableStateOf<AboutSheet?>(null) }
    var resetting by remember { mutableStateOf(false) }
    val resetDone = stringResource(R.string.settings_reset_done)
    val undo = stringResource(DesignR.string.common_undo)
    val problem = stringResource(R.string.settings_report)
    val app = stringResource(DesignR.string.app_name)

    SettingsPage(stringResource(R.string.settings_about), back, modifier, page.toast) {
        Column(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
            SolidTile(LineIcons.Message.ref, Modifier.padding(bottom = 8.dp), size = 56.dp)
            AppText(app, style = AppTheme.type.pageTitle)
            if (version.isNotEmpty()) AppText(stringResource(R.string.settings_version, version), style = AppTheme.type.value, color = AppTheme.colors.inkSoft)
        }
        PrivacyFacts(graph.backup.isDriveSetUp, sentBytes)
        AppCard {
            LinkRow(LineIcons.ShieldCheck.ref, stringResource(R.string.settings_policy), { sheet = AboutSheet.PRIVACY }, color = TileTint.Green, first = true)
            addresses.source?.let { LinkRow(LineIcons.Link.ref, stringResource(R.string.settings_source), { context.openPage(it) }, color = TileTint.Blue) }
            LinkRow(LineIcons.File.ref, stringResource(R.string.settings_licences), { sheet = AboutSheet.LICENCES }, color = TileTint.Orange)
        }
        if (addresses.mail != null || addresses.store != null) AppCard {
            addresses.mail?.let { LinkRow(LineIcons.Flag.ref, problem, { context.openFirst(listOf(report(it, problem, "$app $version"))) }, color = TileTint.Red, first = true) }
            addresses.store?.let { LinkRow(LineIcons.Star.ref, stringResource(R.string.settings_rate), { context.openPage(it) }, color = TileTint.Gold, first = addresses.mail == null) }
        }
        AppCard {
            SwitchRow(
                TileIcon.LearningControls.ref, stringResource(R.string.settings_show_developer), settings.developer.shown,
                { on -> page.change { it.copy(developer = it.developer.copy(shown = on)) } }, first = true,
            )
            // It also takes the app lock away, so with a lock on only the owner may do it.
            LinkRow(LineIcons.Reset.ref, stringResource(R.string.settings_reset), { owner { resetting = true } }, color = TileTint.Grey)
        }
        AppCard { LinkRow(LineIcons.Chart.ref, stringResource(DesignR.string.common_try_our_expense_tracker), openSpendSense, color = TileTint.Violet, first = true) }
    }

    if (resetting) AppDialog(
        stringResource(R.string.settings_reset_ask), { resetting = false }, stringResource(DesignR.string.common_reset),
        {
            resetting = false
            page.finish {
                val before = graph.settings.export()
                graph.settings.reset()
                page.toast.show(resetDone, undo) { page.finish { graph.settings.import(before) } }
            }
        },
        text = stringResource(R.string.settings_reset_what), cancel = stringResource(DesignR.string.common_cancel), danger = true,
    )
    when (sheet) {
        AboutSheet.PRIVACY -> LocalizedSheet({ sheet = null }, title = stringResource(R.string.settings_policy)) { Policy(addresses.policy, graph.backup.isDriveSetUp) }
        AboutSheet.LICENCES -> LicencesSheet(withGoogle) { sheet = null }
        null -> Unit
    }
}

/** What Android itself counted for this app since the phone was switched on. Null = this phone does not count. */
private fun bytesSent(): Long? = TrafficStats.getUidTxBytes(Process.myUid()).takeIf { it >= 0 }

/** The three promises, and under them the number of Android that proves the second one. */
@Composable
private fun PrivacyFacts(online: Boolean, sentBytes: () -> Long?) {
    val context = LocalContext.current
    var sent by remember { mutableStateOf<Long?>(null) }
    LifecycleResumeEffect(Unit) { sent = sentBytes(); onPauseOrDispose { } }
    AppCard {
        listOf(R.string.settings_privacy_phone, if (online) R.string.settings_privacy_online else R.string.settings_privacy_offline, R.string.settings_privacy_tracking).forEachIndexed { i, text ->
            SettingRow(stringResource(text), leading = { Box(Modifier.size(TILE), Alignment.Center) { DrawnMark(HealthResult.OK, TileTint.Green, 28.dp, delayMillis = 60 * i) } }, divider = i > 0)
        }
        sent?.let { bytes ->
            SettingRow(
                stringResource(R.string.settings_sent), leading = { RowTile(LineIcons.ArrowUpRight.ref, TileTint.Green) }, divider = true,
                value = if (bytes == 0L) stringResource(R.string.settings_no_bytes) else Formatter.formatShortFileSize(context, bytes),
            )
        }
    }
}

/** The two paragraphs about Drive are replaced together in builds without it. */
private const val POLICY_DRIVE = 2
private const val POLICY_GOOGLE = 3

/** The whole text is in the app, so it can be read without a network. */
@Composable
internal fun Policy(web: String?, online: Boolean) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val offline = stringResource(R.string.settings_policy_offline)
        stringArrayResource(R.array.settings_policy_text).forEachIndexed { i, text ->
            if (!online && i == POLICY_GOOGLE) return@forEachIndexed
            AppText(if (!online && i == POLICY_DRIVE) offline else text, Modifier.padding(horizontal = 4.dp))
        }
        if (web != null) AppButton(stringResource(R.string.settings_policy_web), { context.openPage(web) }, Modifier.fillMaxWidth(), ButtonKind.Soft, LineIcons.OpenExternal)
    }
}

private fun Context.openPage(address: String) = openFirst(listOf(Intent(Intent.ACTION_VIEW, Uri.parse(address))))

/** A mail with what helps to find a problem. No message and no setting is in it. */
internal fun report(to: String, subject: String, app: String): Intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
    putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
    putExtra(Intent.EXTRA_SUBJECT, subject)
    putExtra(Intent.EXTRA_TEXT, "\n\n$app\nAndroid ${Build.VERSION.RELEASE}\n${Build.MANUFACTURER} ${Build.MODEL}")
}

@Composable
private fun LicencesSheet(withGoogle: Boolean, onDismiss: () -> Unit) {
    var open by remember { mutableStateOf<Work?>(null) }
    val context = LocalContext.current
    val terms by produceState<String?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { context.assets.open(MODEL_LICENCE).bufferedReader().use { it.readText() } }.getOrNull() }
    }
    AppSheet(onDismiss, title = open?.title ?: stringResource(R.string.settings_licences)) {
        val work = open
        if (work == null) {
            AppCard {
                SettingRow(stringResource(DesignR.string.app_name), value = "GPL-3.0")
                Work.entries.filter { (!it.ofModel || terms != null) && (!it.ofGoogle || withGoogle) }.forEach {
                    SettingRow(it.title, value = it.licence, divider = true, onClick = if (it.text == null && it != Work.GEMMA) null else ({ open = it }))
                }
            }
        } else {
            val text by produceState("", work) {
                value = if (work.text == null) terms.orEmpty() else withContext(Dispatchers.IO) { context.resources.openRawResource(work.text).bufferedReader().readText() }
            }
            AppText(text, style = AppTheme.type.words)
        }
    }
}
