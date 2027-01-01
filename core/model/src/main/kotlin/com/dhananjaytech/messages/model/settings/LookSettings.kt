package com.dhananjaytech.messages.model.settings

import com.dhananjaytech.messages.model.Argb
import com.dhananjaytech.messages.model.argb
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Only records which preset was applied last. The values of each preset belong to the Look feature. */
@Serializable
enum class LookPreset { AURORA, MATERIAL_YOU, PURE_BLACK, COMPACT, LARGE_AND_CLEAR, CLASSIC, CUSTOM }

@Serializable
enum class ThemeMode { LIGHT, DARK, BLACK, AUTO }

/** INTER is Inter for text with Sora titles. PHONE = the phone's own font. */
@Serializable
enum class FontChoice { SORA, INTER, PHONE, SERIF, ROUNDED, MONO }

@Serializable
enum class BubbleShape { ROUND, SOFT, SQUARE, TAIL, CLOUD, PILL }

/** How a chat bubble is filled. */
@Serializable
enum class BubbleFill { SOLID, TINT, OUTLINE }

@Serializable
enum class CardStyle { SOFT, FLAT, OUTLINE, TINTED, GLASS }

/** The look of the code ticket. */
@Serializable
enum class TicketStyle { CLASSIC, PAPER, NIGHT, SUNSET }

/** The tone of backgrounds and cards. */
@Serializable
enum class SurfaceStyle { NEUTRAL, TINTED, COOL }

/** MIXED = round for people, rounded square for companies. */
@Serializable
enum class AvatarShape { MIXED, CIRCLE, ROUNDED, SQUARE, DROP }

/** How much bounce and celebration the animations have. */
@Serializable
enum class Playfulness { CALM, NORMAL, PLAYFUL }

/** Named ListDensity so it is not mixed up with Compose's Density. */
@Serializable
enum class ListDensity { ONE_LINE, COMPACT, NORMAL, ROOMY }

@Serializable
enum class MotionLevel { FULL, REDUCED, OFF }

@Serializable
enum class HapticLevel { OFF, LIGHT, FULL }

/**
 * The app's icon on the phone's home screen. [top] and [bottom] are the two colours of its background,
 * so the Look screen can draw a preview. The icons themselves are in `:app` (res/drawable/ic_launcher_*).
 */
@Serializable
enum class AppIcon(val top: Argb, val bottom: Argb) {
    VIOLET(argb(0xFF7C6BFF), argb(0xFF4A36D6)),
    SUNSET(argb(0xFFFF9A4C), argb(0xFFE0457B)),
    OCEAN(argb(0xFF35C2F0), argb(0xFF2563D9)),
    FOREST(argb(0xFF46D38F), argb(0xFF0F8A6A)),
    NIGHT(argb(0xFF34385A), argb(0xFF0D0E1A)),
}

@Serializable
sealed interface ChatWallpaper {
    @Serializable @SerialName("none") data object None : ChatWallpaper
    @Serializable @SerialName("colour") data class Colour(val colour: Argb) : ChatWallpaper
    /** A pattern drawn by the design module. */
    @Serializable @SerialName("pattern") data class Pattern(val key: String, /** 0 = invisible, 1 = full. */ val strength: Float = 0.24f) : ChatWallpaper
    /** The user's own photo. [dim] 0 = as it is, 1 = fully dimmed. */
    @Serializable @SerialName("photo") data class Photo(val uri: String, val dim: Float = 0.4f) : ChatWallpaper
}

/** Single animations that can be switched off on their own. */
@Serializable
enum class MotionPart { TABS, OPENING, TICKET, CELEBRATION }

@Serializable
enum class TextWeight { LIGHT, NORMAL, BOLD }

/** COLOUR = each icon in its own colour, ONE_COLOUR = all in the accent, LINE = thin lines without fill. */
@Serializable
enum class IconStyle { COLOUR, ONE_COLOUR, LINE }

/** How list rows are held together: all in one card, a card for each row, or no card. */
@Serializable
enum class RowStyle { ONE_CARD, OWN_CARDS, PLAIN }

/** Colours of money in and money out. ORANGE_BLUE is for people who cannot tell red from green. */
@Serializable
enum class MoneyColours { RED_GREEN, ORANGE_BLUE, NONE }

/** What flies when a message is sent: the whole bubble, only its outline (the bubble is there at once), or nothing. */
@Serializable
enum class SendEffect { BUBBLE, OUTLINE, INSTANT }

/** The short marks that show what changed: always, only while the user edits, or never. */
@Serializable
enum class ChangeHighlights { ALL, WHILE_EDITING, NONE }

@Serializable
data class MotionSettings(
    /** The phone's own "remove animations" always wins and gives OFF. */
    val level: MotionLevel = MotionLevel.FULL,
    /** 1 = normal. 0.5 = half speed (slower), 2 = double speed. Developer Options. */
    val speed: Float = 1f,
    val playfulness: Playfulness = Playfulness.NORMAL,
    /** These do not play, whatever [level] says. Empty = all play. */
    val partsOff: Set<MotionPart> = emptySet(),
    val sendEffect: SendEffect = SendEffect.BUBBLE,
    val highlights: ChangeHighlights = ChangeHighlights.ALL,
)

