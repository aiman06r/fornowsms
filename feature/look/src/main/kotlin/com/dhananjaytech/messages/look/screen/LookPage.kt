package com.dhananjaytech.messages.look.screen

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ColorDot
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.component.RoundButton
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.SolidTile
import com.dhananjaytech.messages.design.component.ToastState
import com.dhananjaytech.messages.design.component.ToggleRow
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.colorsNow
import com.dhananjaytech.messages.design.theme.toSpec
import com.dhananjaytech.messages.design.theme.wallpaperAccent
import com.dhananjaytech.messages.design.theme.wallpaperColoursAvailable
import com.dhananjaytech.messages.look.LookNav
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.look.common.AccentColours
import com.dhananjaytech.messages.look.common.Choice
import com.dhananjaytech.messages.look.common.ColourActions
import com.dhananjaytech.messages.look.common.ColourRow
import com.dhananjaytech.messages.look.common.Editor
import com.dhananjaytech.messages.look.common.GuardStrip
import com.dhananjaytech.messages.look.common.Labelled
import com.dhananjaytech.messages.look.common.LabelledSlider
import com.dhananjaytech.messages.look.common.LookSteps
import com.dhananjaytech.messages.look.common.Place
import com.dhananjaytech.messages.look.common.middle
import com.dhananjaytech.messages.look.common.rememberEditor
import com.dhananjaytech.messages.look.common.rememberLookSteps
import com.dhananjaytech.messages.look.preview.LookPreview
import com.dhananjaytech.messages.look.preview.Part
import com.dhananjaytech.messages.look.preview.PartsOpen
import com.dhananjaytech.messages.look.preview.PreviewPaint
import com.dhananjaytech.messages.look.preview.SampleStage
import com.dhananjaytech.messages.look.preview.StageState
import com.dhananjaytech.messages.look.preview.previewOptions
import com.dhananjaytech.messages.look.preview.rememberPreviewPaint
import com.dhananjaytech.messages.look.preview.rememberStageState
import com.dhananjaytech.messages.look.theme.WallpaperFiles
import com.dhananjaytech.messages.look.theme.applyTo
import com.dhananjaytech.messages.look.theme.fromPhoto
import com.dhananjaytech.messages.look.theme.readText
import com.dhananjaytech.messages.look.theme.repairOf
import com.dhananjaytech.messages.look.theme.shareTheme
import com.dhananjaytech.messages.look.theme.surprise
import com.dhananjaytech.messages.look.theme.themeFrom
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Argb
import com.dhananjaytech.messages.model.argb
import com.dhananjaytech.messages.model.settings.BubbleFill
import com.dhananjaytech.messages.model.settings.ChangeHighlights
import com.dhananjaytech.messages.model.settings.IconStyle
import com.dhananjaytech.messages.model.settings.ListDensity
import com.dhananjaytech.messages.model.settings.LookPreset
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.MotionLevel
import com.dhananjaytech.messages.model.settings.RowStyle
import com.dhananjaytech.messages.model.settings.SendEffect
import com.dhananjaytech.messages.model.settings.SurfaceStyle
import com.dhananjaytech.messages.model.settings.TextWeight
import com.dhananjaytech.messages.model.settings.ThemeMode
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.launch

/** [stage] is the sample that shows what the controls of this tab change; null = the one the user looks at. */
internal enum class LookTab(@param:StringRes val label: Int, val stage: SampleStage? = null) {
    PRESETS(R.string.look_tab_presets), COLOUR(R.string.look_tab_colour), TEXT(R.string.look_tab_text),
    BUBBLES(R.string.look_tab_bubbles, SampleStage.CHAT), WALLPAPER(R.string.look_tab_wallpaper, SampleStage.CHAT),
    TICKET(R.string.look_tab_ticket, SampleStage.CODE), LAYOUT(R.string.look_tab_layout),
}

/** The tab with the controls of a part of the preview. */
private val PartTabs = mapOf(Part.BUBBLE to LookTab.BUBBLES, Part.GROUND to LookTab.WALLPAPER, Part.TICKET to LookTab.TICKET)

