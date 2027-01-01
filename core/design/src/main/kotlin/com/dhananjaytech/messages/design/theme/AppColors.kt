package com.dhananjaytech.messages.design.theme

import androidx.collection.MutableLongObjectMap
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.abs

/** One full set of colours. Built from a [DesignSpec] by [colorsFor]. */
@Immutable
data class ColorSet(
    val accent: Color,
    /** The accent as a category colour: give it to tiles, tags and the All tab. The same in light and dark. */
    val accentTone: Color,
    val onAccent: Color,
    val accentSoft: Color,
    val onAccentSoft: Color,
    val background: Color,
    val surface: Color,
    val card: Color,
    /** The card as it is painted: see-through in the dark look. */
    val cardFill: Color,
    val cardEdge: Color,
    /** Light on the top rim of a card. */
    val cardRim: Color,
    val ink: Color,
    val inkSoft: Color,
    val track: Color,
    val trackStrong: Color,
    val line: Color,
    val lineSoft: Color,
    val moneyOut: Color,
    val moneyIn: Color,
    /** [moneyOut] on a white label, such as the amount on the code ticket. The same in light and dark. */
    val moneyOutOnWhite: Color,
    /** Whom a code pays, beside [moneyOut]. */
    val payee: Color,
    val warn: Color,
    val warnSoft: Color,
    val error: Color,
    /** The two ends of the code ticket's gradient. */
    val ticketStart: Color,
    val ticketEnd: Color,
    val glowTop: Color,
    val glowSide: Color,
    val glowBottom: Color,
    val shadow: Color,
    val toast: Color,
    val onToast: Color,
    val toastAction: Color,
)

private val Red = Color(0xFFC5121B)

/** The app's colours. Reads are tracked, so only what uses a colour updates when the theme changes. */
@Stable
class AppColors internal constructor(initial: ColorSet, initialDark: Boolean, initialBlack: Boolean) {
    var set: ColorSet by mutableStateOf(initial)
        internal set
    var isDark: Boolean by mutableStateOf(initialDark)
        internal set
    var isBlack: Boolean by mutableStateOf(initialBlack)
        internal set

    /** 0 by day, 1 at night, and between them while the look changes. For what has a colour of its own by day and at night. */
    var night: Float by mutableFloatStateOf(if (initialDark) 1f else 0f)
        internal set

    /** The colour [day] that turns into [dark] together with the look. */
    internal fun byNight(day: Color, dark: Color): Color = when (val now = night) {
        0f -> day
        1f -> dark
        else -> lerp(day, dark, now)
    }

    val accent get() = set.accent
    val accentTone get() = set.accentTone
    val onAccent get() = set.onAccent
    val accentSoft get() = set.accentSoft
    val onAccentSoft get() = set.onAccentSoft
    val background get() = set.background
    val surface get() = set.surface
    val card get() = set.card
    val cardFill get() = set.cardFill
    val cardEdge get() = set.cardEdge
    val cardRim get() = set.cardRim
    val ink get() = set.ink
    val inkSoft get() = set.inkSoft
    val track get() = set.track
    val trackStrong get() = set.trackStrong
    val line get() = set.line
    val lineSoft get() = set.lineSoft
    val moneyOut get() = set.moneyOut
    val moneyIn get() = set.moneyIn
    val moneyOutOnWhite get() = set.moneyOutOnWhite
    val payee get() = set.payee
    val warn get() = set.warn
    val warnSoft get() = set.warnSoft
    val error get() = set.error
    val ticketStart get() = set.ticketStart
    val ticketEnd get() = set.ticketEnd
    val glowTop get() = set.glowTop
    val glowSide get() = set.glowSide
    val glowBottom get() = set.glowBottom
    val shadow get() = set.shadow
    val toast get() = set.toast
    val onToast get() = set.onToast
    val toastAction get() = set.toastAction

    /** The bold red of a scam warning, and what is written on it. The same in every theme. */
    val danger: Color get() = Red
    val dangerBright: Color get() = Color(0xFFE2242B)
    val onDanger: Color get() = Color.White
    val scrim: Color get() = Color(0xFF0A0B14).copy(alpha = if (isDark) 0.62f else 0.42f)

    private val known = MutableLongObjectMap<Tones>()
    private var knownFor: ColorSet? = null
    private var knownDark = -1f