/** The look of the whole app. Saved inside [AppSettings]; also shared alone as a theme file. */
@Serializable
data class LookSettings(
    val preset: LookPreset = LookPreset.AURORA,
    /** Any colour. Ignored while [wallpaperColours] is on. */
    val accent: Argb = argb(0xFF5A48E0),
    val mode: ThemeMode = ThemeMode.AUTO,
    /** AUTO at night: true = black, false = dark. */
    val autoUsesBlack: Boolean = false,
    /** Take colours from the phone's wallpaper (Android 12 and later). */
    val wallpaperColours: Boolean = false,
    val font: FontChoice = FontChoice.INTER,
    /** 1 = normal; 0.85 to 2.0. Multiplies the phone's own text size. */
    val textScale: Float = 1f,
    val bubble: BubbleShape = BubbleShape.ROUND,
    val bubbleFill: BubbleFill = BubbleFill.SOLID,
    /** Null = made from the accent. */
    val sentBubble: Argb? = null,
    val receivedBubble: Argb? = null,
    /** Null = the theme's background. */
    val background: Argb? = null,
    val chatWallpaper: ChatWallpaper = ChatWallpaper.None,
    val density: ListDensity = ListDensity.NORMAL,
    /** Lines of message text under a name in the list: 1 to 3. */
    val previewLines: Int = 1,
    val pictures: Boolean = true,
    val highContrast: Boolean = false,
    val cardStyle: CardStyle = CardStyle.SOFT,
    /** Corner of cards in dp: 0 to 30. */
    val cardCorner: Int = 22,
    val ticketStyle: TicketStyle = TicketStyle.CLASSIC,
    val surfaces: SurfaceStyle = SurfaceStyle.NEUTRAL,
    /** The coloured glow behind pages: 0 = off, 1 = normal, 2 = strong. */
    val glow: Float = 1f,
    val avatarShape: AvatarShape = AvatarShape.MIXED,
    val motion: MotionSettings = MotionSettings(),
    /** Strength of the glass bottom bar: 0 = solid, 1 = strongest. */
    val glass: Float = 0.7f,
    val haptics: HapticLevel = HapticLevel.FULL,
    /** Changing it can close the app for a moment on some phones: Android restarts the home screen entry. */
    val appIcon: AppIcon = AppIcon.VIOLET,
    /** Accent in the dark looks. Null = the same as [accent]. */
    val darkAccent: Argb? = null,
    val fontWeight: TextWeight = TextWeight.NORMAL,
    /** 1 = normal line height. 0.9 to 1.4. */
    val lineSpacing: Float = 1f,
    val iconStyle: IconStyle = IconStyle.COLOUR,
    val rowStyle: RowStyle = RowStyle.ONE_CARD,
    /** Thin lines between list rows. */
    val dividers: Boolean = true,
    val moneyColours: MoneyColours = MoneyColours.RED_GREEN,
    /** Only with [ThemeMode.AUTO]: dark between these two times, in minutes after midnight. Null = the phone decides. */
    val nightFrom: Int? = null,
    val nightTo: Int? = null,
    /** The user's own photo behind Home. Null = none. The file belongs to this phone: it is not part of a shared theme. */
    val homePhoto: ChatWallpaper.Photo? = null,
) {
    /**
     * For [ThemeMode.AUTO]: is it night now? The user's own dark hours when both are set, else the phone's dark mode.
     * The one rule for the app, the previews and single chats. [minuteOfDay] is minutes after midnight.
     */
    fun isNight(phoneDark: Boolean, minuteOfDay: Int): Boolean {
        val from = nightFrom ?: return phoneDark
        val to = nightTo ?: return phoneDark
        return if (from <= to) minuteOfDay in from until to else minuteOfDay >= from || minuteOfDay < to
    }
}

/** The look of one chat. Null = "same as app". */
@Serializable
data class ChatLook(
    val accent: Argb? = null,
    val bubble: BubbleShape? = null,
    val sentBubble: Argb? = null,
    val receivedBubble: Argb? = null,
    val wallpaper: ChatWallpaper? = null,
    val font: FontChoice? = null,
    val textScale: Float? = null,
    val mode: ThemeMode? = null,
    val bubbleFill: BubbleFill? = null,
)

/** A look the user saved under a name, to come back to. */
@Serializable
data class SavedTheme(val name: String, val look: LookSettings)

/** The app look with one chat's choices on top. */
fun LookSettings.with(chat: ChatLook?): LookSettings = if (chat == null) this else copy(
    accent = chat.accent ?: accent,
    wallpaperColours = if (chat.accent != null) false else wallpaperColours,
    bubble = chat.bubble ?: bubble,
    sentBubble = chat.sentBubble ?: sentBubble,
    receivedBubble = chat.receivedBubble ?: receivedBubble,
    chatWallpaper = chat.wallpaper ?: chatWallpaper,
    font = chat.font ?: font,
    textScale = chat.textScale ?: textScale,
    mode = chat.mode ?: mode,
    bubbleFill = chat.bubbleFill ?: bubbleFill,
)