@Composable
internal fun LookPage(graph: AppGraph, nav: LookNav, modifier: Modifier, startTab: LookTab = LookTab.PRESETS) {
    val toast = rememberToastState()
    val editor = rememberEditor(graph, toast)
    val categories by graph.categories.categories.collectAsStateWithLifecycle(emptyList())
    val sims by graph.sims.sims.collectAsStateWithLifecycle()
    val look = editor.value.look
    val paint = rememberPreviewPaint()
    val steps = rememberLookSteps(editor, toast)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(startTab) }
    val stage = rememberStageState(startTab.stage)
    val window = LocalWindowInfo.current.containerDpSize
    val small = window.height >= window.width && (window.height <= 760.dp || AppTheme.bigText)
    // Start with the full sample. Opening controls makes space for them until the user chooses a size.
    var compactChoice by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val compact = small && (compactChoice ?: (tab != LookTab.PRESETS))
    var send by remember { mutableIntStateOf(0) }
    LaunchedEffect(graph) { WallpaperFiles.tidy(context, graph.settings.settings.value) }
    fun open(next: LookTab) {
        if (next != tab) stage.controls(next.stage)
        tab = next
    }

    val share = stringResource(R.string.look_share)
    val shareFailed = stringResource(R.string.look_share_failed)
    val resetDone = stringResource(R.string.look_reset_done)
    PartsOpen(PartTabs.mapValues { stringResource(it.value.label) }, { part -> PartTabs[part]?.let(::open) }) {
        LookFrame(
            stringResource(DesignR.string.common_look), nav.back, toast, LookTab.entries, tab, { it.label }, ::open, modifier,
            compact = compact,
            actions = {
                if (small) RoundButton(
                    if (compact) LineIcons.ChevronDown else LineIcons.ChevronUp,
                    stringResource(if (compact) R.string.look_expand else R.string.look_collapse),
                    { compactChoice = !compact },
                )
                RoundButton(LineIcons.Share, share, { scope.launch { if (!shareTheme(context, look, share)) toast.show(shareFailed) } })
                RoundButton(LineIcons.Reset, stringResource(DesignR.string.common_reset), { steps.go(resetDone) { LookSettings(appIcon = it.appIcon) } })
            },
            preview = { place, typing ->
                LookPreview(
                    look.toSpec(), paint, look.chatWallpaper, categories, previewOptions(editor, sims), stage, place,
                    switch = !typing && !compact, send = send, compact = compact, onExpand = { compactChoice = false },
                )
            },
        ) { now ->
            when (now) {
                LookTab.PRESETS -> Presets(editor, toast, steps, paint)
                LookTab.COLOUR -> Colour(editor, paint)
                LookTab.TEXT -> Text(editor)
                LookTab.BUBBLES -> Bubbles(editor) {
                    if (compact) compactChoice = false
                    send++
                }
                LookTab.WALLPAPER -> Wallpaper(editor, toast, stage)
                LookTab.TICKET -> Ticket(editor)
                LookTab.LAYOUT -> Layout(editor, nav)
            }
        }
    }
}

@Composable
private fun Presets(editor: Editor, toast: ToastState, steps: LookSteps, paint: PreviewPaint) {
    val look = editor.value.look
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val done = stringResource(R.string.look_import_done)
    val wrong = stringResource(R.string.look_import_failed)
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val next = readText(context, uri)?.let { themeFrom(it, editor.value.look) }
            if (next == null) toast.show(wrong) else steps.go(done) { next }
        }
    }
    val surprise = stringResource(R.string.look_surprise)
    val fromPhoto = stringResource(R.string.look_from_photo)
    val failed = stringResource(R.string.look_photo_failed)
    val dice = remember { Place() }
    val photo = remember { Place() }
    val pickPhoto = rememberPhotoPicker(toast) { uri ->
        val colours = WallpaperFiles.colours(context, uri)
        if (colours == null) toast.show(failed) else {
            paint.spread(photo.middle)
            steps.go(fromPhoto) { it.fromPhoto(uri, colours) }
        }
    }
    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
        SmallButton(surprise, { paint.spread(dice.middle); steps.go(surprise) { it.surprise(Random) } }, Modifier.middle(dice), LineIcons.Spark, soft = true)
        SmallButton(fromPhoto, pickPhoto, Modifier.middle(photo), LineIcons.Image, soft = true)
    }
    val names = LookPreset.entries.associateWith { stringResource(it.label) }
    PresetTiles(look) { preset -> steps.go(names.getValue(preset)) { preset.applyTo(it) } }
    AppText(stringResource(R.string.look_app_icon), Modifier.padding(start = 6.dp, top = 6.dp).semantics { heading() }, AppTheme.type.label)
    AppIconTiles(look.appIcon) { icon -> editor.look { it.copy(appIcon = icon) } }
    SavedThemes(editor, toast, steps) {
        SmallButton(stringResource(R.string.look_import), { picker.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }, icon = LineIcons.File, soft = true)
    }
}

