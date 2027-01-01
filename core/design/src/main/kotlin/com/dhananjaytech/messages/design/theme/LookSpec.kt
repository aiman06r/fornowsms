package com.dhananjaytech.messages.design.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.AvatarShape as DesignAvatar
import com.dhananjaytech.messages.design.theme.BubbleFill as DesignFill
import com.dhananjaytech.messages.design.theme.BubbleShape as DesignBubble
import com.dhananjaytech.messages.design.theme.CardStyle as DesignCard
import com.dhananjaytech.messages.design.theme.ChangeHighlights as DesignHighlights
import com.dhananjaytech.messages.design.theme.HapticLevel as DesignHaptics
import com.dhananjaytech.messages.design.theme.IconStyle as DesignIcons
import com.dhananjaytech.messages.design.theme.ListDensity as DesignDensity
import com.dhananjaytech.messages.design.theme.MoneyColours as DesignMoney
import com.dhananjaytech.messages.design.theme.MotionLevel as DesignMotion
import com.dhananjaytech.messages.design.theme.MotionPart as DesignPart
import com.dhananjaytech.messages.design.theme.Playfulness as DesignPlay
import com.dhananjaytech.messages.design.theme.RowStyle as DesignRows
import com.dhananjaytech.messages.design.theme.SendEffect as DesignSend
import com.dhananjaytech.messages.design.theme.SurfaceStyle as DesignSurface
import com.dhananjaytech.messages.design.theme.TextWeight as DesignWeight
import com.dhananjaytech.messages.design.theme.ThemeMode as DesignMode
import com.dhananjaytech.messages.design.theme.TicketStyle as DesignTicket
import com.dhananjaytech.messages.model.Argb
import com.dhananjaytech.messages.model.settings.AvatarShape
import com.dhananjaytech.messages.model.settings.BubbleFill
import com.dhananjaytech.messages.model.settings.BubbleShape
import com.dhananjaytech.messages.model.settings.CardStyle
import com.dhananjaytech.messages.model.settings.ChangeHighlights
import com.dhananjaytech.messages.model.settings.FontChoice
import com.dhananjaytech.messages.model.settings.HapticLevel
import com.dhananjaytech.messages.model.settings.IconStyle
import com.dhananjaytech.messages.model.settings.ListDensity
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.MoneyColours
import com.dhananjaytech.messages.model.settings.MotionLevel
import com.dhananjaytech.messages.model.settings.MotionPart
import com.dhananjaytech.messages.model.settings.Playfulness
import com.dhananjaytech.messages.model.settings.RowStyle
import com.dhananjaytech.messages.model.settings.SendEffect
import com.dhananjaytech.messages.model.settings.SurfaceStyle
import com.dhananjaytech.messages.model.settings.TextWeight
import com.dhananjaytech.messages.model.settings.ThemeMode
import com.dhananjaytech.messages.model.settings.TicketStyle

/** The saved look in the words of the design module. */
@Composable
fun LookSettings.toSpec(barHeight: Int = 60): DesignSpec = toSpec(LocalNight.current ?: isSystemInDarkTheme(), barHeight)

