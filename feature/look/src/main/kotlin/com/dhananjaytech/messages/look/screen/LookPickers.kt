package com.dhananjaytech.messages.look.screen

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.ChatBubble
import com.dhananjaytech.messages.design.component.ChatPattern
import com.dhananjaytech.messages.design.component.ToastState
import com.dhananjaytech.messages.design.component.chatBackdrop
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.toSpec
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.look.common.AccentColours
import com.dhananjaytech.messages.look.common.Choice
import com.dhananjaytech.messages.look.common.ColourActions
import com.dhananjaytech.messages.look.common.ColourRow
import com.dhananjaytech.messages.look.common.GuardStrip
import com.dhananjaytech.messages.look.common.LabelledSlider
import com.dhananjaytech.messages.look.common.OptionTile
import com.dhananjaytech.messages.look.common.Tiles
import com.dhananjaytech.messages.look.theme.WallpaperFiles
import com.dhananjaytech.messages.look.theme.bubbleRepairOf
import com.dhananjaytech.messages.model.Argb
import com.dhananjaytech.messages.model.argb
import com.dhananjaytech.messages.model.settings.BubbleFill
import com.dhananjaytech.messages.model.settings.BubbleShape
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import com.dhananjaytech.messages.model.settings.FontChoice
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.ThemeMode
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

internal val BubbleShape.label: Int
    get() = when (this) {
        BubbleShape.ROUND -> R.string.look_bubble_round
        BubbleShape.SOFT -> R.string.look_bubble_soft
        BubbleShape.SQUARE -> R.string.look_bubble_square
        BubbleShape.TAIL -> R.string.look_bubble_tail
        BubbleShape.CLOUD -> R.string.look_bubble_cloud
        BubbleShape.PILL -> R.string.look_bubble_pill
    }

/** Each shape as a small real bubble in the colours of [look]. */
@Composable
internal fun BubbleTiles(look: LookSettings, value: BubbleShape?, onPick: (BubbleShape) -> Unit) = Tiles(84.dp, maxColumns = 6) {
    for (shape in BubbleShape.entries) OptionTile(stringResource(shape.label), shape == value, { onPick(shape) }, height = 58.dp) {
        AppTheme(look.copy(bubble = shape, textScale = 1f).toSpec()) {
            Box(Modifier.fillMaxSize().background(AppTheme.colors.background), Alignment.Center) {
                ChatBubble(true, Modifier.size(width = 54.dp, height = 34.dp)) {}
            }
        }
    }
}

@Composable
internal fun FillChoice(value: BubbleFill?, onPick: (BubbleFill) -> Unit) = Choice(
    listOf(
        BubbleFill.SOLID to stringResource(R.string.look_fill_solid), BubbleFill.TINT to stringResource(R.string.look_fill_tint),
        BubbleFill.OUTLINE to stringResource(R.string.look_fill_outline),
    ),
    value, { fill -> fill?.let(onPick) },
)

@Composable
internal fun ModeChoice(value: ThemeMode?, onPick: (ThemeMode) -> Unit) = Choice(
    listOf(
        ThemeMode.LIGHT to stringResource(DesignR.string.common_mode_light), ThemeMode.DARK to stringResource(DesignR.string.common_mode_dark),
        ThemeMode.BLACK to stringResource(DesignR.string.common_mode_black), ThemeMode.AUTO to stringResource(DesignR.string.common_auto),
    ),
    value, { mode -> mode?.let(onPick) },
)

internal val FontChoice.label: Int
    get() = when (this) {
        FontChoice.SORA -> R.string.look_font_sora
        FontChoice.INTER -> R.string.look_font_inter
        FontChoice.PHONE -> R.string.look_font_phone
        FontChoice.SERIF -> R.string.look_font_serif
        FontChoice.ROUNDED -> R.string.look_font_rounded
        FontChoice.MONO -> R.string.look_font_mono
    }