/** The own accent; choosing one always leaves the phone's wallpaper colours. */
private fun LookSettings.accented(colour: Argb) = copy(accent = colour, wallpaperColours = false)

private val Papers: List<Argb> = listOf(0xFFFFF4E3, 0xFFEAF1FF, 0xFFE8F6EE, 0xFFFDEBF1, 0xFFF1ECFF, 0xFFECEFF3).map(::argb)

@Composable
private fun Colour(editor: Editor, paint: PreviewPaint) {
    val look = editor.value.look
    val phone = look.wallpaperColours && wallpaperColoursAvailable
    val night = AppTheme.colors.isDark
    val colours = ColourActions({ c, from -> paint.spread(from); editor.look { it.accented(c) } }, { c -> editor.holdLook { it.accented(c) } }, editor::release)
    ColourRow(
        AccentColours, look.accent, colours, autoSelected = phone,
        extra = if (!wallpaperColoursAvailable) null else {
            { WallpaperDot(phone) { from -> paint.spread(from); editor.look { it.copy(wallpaperColours = true) } } }
        },
    )
    val repaired = remember(look.accent) { repairOf(look.accent) }
    GuardStrip(!phone && repaired != null, { repaired?.let { fixed -> editor.look { it.accented(fixed) } } })
    ModeChoice(look.mode) { mode -> editor.look { it.copy(mode = mode) } }
    AppCard {
        if (look.mode == ThemeMode.AUTO) {
            ToggleRow(stringResource(R.string.look_black_at_night), look.autoUsesBlack, { on -> editor.look { it.copy(autoUsesBlack = on) } })
            NightHours(editor)
        }
        ToggleRow(stringResource(R.string.look_high_contrast), look.highContrast, { on -> editor.look { it.copy(highContrast = on) } }, divider = look.mode == ThemeMode.AUTO)
    }
    if (!look.highContrast) {
        // Only what can be seen: black has one tone and no glow, and "Cool" is a light background.
        val cool = look.mode != ThemeMode.DARK && look.background == null
        if (look.mode != ThemeMode.BLACK) Labelled(stringResource(R.string.look_surfaces)) { place ->
            Choice(
                listOfNotNull(
                    SurfaceStyle.NEUTRAL to stringResource(R.string.look_surface_neutral), SurfaceStyle.TINTED to stringResource(R.string.look_surface_tinted),
                    (SurfaceStyle.COOL to stringResource(R.string.look_surface_cool)).takeIf { cool },
                ),
                if (look.surfaces == SurfaceStyle.COOL && !cool) SurfaceStyle.NEUTRAL else look.surfaces, { style -> editor.look { it.copy(surfaces = style) } }, place,
            )
        }
        Labelled(stringResource(R.string.look_background), below = true) { place ->
            val wallpaper = wallpaperAccent()
            // In the dark a paper colour is only a shade of itself.
            val shown = { c: Argb -> look.copy(background = c).toSpec(night).let { spec -> colorsNow(spec, spec.mode, wallpaper).background } }
            ColourRow(
                Papers, look.background,
                ColourActions({ c, from -> paint.spread(from); editor.look { it.copy(background = c) } }, { c -> editor.holdLook { it.copy(background = c) } }, editor::release),
                place, auto = stringResource(DesignR.string.common_auto), onAuto = { editor.look { it.copy(background = null) } }, shown = shown,
            )
        }
        if (look.background == null && look.mode != ThemeMode.BLACK) LabelledSlider(
            stringResource(R.string.look_glow), look.glow, 0f..2f, { v -> editor.holdLook { it.copy(glow = (v * 10).roundToInt() / 10f) } }, editor::release,
            valueText = "${(look.glow * 100).roundToInt()}%", normal = 1f,
        )
    }
    if (look.mode != ThemeMode.LIGHT && !phone) DarkAccent(editor)
    MoneyColourChoice(look.moneyColours) { colours -> editor.look { it.copy(moneyColours = colours) } }
}