    /**
     * The shades of a category or SIM colour that fit the current theme. They are kept, so ask for them while drawing,
     * inside `drawBehind` or a colour lambda: then a change of theme draws the row again and composes nothing.
     */
    fun tones(color: Color): Tones {
        val now = set
        val dark = night
        if (knownFor !== now || knownDark != dark) {
            known.clear()
            knownFor = now
            knownDark = dark
        }
        return known.getOrPut(color.value.toLong()) {
            when (dark) {
                0f -> tonesOf(color, now.card, false)
                1f -> tonesOf(color, now.card, true)
                else -> lerp(tonesOf(color, now.card, false), tonesOf(color, now.card, true), dark)
            }
        }
    }
}

/** The shades that a tile, chip or detail header makes from one colour. */
@Immutable
data class Tones(
    val base: Color,
    /** Text and icons. */
    val ink: Color,
    /** Background of a tile or chip. */
    val soft: Color,
    val line: Color,
    /** Highlight behind words. */
    val mark: Color,
)

private fun lerp(a: Tones, b: Tones, t: Float) = Tones(a.base, lerp(a.ink, b.ink, t), lerp(a.soft, b.soft, t), lerp(a.line, b.line, t), lerp(a.mark, b.mark, t))

internal fun tonesOf(c: Color, card: Color, dark: Boolean): Tones =
    if (dark) {
        Tones(c, c.mixInto(Color.White, 0.46f), c.mixInto(card, 0.32f), c.mixInto(card, 0.52f), c.copy(alpha = 0.62f))
    } else {
        Tones(c, inkOn(c), c.mixInto(Color.White, 0.15f), c.mixInto(Color.White, 0.30f), c.copy(alpha = 0.26f))
    }

/** Dark enough to read on the soft tint of the same colour, also for yellows. */
private fun inkOn(c: Color): Color {
    val soft = c.mixInto(Color.White, 0.15f)
    var share = 0.78f
    var ink = c.mixInto(Color.Black, share)
    while (contrast(ink, soft) < 4.6f && share > 0.2f) {
        share -= 0.04f
        ink = c.mixInto(Color.Black, share)
    }
    return ink
}

/** White where it can be read well (4.5 to 1), else white or near-black, whichever reads better on [background]. One of the two always has 4.2 or more. */
fun readableOn(background: Color): Color {
    val white = contrast(background, Color.White)
    return if (white >= 4.5f || white >= contrast(background, NearBlack)) Color.White else NearBlack
}

private val NearBlack = Color(0xFF14162B)