/** The first letter of the scripts that not every font has. */
internal fun sampleLetters(language: String): String = when (language) {
    "hi", "mr" -> "Aa अ"
    "bn" -> "Aa অ"
    "ta" -> "Aa அ"
    "te" -> "Aa అ"
    "kn" -> "Aa ಅ"
    "ml" -> "Aa അ"
    "gu" -> "Aa અ"
    "pa" -> "Aa ਅ"
    else -> "Aa"
}

@Composable
internal fun FontTiles(look: LookSettings, value: FontChoice?, onPick: (FontChoice) -> Unit) = Tiles(84.dp, maxColumns = 6) {
    val letters = sampleLetters(LocalConfiguration.current.locales[0].language)
    for (font in FontChoice.entries) OptionTile(stringResource(font.label), font == value, { onPick(font) }, height = 58.dp) {
        AppTheme(look.copy(font = font, textScale = 1f).toSpec()) {
            Box(Modifier.fillMaxSize().background(AppTheme.colors.card), Alignment.Center) { AppText(letters, style = AppTheme.type.figure, maxLines = 1) }
        }
    }
}

/** The smallest to the largest text size, in steps of 5 %. */
@Composable
internal fun TextSizeSlider(value: Float, onHold: (Float) -> Unit, onDone: () -> Unit) = LabelledSlider(
    stringResource(DesignR.string.common_text_size), value, 0.85f..2f, { onHold((it * 20).roundToInt() / 20f) }, onDone,
    valueText = "${(value * 100).roundToInt()}%", steps = 22, normal = 1f,
)

/** Asks for a photo and keeps a copy of it. [onPhoto] gets the address of the copy. */
@Composable
internal fun rememberPhotoPicker(toast: ToastState, onPhoto: suspend (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val failed = stringResource(R.string.look_photo_failed)
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri: Uri? ->
        if (uri != null) scope.launch { WallpaperFiles.keep(context, uri)?.let { onPhoto(it) } ?: toast.show(failed) }
    }
    return { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
}

/** The user's own photo behind Home. It is darker than in a chat from the start, because names stand on it. */
@Composable
internal fun HomePhoto(look: LookSettings, toast: ToastState, onPick: (ChatWallpaper.Photo?) -> Unit, onHold: (ChatWallpaper.Photo) -> Unit, onRelease: () -> Unit) {
    val photo = look.homePhoto
    val pickPhoto = rememberPhotoPicker(toast) { onPick(ChatWallpaper.Photo(it, HomeDim)) }
    AppText(stringResource(R.string.look_home_photo), Modifier.padding(start = 6.dp, top = 6.dp).semantics { heading() }, AppTheme.type.label)
    Tiles(76.dp, maxColumns = 8) {
        WallpaperTile(look, R.string.look_wall_none, ChatWallpaper.None, photo == null, bubble = false) { onPick(null) }
        WallpaperTile(look, DesignR.string.common_photo, photo ?: ChatWallpaper.None, photo != null, icon = true, onClick = pickPhoto)
    }
    if (photo != null) LabelledSlider(
        stringResource(R.string.look_wall_dim), photo.dim, 0f..0.9f, { onHold(photo.copy(dim = it)) }, onRelease,
        valueText = "${(photo.dim * 100).roundToInt()}%", normal = HomeDim,
    )
}

private const val HomeDim = 0.6f

private val Paper: List<Argb> = listOf(0xFFE9E4FF, 0xFFDFECFF, 0xFFDDF3EA, 0xFFFFEBD6, 0xFFFFE1EA, 0xFF14162B).map(::argb)

/** The drawn wallpapers, a plain colour and the user's own photo with their strength. [value] null = same as the app. */
@Composable
internal fun WallpaperPicker(
    look: LookSettings, value: ChatWallpaper?, toast: ToastState,
    onPick: (ChatWallpaper) -> Unit, onHold: (ChatWallpaper) -> Unit, onRelease: () -> Unit,
) {
    val pickPhoto = rememberPhotoPicker(toast) { onPick(ChatWallpaper.Photo(it)) }
    val pattern = value as? ChatWallpaper.Pattern
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        Tiles(76.dp, maxColumns = 8) {
            WallpaperTile(look, R.string.look_wall_none, ChatWallpaper.None, value == ChatWallpaper.None) { onPick(ChatWallpaper.None) }
            for (one in ChatPattern.entries) {
                val now = ChatWallpaper.Pattern(one.key, pattern?.strength ?: ChatWallpaper.Pattern(one.key).strength)
                WallpaperTile(look, one.label, now.copy(strength = 0.7f), pattern?.key == one.key) { onPick(now) }
            }
            val colour = value as? ChatWallpaper.Colour ?: ChatWallpaper.Colour(Paper.first())
            WallpaperTile(look, R.string.look_wall_colour, colour, value is ChatWallpaper.Colour) { onPick(colour) }
            val photo = value as? ChatWallpaper.Photo
            WallpaperTile(look, DesignR.string.common_photo, photo ?: ChatWallpaper.None, photo != null, icon = true, onClick = pickPhoto)
        }
        when (value) {
            is ChatWallpaper.Pattern -> LabelledSlider(
                stringResource(R.string.look_wall_strength), value.strength, 0.08f..1f, { onHold(value.copy(strength = it)) }, onRelease,
                valueText = "${(value.strength * 100).roundToInt()}%", normal = ChatWallpaper.Pattern(value.key).strength,
            )
            is ChatWallpaper.Photo -> LabelledSlider(
                stringResource(R.string.look_wall_dim), value.dim, 0f..0.9f, { onHold(value.copy(dim = it)) }, onRelease,
                valueText = "${(value.dim * 100).roundToInt()}%", normal = ChatWallpaper.Photo(value.uri).dim,
            )
            is ChatWallpaper.Colour -> ColourRow(
                Paper, value.colour, ColourActions({ c, _ -> onPick(ChatWallpaper.Colour(c)) }, { onHold(ChatWallpaper.Colour(it)) }, onRelease),
            )
            else -> Unit
        }
    }
}