@Composable
private fun WallpaperDot(selected: Boolean, onPick: (Offset) -> Unit) {
    val place = remember { Place() }
    val pair = wallpaperAccent() ?: return
    ColorDot(
        if (AppTheme.colors.isDark) pair.dark else pair.light, selected, stringResource(R.string.look_from_wallpaper),
        { onPick(place.middle) }, Modifier.middle(place), LineIcons.Image.ref,
    )
}

@Composable
private fun Text(editor: Editor) {
    val look = editor.value.look
    TextSizeSlider(look.textScale, { v -> editor.holdLook { it.copy(textScale = v) } }, editor::release)
    FontTiles(look, look.font) { font -> editor.look { it.copy(font = font) } }
    Labelled(stringResource(R.string.look_weight)) { place -> Choice(
        listOf(
            TextWeight.LIGHT to stringResource(R.string.look_weight_light), TextWeight.NORMAL to stringResource(R.string.look_weight_normal),
            TextWeight.BOLD to stringResource(R.string.look_weight_bold),
        ),
        look.fontWeight, { weight -> editor.look { it.copy(fontWeight = weight) } }, place,
    ) }
    LabelledSlider(
        stringResource(R.string.look_line_spacing), look.lineSpacing, 0.9f..1.4f, { v -> editor.holdLook { it.copy(lineSpacing = (v * 20).roundToInt() / 20f) } },
        editor::release, valueText = "${(look.lineSpacing * 100).roundToInt()}%", steps = 9, normal = 1f,
    )
}

@Composable
private fun Bubbles(editor: Editor, onSend: () -> Unit) {
    val look = editor.value.look
    BubbleTiles(look, look.bubble) { shape -> editor.look { it.copy(bubble = shape) } }
    FillChoice(look.bubbleFill) { fill -> editor.look { it.copy(bubbleFill = fill) } }
    if (look.motion.level == MotionLevel.FULL) Labelled(stringResource(R.string.look_send_effect), below = true) { place ->
        val effects = listOf(
            SendEffect.BUBBLE to stringResource(R.string.look_send_bubble), SendEffect.OUTLINE to stringResource(R.string.look_send_outline),
            SendEffect.INSTANT to stringResource(R.string.look_send_instant),
        )
        Choice(effects, look.motion.sendEffect, { effect -> editor.look { it.copy(motion = it.motion.copy(sendEffect = effect)) }; onSend() }, place)
    }
    val auto = stringResource(DesignR.string.common_auto)
    Labelled(stringResource(R.string.look_bubble_sent), below = true) {
        BubbleColourRow(look.sentBubble, look.bubbleFill, auto, { c -> editor.look { it.copy(sentBubble = c) } }, { c -> editor.holdLook { it.copy(sentBubble = c) } }, editor::release)
    }
    Labelled(stringResource(R.string.look_bubble_received), below = true) {
        BubbleColourRow(look.receivedBubble, BubbleFill.SOLID, auto, { c -> editor.look { it.copy(receivedBubble = c) } }, { c -> editor.holdLook { it.copy(receivedBubble = c) } }, editor::release)
    }
}

/** Behind the chats and behind Home. The preview shows the one that is changed. */
@Composable
private fun Wallpaper(editor: Editor, toast: ToastState, stage: StageState) {
    val look = editor.value.look
    WallpaperPicker(
        look, look.chatWallpaper, toast, { w -> stage.show(SampleStage.CHAT); editor.look { it.copy(chatWallpaper = w) } },
        { w -> stage.show(SampleStage.CHAT); editor.holdLook { it.copy(chatWallpaper = w) } }, editor::release,
    )
    HomePhoto(
        look, toast, { photo -> stage.show(SampleStage.INBOX); editor.look { it.copy(homePhoto = photo) } },
        { photo -> stage.show(SampleStage.INBOX); editor.holdLook { it.copy(homePhoto = photo) } }, editor::release,
    )
}

@Composable
private fun Ticket(editor: Editor) {
    TicketTiles(editor.value.look) { style -> editor.look { it.copy(ticketStyle = style) } }
    CodeChoice(editor)
}