internal fun colorsFor(spec: DesignSpec, mode: ThemeMode, pair: AccentPair): ColorSet {
    val black = mode == ThemeMode.Black
    val dark = black || mode == ThemeMode.Dark
    val a = if (dark) pair.dark else pair.light
    var out = when {
        black -> blackBase
        dark -> darkBase
        else -> lightBase
    }
    out = when (spec.surfaces) {
        SurfaceStyle.Neutral -> out
        SurfaceStyle.Cool -> if (dark) out else out.copy(background = Color(0xFFF1F4F8))
        SurfaceStyle.HighContrast -> if (dark) {
            out.copy(ink = Color.White, inkSoft = Color(0xFFDADDE8), line = Color(0xFF6A6E82), lineSoft = Color(0xFF454957), cardEdge = Color(0xFF5A5E70))
        } else {
            out.copy(ink = Color.Black, inkSoft = Color(0xFF33364A), line = Color(0xFF85889A), lineSoft = Color(0xFFC2C4CF), cardEdge = Color(0xFF9A9DAC))
        }
        SurfaceStyle.Tinted -> tinted(out, a, dark, black)
    }
    when (spec.moneyColours) {
        MoneyColours.RedGreen -> Unit
        MoneyColours.OrangeBlue -> out = Color(0xFFA84A00).let { orange ->
            if (dark) out.copy(moneyOut = Color(0xFFFFB067), moneyIn = Color(0xFF8DBBFF), moneyOutOnWhite = orange) else out.copy(moneyOut = orange, moneyIn = Color(0xFF1B5CC4), moneyOutOnWhite = orange)
        }
        MoneyColours.None -> out = out.copy(moneyOut = out.ink, moneyIn = out.ink, moneyOutOnWhite = NearBlack)
    }
    if (spec.background != null) out = out.copy(background = calmed(spec.background, out.ink, out.inkSoft, dark))
    val card = out.card
    // The user's own dark accent colours everything in the dark looks, not only the buttons.
    val own = spec.darkAccent?.takeIf { dark }
    val tone = own ?: pair.light
    val l = own?.let(::underWhite) ?: pair.light
    val violet = own == null && spec.accent == Accent.Swatch(AccentSwatch.Violet)
    val glowA = (if (dark) 0.5f else 0.28f) * spec.glowStrength
    val glowB = (if (dark) 0.14f else 0.17f) * spec.glowStrength
    val top = if (violet) Color(0xFF7B61FF) else tone
    val bottom = if (violet) Color(0xFFEC5FB8) else tone
    val showGlow = spec.glow && !black
    val inkA = readableOn(a)
    val accentInk = if (dark) a.mixInto(Color.White, 0.58f) else inkFor(a, a.mixInto(card, 0.12f))
    return out.copy(
        accent = a,
        accentTone = tone,
        onAccent = if (dark && spec.darkAccent == null) Color(0xFF0B0A1A) else inkA,
        accentSoft = a.mixInto(card, if (dark) 0.20f else 0.12f),
        onAccentSoft = accentInk,
        payee = if (apart(accentInk, out.moneyOut)) accentInk else if (dark) Color(0xFFBDB3FF) else Color(0xFF4A35D9),
        ticketStart = if (dark) l.mixInto(Color.Black, 0.86f) else l,
        ticketEnd = l.mixInto(Color(0xFF12082E), if (dark) 0.50f else 0.62f),
        glowTop = if (showGlow) top.copy(alpha = glowA.coerceIn(0f, 0.9f)) else top.copy(alpha = 0f),
        glowSide = if (showGlow) Color(0xFF1FC7A0).copy(alpha = 0.13f * spec.glowStrength.coerceIn(0f, 2f)) else Color(0x001FC7A0),
        glowBottom = if (showGlow) bottom.copy(alpha = glowB.coerceIn(0f, 0.9f)) else bottom.copy(alpha = 0f),
        toastAction = if (dark) l.mixInto(Color.Black, 0.74f) else pair.dark.mixInto(Color.White, 0.8f),
    )
}

/** True when two inks look like two colours: with a red accent the merchant would have the colour of the amount. */
private fun apart(a: Color, b: Color): Boolean {
    if (minOf(a.saturation(), b.saturation()) < 0.25f) return maxOf(a.saturation(), b.saturation()) >= 0.25f
    val turn = abs(a.hue() - b.hue())
    return minOf(turn, 360f - turn) >= 45f
}

/** [color], dark enough for white text. */
private fun underWhite(color: Color): Color {
    var share = 1f
    var out = color
    while (contrast(Color.White, out) < 4.5f && share > 0.2f) {
        share -= 0.05f
        out = color.mixInto(Color.Black, share)
    }
    return out
}

/** The user's own background, moved toward white or black until text reads well on it. */
private fun calmed(color: Color, ink: Color, soft: Color, dark: Boolean): Color {
    val end = if (dark) Color.Black else Color.White
    var share = 1f
    var out = color
    while ((contrast(ink, out) < 8f || contrast(soft, out) < 4.5f) && share > 0f) {
        share -= 0.05f
        out = color.mixInto(end, share.coerceAtLeast(0f))
    }
    return out
}

/** The accent as text on its own soft tint. */
private fun inkFor(accent: Color, soft: Color): Color {
    var share = 0.74f
    var ink = accent.mixInto(Color.Black, share)
    while (contrast(ink, soft) < 5f && share > 0.2f) {
        share -= 0.04f
        ink = accent.mixInto(Color.Black, share)
    }
    return ink
}

private fun tinted(base: ColorSet, a: Color, dark: Boolean, black: Boolean): ColorSet = when {
    black -> base
    dark -> {
        val card = a.mixInto(Color(0xFF141614), 0.13f)
        base.copy(
            background = a.mixInto(Color(0xFF0B0D0B), 0.07f), card = card, cardFill = card,
            surface = a.mixInto(Color(0xFF121412), 0.10f), track = a.mixInto(Color(0xFF181A18), 0.20f),
            trackStrong = a.mixInto(Color(0xFF1E201E), 0.26f),
            lineSoft = a.mixInto(Color(0xFF1A1C1A), 0.20f), line = a.mixInto(Color(0xFF1A1C1A), 0.28f),
        )
    }
    else -> {
        val card = a.mixInto(Color.White, 0.03f)
        base.copy(
            background = a.mixInto(Color(0xFFFBFCF6), 0.09f), card = card, cardFill = card,
            surface = a.mixInto(Color.White, 0.05f), track = a.mixInto(Color.White, 0.13f),
            trackStrong = a.mixInto(Color.White, 0.18f),
            lineSoft = a.mixInto(Color.White, 0.14f), line = a.mixInto(Color.White, 0.24f), cardEdge = a.mixInto(Color.White, 0.14f),
        )
    }
}