@Composable
private fun WallpaperTile(look: LookSettings, label: Int, wallpaper: ChatWallpaper, selected: Boolean, icon: Boolean = false, bubble: Boolean = true, onClick: () -> Unit) =
    OptionTile(stringResource(label), selected, onClick, height = 72.dp) {
        AppTheme(look.copy(textScale = 1f).toSpec()) {
            Box(Modifier.fillMaxSize().background(AppTheme.colors.background).chatBackdrop(wallpaper), Alignment.Center) {
                if (icon) AppIcon(LineIcons.Image, size = 26.dp, tint = AppTheme.colors.ink)
                else if (bubble) ChatBubble(true, Modifier.width(34.dp).height(18.dp)) {}
            }
        }
    }

private val ChatPattern.label: Int
    get() = when (this) {
        ChatPattern.Dots -> R.string.look_wall_dots
        ChatPattern.Kolam -> R.string.look_wall_kolam
        ChatPattern.Lines -> R.string.look_wall_lines
        ChatPattern.Dusk -> R.string.look_wall_dusk
        ChatPattern.Hills -> R.string.look_wall_hills
    }

/** The own colours of a bubble; the first choice follows the look. [fill] says where its text stands. */
@Composable
internal fun BubbleColourRow(value: Argb?, fill: BubbleFill, auto: String, onPick: (Argb?) -> Unit, onHold: (Argb) -> Unit, onRelease: () -> Unit) {
    ColourRow(AccentColours.take(6), value, ColourActions({ c, _ -> onPick(c) }, onHold, onRelease), auto = auto, onAuto = { onPick(null) })
    val repaired = remember(value, fill) { bubbleRepairOf(value, fill) }
    GuardStrip(repaired != null, { onPick(repaired) })
}