@Composable
private fun Layout(editor: Editor, nav: LookNav) {
    val look = editor.value.look
    Labelled(stringResource(R.string.look_density)) { place ->
        Choice(ListDensity.entries.map { it to stringResource(it.label) }, look.density, { d -> editor.look { it.copy(density = d) } }, place)
    }
    if (look.density != ListDensity.ONE_LINE) Labelled(stringResource(R.string.look_lines)) { place ->
        Choice((1..3).map { it to it.toString() }, look.previewLines, { n -> editor.look { it.copy(previewLines = n) } }, place)
    }
    Labelled(stringResource(R.string.look_rows)) { place ->
        val styles = listOf(
            RowStyle.ONE_CARD to stringResource(R.string.look_rows_one), RowStyle.OWN_CARDS to stringResource(R.string.look_rows_own),
            RowStyle.PLAIN to stringResource(R.string.look_rows_plain),
        )
        Choice(styles, look.rowStyle, { style -> editor.look { it.copy(rowStyle = style) } }, place)
    }
    Labelled(stringResource(R.string.look_icons)) { place ->
        val styles = listOf(
            IconStyle.COLOUR to stringResource(R.string.look_icons_colour), IconStyle.ONE_COLOUR to stringResource(R.string.look_icons_one),
            IconStyle.LINE to stringResource(R.string.look_icons_line),
        )
        Choice(styles, look.iconStyle, { style -> editor.look { it.copy(iconStyle = style) } }, place)
    }
    CardChoice(editor)
    Labelled(stringResource(R.string.look_shape), below = true) { ShapeTiles(look) { shape -> editor.look { it.copy(avatarShape = shape) } } }
    Labelled(stringResource(R.string.look_motion)) { place -> MotionChoice(editor, place) }
    if (look.motion.level == MotionLevel.FULL) Labelled(stringResource(R.string.look_play)) { place -> PlayChoice(editor, place) }
    if (look.motion.level == MotionLevel.FULL) Labelled(stringResource(R.string.look_highlights), below = true) { place ->
        val marks = listOf(
            ChangeHighlights.ALL to stringResource(DesignR.string.common_all), ChangeHighlights.WHILE_EDITING to stringResource(R.string.look_highlights_editing),
            ChangeHighlights.NONE to stringResource(R.string.look_highlights_none),
        )
        Choice(marks, look.motion.highlights, { which -> editor.look { it.copy(motion = it.motion.copy(highlights = which)) } }, place)
    }
    AppCard {
        ToggleRow(stringResource(R.string.look_pictures), look.pictures, { on -> editor.look { it.copy(pictures = on) } })
        if (look.rowStyle != RowStyle.OWN_CARDS) ToggleRow(stringResource(R.string.look_dividers), look.dividers, { on -> editor.look { it.copy(dividers = on) } }, divider = true)
    }
    AppCard {
        GoRow(DesignR.string.common_tabs_and_categories, TileIcon.TabBarBlur.ref, nav.openTabs, false)
        GoRow(DesignR.string.common_dual_sim, LineIcons.Sim.ref, nav.openDualSim)
        GoRow(DesignR.string.common_home_layout, TileIcon.HomeLayout.ref, nav.openHomeLayout)
        GoRow(DesignR.string.common_developer_options, TileIcon.DeveloperTools.ref, nav.openDeveloperOptions)
    }
}

internal val ListDensity.label: Int
    get() = when (this) {
        ListDensity.ONE_LINE -> R.string.look_density_line
        ListDensity.COMPACT -> R.string.look_density_compact
        ListDensity.NORMAL -> R.string.look_density_normal
        ListDensity.ROOMY -> R.string.look_density_roomy
    }

@Composable
internal fun MotionChoice(editor: Editor, modifier: Modifier = Modifier) {
    val look = editor.value.look
    Choice(
        listOf(
            MotionLevel.FULL to stringResource(R.string.look_motion_full), MotionLevel.REDUCED to stringResource(R.string.look_motion_less),
            MotionLevel.OFF to stringResource(DesignR.string.common_off),
        ),
        look.motion.level, { level -> editor.look { it.copy(motion = it.motion.copy(level = level)) } }, modifier,
    )
}

@Composable
internal fun GoRow(@StringRes title: Int, icon: IconRef, onClick: () -> Unit, divider: Boolean = true, value: String? = null) =
    SettingRow(stringResource(title), value = value, leading = { RowIcon(icon) }, onClick = onClick, divider = divider)

/** SpendSense's tiles have their own colours; a line icon gets a coloured tile. */
@Composable
internal fun RowIcon(icon: IconRef, color: Color = AppTheme.colors.accentTone) =
    if (icon is IconRef.Line) SolidTile(icon, color = color) else AppIcon(icon, size = 32.dp)
