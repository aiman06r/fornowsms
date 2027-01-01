package com.dhananjaytech.messages.design.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Everything the user can change about the look, as plain values. The app maps its own settings to this. */
@Immutable
data class DesignSpec(
    val accent: Accent = Accent.Swatch(AccentSwatch.Violet),
    val mode: ThemeMode = ThemeMode.System,
    val surfaces: SurfaceStyle = SurfaceStyle.Neutral,
    val textScale: Float = 1f,
    val font: AppFont = AppFont.Inter,
    val density: ListDensity = ListDensity.Cosy,
    val corners: CornerStyle = CornerStyle.Round,
    val glow: Boolean = true,
    val glowStrength: Float = 1f,
    /** 0 is a solid bar, 1 is the full liquid glass. */
    val glass: Float = 1f,
    val bubble: BubbleShape = BubbleShape.Round,
    val bubbleFill: BubbleFill = BubbleFill.Solid,
    val motion: MotionLevel = MotionLevel.Full,
    /** 1 is normal, 2 is twice as fast, 0.5 is half as fast. */
    val motionSpeed: Float = 1f,
    val haptics: HapticLevel = HapticLevel.Normal,
    val cardStyle: CardStyle = CardStyle.Soft,
    /** Null follows [corners]. */
    val cardCorner: Dp? = null,
    val ticketStyle: TicketStyle = TicketStyle.Classic,
    val avatarShape: AvatarShape = AvatarShape.Mixed,
    /** 54 to 76 dp. */
    val barHeight: Dp = 60.dp,
    /** Lines of the message in a list row, 1 to 3. Null follows [density]. */
    val previewLines: Int? = null,
    /** Tiles and avatars in list rows. */
    val showPictures: Boolean = true,
    val playfulness: Playfulness = Playfulness.Normal,
    /** Null is made from the accent. The text on it is always readable. */
    val sentBubble: Color? = null,
    val receivedBubble: Color? = null,
    /** Null is the theme's own. Made lighter or darker until text can be read on it. */
    val background: Color? = null,
    /** The accent in the dark looks. Null is made from [accent]. */
    val darkAccent: Color? = null,
    val textWeight: TextWeight = TextWeight.Normal,
    /** The height of a line of reading text: 1 is normal, 0.9 to 1.4. */
    val lineSpacing: Float = 1f,
    val iconStyle: IconStyle = IconStyle.Colour,
    val rowStyle: RowStyle = RowStyle.OneCard,
    /** Hairlines between rows. */
    val dividers: Boolean = true,
    val moneyColours: MoneyColours = MoneyColours.RedGreen,
    /** Animations that the user switched off one by one. */
    val still: Set<MotionPart> = emptySet(),
    val sendEffect: SendEffect = SendEffect.Bubble,
    val highlights: ChangeHighlights = ChangeHighlights.All,
)

enum class ThemeMode { System, Light, Dark, Black }

enum class SurfaceStyle {
    /** SpendSense's warm paper, or blue-black in the dark. */
    Neutral,

    /** Every surface carries a little of the accent, like Material You. */
    Tinted,

    /** Cool grey-blue paper. */
    Cool,

    /** Pure ink on paper and strong lines, for low vision. */
    HighContrast,
}

enum class AppFont { Inter, Sora, System, Serif, Rounded, Mono }

enum class ListDensity { OneLine, Compact, Cosy, Roomy }

enum class CornerStyle { Round, Soft, Flat, Square }

enum class BubbleShape { Round, Pill, Soft, Sharp, Square, Tail, Cloud }

enum class BubbleFill { Solid, Tint, Outline }

enum class CardStyle { Soft, Flat, Outline, Tinted, Glass }

enum class TicketStyle { Classic, Paper, Night, Sunset }

/** Mixed is a circle for people and a rounded tile for the rest. */
enum class AvatarShape { Mixed, Circle, Rounded, Square, Drop }

enum class TextWeight { Light, Normal, Bold }

/** Colour is SpendSense's pictures, OneColour the same pictures in the accent, Line thin lines without a fill. */
enum class IconStyle { Colour, OneColour, Line }

/** How the rows of a list are held together: see `Modifier.cardSlice`. */
enum class RowStyle { OneCard, OwnCards, Plain }

/** Money out and money in. OrangeBlue is for people who cannot tell red from green. */
enum class MoneyColours { RedGreen, OrangeBlue, None }

/** Tabs: from tab to tab. Opening: a row that grows into its page. Ticket: the tear-off. Celebration: stamps, rings and paper. */
enum class MotionPart { Tabs, Opening, Ticket, Celebration }

/** Calm leaves out stamps and rings, Playful adds confetti. */
enum class Playfulness { Calm, Normal, Playful }

/** What flies when a message is sent: the whole bubble, only its outline (the bubble is there at once), or nothing. */
enum class SendEffect { Bubble, Outline, Instant }

/** The short marks that show what changed: always, only while the user edits, or never. */
enum class ChangeHighlights { All, WhileEditing, None }

enum class MotionLevel { Full, Reduced, Off }

enum class HapticLevel { Off, Light, Normal, Strong }

enum class AccentSwatch(val light: Color, val dark: Color) {
    Violet(Color(0xFF5A48E0), Color(0xFFA99EF5)),
    Blue(Color(0xFF1F62D6), Color(0xFF9CC2FF)),
    Teal(Color(0xFF0B7A75), Color(0xFF6ED9D0)),
    Green(Color(0xFF2C7A39), Color(0xFF8FDB9A)),
    Amber(Color(0xFF9A5B00), Color(0xFFFFC873)),
    Rose(Color(0xFFC02C6B), Color(0xFFFF9CC4)),
    Graphite(Color(0xFF3B4256), Color(0xFFC9CFE0)),
}

/** The one colour that carries the app. */
@Immutable
sealed interface Accent {
    data class Swatch(val swatch: AccentSwatch) : Accent

    /** Any hue, 0 to 360, at a [tone] (lightness in light mode) of 16 to 70. */
    data class Hue(val hue: Float, val tone: Float = 46f) : Accent

    /** An exact colour for light mode; dark mode uses the same hue, made light. */
    data class Custom(val color: Color) : Accent

    /** The phone's wallpaper colours on Android 12 and later, green below that. */
    data object Wallpaper : Accent
}

/** The six ready-made looks. Only the look changes: text size, motion and haptics stay as the user set them. */
enum class Preset {
    Aurora, MaterialYou, PureBlack, Compact, LargeAndClear, ClassicOrganizer;

    fun applyTo(spec: DesignSpec): DesignSpec {
        val base = DesignSpec(motion = spec.motion, motionSpeed = spec.motionSpeed, haptics = spec.haptics, font = spec.font)
        return when (this) {
            Aurora -> base
            MaterialYou -> base.copy(accent = Accent.Wallpaper, surfaces = SurfaceStyle.Tinted, glow = false, bubble = BubbleShape.Pill)
            PureBlack -> base.copy(mode = ThemeMode.Black)
            Compact -> base.copy(density = ListDensity.OneLine, bubble = BubbleShape.Soft)
            LargeAndClear -> base.copy(
                accent = Accent.Swatch(AccentSwatch.Blue), surfaces = SurfaceStyle.HighContrast,
                textScale = 1.25f, glow = false, bubble = BubbleShape.Soft,
            )
            ClassicOrganizer -> base.copy(
                accent = Accent.Swatch(AccentSwatch.Blue), surfaces = SurfaceStyle.Cool,
                corners = CornerStyle.Flat, glow = false, bubble = BubbleShape.Sharp,
            )
        }
    }
}