private val lightBase = ColorSet(
    accent = Color.Unspecified, accentTone = Color.Unspecified, onAccent = Color.White, accentSoft = Color.Unspecified, onAccentSoft = Color.Unspecified,
    background = Color(0xFFF8F4EE), surface = Color.White, card = Color.White, cardFill = Color.White,
    cardEdge = Color(0xFFEDEDF1), cardRim = Color(0x00FFFFFF),
    ink = Color(0xFF14162B), inkSoft = Color(0xFF5A5F71),
    track = Color(0xFFF2F2F5), trackStrong = Color(0xFFE6E6EC), line = Color(0xFFE4E4EA), lineSoft = Color(0xFFEDEDF1),
    moneyOut = Color(0xFFC0271B), moneyIn = Color(0xFF147538), moneyOutOnWhite = Color(0xFFC0271B), payee = Color.Unspecified,
    warn = Color(0xFF8A4F06), warnSoft = Color(0xFFFDF0DC), error = Color(0xFFC53434),
    ticketStart = Color.Unspecified, ticketEnd = Color.Unspecified,
    glowTop = Color.Transparent, glowSide = Color.Transparent, glowBottom = Color.Transparent,
    shadow = Color(0xFF14162B),
    toast = Color(0xFF23263A), onToast = Color.White, toastAction = Color(0xFFBDB3FF),
)

private val darkBase = lightBase.copy(
    background = Color(0xFF07080E), surface = Color(0xFF12141C), card = Color(0xFF191B25),
    cardFill = Color(0xD61B1D28), cardEdge = Color(0x13FFFFFF), cardRim = Color(0x26FFFFFF),
    ink = Color(0xFFF2F3FF), inkSoft = Color(0xFFAEB3C4),
    track = Color(0xFF252834), trackStrong = Color(0xFF2F3341), line = Color(0xFF2D3039), lineSoft = Color(0xFF272832),
    moneyOut = Color(0xFFFF7069), moneyIn = Color(0xFF3DDC84),
    warn = Color(0xFFFFCB7A), warnSoft = Color(0xFF33270F), error = Color(0xFFFF8A8A),
    shadow = Color.Black, toast = Color(0xFFECEBFA), onToast = Color(0xFF14162B),
)

private val blackBase = darkBase.copy(
    background = Color.Black, surface = Color(0xFF0B0B0F), card = Color(0xFF101116), cardFill = Color(0xFF101116),
    cardEdge = Color(0xFF1F2027), cardRim = Color(0x14FFFFFF),
    ink = Color(0xFFF5F6FF),
    track = Color(0xFF1B1C24), trackStrong = Color(0xFF262833), line = Color(0xFF24262E), lineSoft = Color(0xFF1C1D24),
    warnSoft = Color(0xFF2A200C),
)

internal fun lerp(a: ColorSet, b: ColorSet, t: Float): ColorSet {
    if (t >= 1f) return b
    fun c(pick: (ColorSet) -> Color) = lerp(pick(a), pick(b), t)
    return ColorSet(
        c { it.accent }, c { it.accentTone }, c { it.onAccent }, c { it.accentSoft }, c { it.onAccentSoft }, c { it.background }, c { it.surface },
        c { it.card }, c { it.cardFill }, c { it.cardEdge }, c { it.cardRim }, c { it.ink }, c { it.inkSoft }, c { it.track },
        c { it.trackStrong }, c { it.line }, c { it.lineSoft }, c { it.moneyOut }, c { it.moneyIn }, c { it.moneyOutOnWhite }, c { it.payee }, c { it.warn }, c { it.warnSoft },
        c { it.error }, c { it.ticketStart }, c { it.ticketEnd }, c { it.glowTop }, c { it.glowSide }, c { it.glowBottom },
        c { it.shadow }, c { it.toast }, c { it.onToast }, c { it.toastAction },
    )
}
