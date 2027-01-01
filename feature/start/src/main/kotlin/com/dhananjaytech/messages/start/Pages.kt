package com.dhananjaytech.messages.start

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SegmentedSwitch
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.capped
import com.dhananjaytech.messages.design.component.cardSurface
import com.dhananjaytech.messages.design.component.smallTap
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.settings.AppLanguage
import kotlin.math.abs
import kotlin.math.max

internal const val SheetLanguage = "language"
internal const val SheetOrganizer = "organizer"
internal const val SheetRcs = "rcs"
internal const val SheetRestore = "restore"

/** Back, the three dots and, at the end, the language on the first page and the text size on the third. */
@Composable
internal fun TopBar(pager: PagerState, onBack: (() -> Unit)?, language: String?, onLanguage: () -> Unit, textSize: String?, onTextSize: () -> Unit) {
    val colors = AppTheme.colors
    val step = stringResource(R.string.start_step, pager.currentPage + 1, PageCount)
    Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 12.dp)) {
        // The dots are drawn only: the wide one stretches from dot to dot with the finger.
        Box(
            Modifier.matchParentSize().semantics { contentDescription = step }.drawBehind {
                val at = pager.currentPage + pager.currentPageOffsetFraction
                val dot = 8.dp.toPx()
                val long = 18.dp.toPx()
                val gap = 6.dp.toPx()
                val total = PageCount * dot + long + (PageCount - 1) * gap
                val aside = 8.dp.toPx()
                var x = aside + ((size.width - total) / 2f - aside) * at.coerceIn(0f, 1f)
                if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) x = size.width - x - total
                val y = (size.height - dot) / 2f
                val rest = colors.ink.copy(alpha = 0.22f)
                for (i in 0 until PageCount) {
                    val share = (1f - abs(at - i)).coerceIn(0f, 1f)
                    val w = dot + long * share
                    drawRoundRect(lerp(rest, colors.accent, share), Offset(x, y), Size(w, dot), CornerRadius(dot / 2f))
                    x += w + gap
                }
            },
        )
        if (onBack != null) RoundButton(LineIcons.Back, stringResource(DesignR.string.common_back), onBack, Modifier.align(Alignment.CenterStart))
        if (language != null) {
            TopChip(stringResource(DesignR.string.common_language), language, onLanguage, Modifier.align(Alignment.CenterEnd)) { AppIcon(LineIcons.Globe, size = 18.dp) }
        } else if (textSize != null) {
            // Each tap gives the next size, and the whole page and the small phone show it.
            TopChip(stringResource(DesignR.string.common_text_size), textSize, onTextSize, Modifier.align(Alignment.CenterEnd)) {
                AppText(stringResource(R.string.start_text_mark), Modifier.clearAndSetSemantics { }, style = AppTheme.type.bodyStrong.capped(1.3f), maxLines = 1)
            }
        }
    }
}

/** A small button at the end of the top bar: a mark and the value that is chosen now. TalkBack reads "[name], [value]". */
@Composable
private fun TopChip(name: String, value: String, onClick: () -> Unit, modifier: Modifier = Modifier, mark: @Composable () -> Unit) {
    Row(
        // 40 dp to see, 48 to touch.
        modifier.smallTap(shape = AppTheme.shapes.pill, onClick = onClick).heightIn(min = 40.dp)
            .cardSurface(AppTheme.shapes.pill).semantics { contentDescription = "$name, $value" }
            .padding(horizontal = 14.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        mark()
        AppText(value, Modifier.clearAndSetSemantics { }, style = AppTheme.type.bodyStrong.capped(1.3f), maxLines = 1)
    }
}

/** The language in its own script; without a choice, the phone's language. */
@Composable
internal fun languageName(language: AppLanguage?): String {
    if (language != null) return stringResource(Languages.first { it.first == language }.second)
    val locale = LocalConfiguration.current.locales[0]
    return locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
}

internal val Languages = listOf(
    AppLanguage.ENGLISH to R.string.start_lang_en, AppLanguage.HINDI to R.string.start_lang_hi,
    AppLanguage.MARATHI to R.string.start_lang_mr, AppLanguage.GUJARATI to R.string.start_lang_gu,
    AppLanguage.TAMIL to R.string.start_lang_ta, AppLanguage.TELUGU to R.string.start_lang_te,
    AppLanguage.BENGALI to R.string.start_lang_bn, AppLanguage.KANNADA to R.string.start_lang_kn,
    AppLanguage.MALAYALAM to R.string.start_lang_ml, AppLanguage.PUNJABI to R.string.start_lang_pa,
)

/**
 * One page: a stage on top, the words under it, the buttons at the bottom. The buttons never scroll away.
 *
 * On a tall phone the stage takes what is left. When the words need more room (large text, a small phone, the
 * keyboard) the stage keeps [minStage] and the page scrolls. A wide screen puts the stage beside the words.
 * [stage] is told whether the page scrolls, so it can leave vertical drags to the page.
 */
@Composable
internal fun StartPage(
    stage: @Composable (scrolls: Boolean) -> Unit,
    footer: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
    minStage: Dp = 300.dp,
    stageEdge: Dp = 20.dp,
    words: @Composable ColumnScope.() -> Unit,
) {
    val foot: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 6.dp, bottom = 12.dp), Arrangement.spacedBy(4.dp), content = footer)
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        if (maxWidth >= 600.dp && maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal = stageEdge).padding(bottom = 12.dp)) { stage(false) }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.Bottom, content = words)
                    foot()
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val viewport = constraints.maxHeight
                    val scroll = rememberScrollState()
                    Layout(
                        content = {
                            Box(Modifier.padding(horizontal = stageEdge)) { stage(scroll.canScrollForward || scroll.canScrollBackward) }
                            Column(content = words)
                        },
                        modifier = Modifier.verticalScroll(scroll),
                    ) { measurables, constraints ->
                        val width = constraints.maxWidth
                        val rest = measurables[1].measure(Constraints(minWidth = width, maxWidth = width))
                        val height = max(minStage.roundToPx(), viewport - rest.height)
                        val top = measurables[0].measure(Constraints.fixed(width, height))
                        layout(width, height + rest.height) {
                            top.place(0, 0)
                            rest.place(0, height)
                        }
                    }
                }
                foot()
            }
        }
    }
}

