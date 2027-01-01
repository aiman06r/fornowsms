package com.dhananjaytech.messages.settings

import android.annotation.SuppressLint
import android.app.LocaleConfig
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.Closer
import com.dhananjaytech.messages.design.component.RadioRow
import com.dhananjaytech.messages.design.component.SelectCircle
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.cardSurface
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.settings.AppLanguage
import com.dhananjaytech.messages.model.settings.LanguageSettings
import java.util.Locale
import org.xmlpull.v1.XmlPullParser

private class LanguageContext(base: Context, private val own: Resources) : ContextWrapper(base) {
    override fun getResources(): Resources = own
}

/**
 * The same context with texts in [language]. Notifications and workers use it too. Null = the phone's language.
 * Dates are in the Indian order, and every number has the digits 0 to 9: codes, amounts and phone numbers have them too.
 */
fun Context.inLanguage(language: AppLanguage?): Context {
    if (language == null) return this
    val locale = Locale.forLanguageTag("${language.tag}-IN-u-nu-latn")
    val changed = Configuration(resources.configuration).apply { setLocale(locale) }
    return LanguageContext(this, createConfigurationContext(changed).resources)
}

/** The dialog window otherwise supplies the phone language again inside the sheet. */
@Composable
internal fun LocalizedSheet(onDismiss: () -> Unit, title: String, content: @Composable (Closer) -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    AppSheet(onDismiss, title = title) { closer ->
        CompositionLocalProvider(LocalContext provides context, LocalConfiguration provides configuration) { content(closer) }
    }
}

/** Shows [content] in [language]. A change switches every text at once, without a restart of the screen. */
@Composable
fun InLanguage(language: AppLanguage?, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val phone = LocalConfiguration.current
    val changed = remember(context, phone, language) { context.inLanguage(language) }
    CompositionLocalProvider(
        LocalContext provides changed,
        LocalConfiguration provides if (language == null) phone else changed.resources.configuration,
        content = content,
    )
}

/** The languages in which every text of the whole app is there. `:app` lists them for Android when it is built, so a new one appears here by itself. */
@Composable
private fun rememberLanguages(): List<AppLanguage> {
    val context = LocalContext.current
    return remember(context) {
        val ready = context.listedLanguages() + AppLanguage.ENGLISH.tag
        AppLanguage.entries.filter { it.tag in ready }
    }
}

private fun Context.listedLanguages(): Set<String> = runCatching {
    if (Build.VERSION.SDK_INT >= 33) {
        val locales = LocaleConfig(this).supportedLocales
        return@runCatching (0 until (locales?.size() ?: 0)).mapTo(mutableSetOf()) { locales!![it].language }
    }
    val found = mutableSetOf<String>()
    @SuppressLint("DiscouragedApi") // The list belongs to `:app`, which this module does not see.
    val list = resources.getIdentifier("locales", "xml", packageName)
    if (list != 0) resources.getXml(list).use { xml ->
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType == XmlPullParser.START_TAG) xml.getAttributeValue("http://schemas.android.com/apk/res/android", "name")?.let { found += Locale.forLanguageTag(it).language }
        }
    }
    found
}.getOrDefault(emptySet())

@Composable
internal fun LanguagePage(graph: AppGraph, back: () -> Unit, modifier: Modifier, offered: List<AppLanguage> = rememberLanguages()) {
    val page = rememberPageState(graph)
    val now = graph.settingsNow().language
    fun change(edit: (LanguageSettings) -> LanguageSettings) = page.change { it.copy(language = edit(it.language)) }

    SettingsPage(stringResource(DesignR.string.common_language), back, modifier, page.toast) {
        AppCard {
            RadioRow(stringResource(R.string.settings_language_phone), now.app == null, { change { it.copy(app = null) } }, leading = { RowTile(LineIcons.Globe.ref, TileTint.Pink) })
        }
        Column(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp)) {
            val shown = AppLanguage.entries.filter { it in offered || it == now.app }
            val across = if (AppTheme.bigText || shown.size == 1) 1 else 2
            shown.chunked(across).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { language -> LanguageTile(language, language == now.app, Modifier.weight(1f)) { change { it.copy(app = language) } } }
                    if (pair.size < across) Spacer(Modifier.weight(1f))
                }
            }
        }
        ChoiceCard(
            stringResource(R.string.settings_time_format), listOf(null, false, true), now.use24Hour,
            { stringResource(when (it) { null -> R.string.settings_time_phone; false -> R.string.settings_time_12; true -> R.string.settings_time_24 }) },
            { pick -> change { it.copy(use24Hour = pick) } },
        )
    }
}

@Composable
private fun LanguageTile(language: AppLanguage, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = AppTheme.colors
    val shape = AppTheme.shapes.field
    // TalkBack reads the name with the voice of that language.
    val name: AnnotatedString = buildAnnotatedString { withStyle(SpanStyle(localeList = LocaleList(language.tag))) { append(language.ownName) } }
    Row(
        modifier
            .then(if (selected) Modifier.cardSurface(shape, colors.accentSoft, colors.accent) else Modifier.cardSurface(shape))
            .clip(shape)
            .tap(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        AppText(name, Modifier.weight(1f), AppTheme.type.bodyStrong, if (selected) colors.onAccentSoft else colors.ink)
        SelectCircle(selected, place = 24.dp)
    }
}