/** [night] is the phone's own dark mode, for AUTO. [barHeight] comes from `BottomBarOptions.height`. */
fun LookSettings.toSpec(night: Boolean, barHeight: Int = 60): DesignSpec = DesignSpec(
    accent = designAccent(),
    mode = when (mode) {
        ThemeMode.LIGHT -> DesignMode.Light
        ThemeMode.DARK -> DesignMode.Dark
        ThemeMode.BLACK -> DesignMode.Black
        ThemeMode.AUTO -> if (!night) DesignMode.Light else if (autoUsesBlack) DesignMode.Black else DesignMode.Dark
    },
    surfaces = if (highContrast) DesignSurface.HighContrast else when (surfaces) {
        SurfaceStyle.NEUTRAL -> DesignSurface.Neutral
        SurfaceStyle.TINTED -> DesignSurface.Tinted
        SurfaceStyle.COOL -> DesignSurface.Cool
    },
    textScale = textScale,
    font = when (font) {
        FontChoice.SORA -> AppFont.Sora
        FontChoice.INTER -> AppFont.Inter
        FontChoice.PHONE -> AppFont.System
        FontChoice.SERIF -> AppFont.Serif
        FontChoice.ROUNDED -> AppFont.Rounded
        FontChoice.MONO -> AppFont.Mono
    },
    density = when (density) {
        ListDensity.ONE_LINE -> DesignDensity.OneLine
        ListDensity.COMPACT -> DesignDensity.Compact
        ListDensity.NORMAL -> DesignDensity.Cosy
        ListDensity.ROOMY -> DesignDensity.Roomy
    },
    corners = when {
        cardCorner >= 18 -> CornerStyle.Round
        cardCorner >= 12 -> CornerStyle.Soft
        cardCorner >= 8 -> CornerStyle.Flat
        else -> CornerStyle.Square
    },
    glow = glow > 0f && background == null,
    glowStrength = glow,
    glass = glass,
    bubble = when (bubble) {
        BubbleShape.ROUND -> DesignBubble.Round
        BubbleShape.SOFT -> DesignBubble.Soft
        BubbleShape.SQUARE -> DesignBubble.Square
        BubbleShape.TAIL -> DesignBubble.Tail
        BubbleShape.CLOUD -> DesignBubble.Cloud
        BubbleShape.PILL -> DesignBubble.Pill
    },
    bubbleFill = when (bubbleFill) {
        BubbleFill.SOLID -> DesignFill.Solid
        BubbleFill.TINT -> DesignFill.Tint
        BubbleFill.OUTLINE -> DesignFill.Outline
    },
    motion = when (motion.level) {
        MotionLevel.FULL -> DesignMotion.Full
        MotionLevel.REDUCED -> DesignMotion.Reduced
        MotionLevel.OFF -> DesignMotion.Off
    },
    motionSpeed = motion.speed,
    haptics = when (haptics) {
        HapticLevel.OFF -> DesignHaptics.Off
        HapticLevel.LIGHT -> DesignHaptics.Light
        HapticLevel.FULL -> DesignHaptics.Normal
    },
    cardStyle = when (cardStyle) {
        CardStyle.SOFT -> DesignCard.Soft
        CardStyle.FLAT -> DesignCard.Flat
        CardStyle.OUTLINE -> DesignCard.Outline
        CardStyle.TINTED -> DesignCard.Tinted
        CardStyle.GLASS -> DesignCard.Glass
    },
    cardCorner = cardCorner.dp,
    ticketStyle = when (ticketStyle) {
        TicketStyle.CLASSIC -> DesignTicket.Classic
        TicketStyle.PAPER -> DesignTicket.Paper
        TicketStyle.NIGHT -> DesignTicket.Night
        TicketStyle.SUNSET -> DesignTicket.Sunset
    },
    avatarShape = when (avatarShape) {
        AvatarShape.MIXED -> DesignAvatar.Mixed
        AvatarShape.CIRCLE -> DesignAvatar.Circle
        AvatarShape.ROUNDED -> DesignAvatar.Rounded
        AvatarShape.SQUARE -> DesignAvatar.Square
        AvatarShape.DROP -> DesignAvatar.Drop
    },
    barHeight = barHeight.dp,
    previewLines = previewLines,
    showPictures = pictures,
    playfulness = when (motion.playfulness) {
        Playfulness.CALM -> DesignPlay.Calm
        Playfulness.NORMAL -> DesignPlay.Normal
        Playfulness.PLAYFUL -> DesignPlay.Playful
    },
    sendEffect = when (motion.sendEffect) {
        SendEffect.BUBBLE -> DesignSend.Bubble
        SendEffect.OUTLINE -> DesignSend.Outline
        SendEffect.INSTANT -> DesignSend.Instant
    },
    highlights = when (motion.highlights) {
        ChangeHighlights.ALL -> DesignHighlights.All
        ChangeHighlights.WHILE_EDITING -> DesignHighlights.WhileEditing
        ChangeHighlights.NONE -> DesignHighlights.None
    },
    sentBubble = sentBubble?.let { Color(it) },
    receivedBubble = receivedBubble?.let { Color(it) },
    background = background?.let { Color(it) },
    darkAccent = darkAccent?.let { Color(it) },
    textWeight = when (fontWeight) {
        TextWeight.LIGHT -> DesignWeight.Light
        TextWeight.NORMAL -> DesignWeight.Normal
        TextWeight.BOLD -> DesignWeight.Bold
    },
    lineSpacing = lineSpacing,
    iconStyle = when (iconStyle) {
        IconStyle.COLOUR -> DesignIcons.Colour
        IconStyle.ONE_COLOUR -> DesignIcons.OneColour
        IconStyle.LINE -> DesignIcons.Line
    },
    rowStyle = when (rowStyle) {
        RowStyle.ONE_CARD -> DesignRows.OneCard
        RowStyle.OWN_CARDS -> DesignRows.OwnCards
        RowStyle.PLAIN -> DesignRows.Plain
    },
    dividers = dividers,
    moneyColours = when (moneyColours) {
        MoneyColours.RED_GREEN -> DesignMoney.RedGreen
        MoneyColours.ORANGE_BLUE -> DesignMoney.OrangeBlue
        MoneyColours.NONE -> DesignMoney.None
    },
    still = motion.partsOff.mapTo(HashSet()) {
        when (it) {
            MotionPart.TABS -> DesignPart.Tabs
            MotionPart.OPENING -> DesignPart.Opening
            MotionPart.TICKET -> DesignPart.Ticket
            MotionPart.CELEBRATION -> DesignPart.Celebration
        }
    },
)

/** A colour of our own row has a hand-made partner for dark mode; any other colour gets a computed one. */
fun LookSettings.designAccent(): Accent =
    if (wallpaperColours && wallpaperColoursAvailable) Accent.Wallpaper else accentOf(accent)

fun accentOf(colour: Argb): Accent = swatchOf(colour)?.let { Accent.Swatch(it) } ?: Accent.Custom(Color(colour))

fun swatchOf(colour: Argb): AccentSwatch? = AccentSwatch.entries.firstOrNull { it.light.toArgb() == colour }