@Composable
internal fun PageTitle(text: String, modifier: Modifier = Modifier) = AppText(
    text, modifier.padding(horizontal = 24.dp).padding(top = 14.dp, bottom = 10.dp).semantics { heading() },
    // Lines of about the same length, as in the design: "Your old SMS / come along".
    style = AppTheme.type.display.capped(1.25f).copy(lineBreak = LineBreak.Heading),
)

/** What to do on a screen outside the app, as numbered lines: "1. Open App info". */
@Composable
internal fun NumberedSteps(lines: List<String>, modifier: Modifier = Modifier) {
    Column(modifier, Arrangement.spacedBy(6.dp)) {
        lines.forEachIndexed { number, line -> AppText(stringResource(R.string.start_numbered, number + 1, line), style = AppTheme.type.bubble) }
    }
}

/** True on a phone whose screen is too short for a whole page; the stage then gives room to the words. */
@Composable
internal fun shortScreen(): Boolean = LocalConfiguration.current.screenHeightDp < 600

/** Page 1. */
@Composable
internal fun PocketsPage(intro: PocketsIntro, onNext: () -> Unit) {
    val colors = AppTheme.colors
    StartPage(
        stage = { scrolls -> PocketsStage(intro, pull = !scrolls, Modifier.fillMaxSize()) },
        footer = { AppButton(stringResource(R.string.start_begin), onNext, Modifier.fillMaxWidth()) },
        minStage = 250.dp,
    ) {
        PageTitle(stringResource(R.string.start_title_pockets))
        Row(Modifier.padding(horizontal = 24.dp).padding(bottom = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            AppIcon(LineIcons.Lock, size = 18.dp, tint = colors.moneyIn)
            AppText(stringResource(R.string.start_private), style = AppTheme.type.bodyMedium)
        }
    }
}

/** Page 2. */
@Composable
internal fun ComparePage(state: StartState, seam: Seam, active: Boolean, onSheet: (String) -> Unit, onNext: () -> Unit) {
    val organizer = stringResource(R.string.start_from_organizer)
    val google = stringResource(R.string.start_from_google)
    val tag = when (state.source) {
        Source.ORGANIZER -> organizer
        Source.GOOGLE -> google
        Source.OTHER -> stringResource(R.string.start_from_other)
    }
    StartPage(
        stage = { CompareStage(seam, tag, active, Modifier.fillMaxSize().padding(top = 4.dp)) },
        footer = { AppButton(stringResource(R.string.start_continue), onNext, Modifier.fillMaxWidth()) },
        // A short screen has one row less, so what stands under the title is seen at once.
        minStage = if (shortScreen()) 270.dp else 336.dp,
    ) {
        PageTitle(stringResource(R.string.start_title_compare))
        if (state.source == Source.OTHER) {
            // The old SMS app is not one of the two: the page names none and asks.
            AppCard(Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp)) {
                SettingRow(stringResource(R.string.start_from_organizer_ask), onClick = { onSheet(SheetOrganizer) })
            }
            return@StartPage
        }
        SegmentedSwitch(
            listOf(organizer, google), if (state.source == Source.GOOGLE) 1 else 0,
            { state.pickSource(if (it == 1) Source.GOOGLE else Source.ORGANIZER) },
            Modifier.padding(horizontal = 20.dp).fillMaxWidth(),
        )
        AppCard(Modifier.padding(horizontal = 20.dp).padding(top = 10.dp, bottom = 8.dp)) {
            if (state.source == Source.GOOGLE) {
                SettingRow(stringResource(R.string.start_rcs_row), value = stringResource(R.string.start_rcs_row_value), onClick = { onSheet(SheetRcs) })
            } else {
                SettingRow(
                    stringResource(R.string.start_not_moved), value = stringResource(R.string.start_not_moved_value),
                    onClick = { onSheet(SheetOrganizer) },
                )
                SettingRow(
                    stringResource(R.string.start_drive_only), value = stringResource(R.string.start_drive_by),
                    onClick = { onSheet(SheetOrganizer) }, divider = true,
                )
            }
        }
    }
}
