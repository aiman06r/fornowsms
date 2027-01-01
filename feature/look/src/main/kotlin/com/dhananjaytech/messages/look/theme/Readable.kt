package com.dhananjaytech.messages.look.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.dhananjaytech.messages.design.theme.AccentGuard
import com.dhananjaytech.messages.design.theme.ThemeMode as DesignMode
import com.dhananjaytech.messages.design.theme.accentOf
import com.dhananjaytech.messages.design.theme.colorsNow
import com.dhananjaytech.messages.design.theme.contrast
import com.dhananjaytech.messages.design.theme.mixInto
import com.dhananjaytech.messages.design.theme.readableOn
import com.dhananjaytech.messages.design.theme.toSpec
import com.dhananjaytech.messages.model.Argb
import com.dhananjaytech.messages.model.settings.BubbleFill
import com.dhananjaytech.messages.model.settings.LookSettings

/** Small text needs this much. */
internal const val Readable = 4.5f

/** A repaired accent when [colour] is hard to read, or null when it is fine. */
internal fun repairOf(colour: Argb): Argb? =
    if (AccentGuard.check(accentOf(colour)).fixed == null) null else AccentGuard.darkenUntilReadable(Color(colour)).toArgb()

/** The same for a bubble in [colour]. Only a filled one has its text on the colour itself. */
internal fun bubbleRepairOf(colour: Argb?, fill: BubbleFill): Argb? {
    if (colour == null || fill != BubbleFill.SOLID) return null
    val now = Color(colour)
    return if (contrast(readableOn(now), now) >= Readable) null else AccentGuard.darkenUntilReadable(now).toArgb()
}

/** The same for the colour of the dark looks, on the card it stands on. It gets lighter, not darker. */
internal fun darkRepairOf(look: LookSettings): Argb? {
    val now = Color(look.darkAccent ?: return null)
    val spec = look.toSpec(night = true)
    val card = colorsNow(spec, DesignMode.Dark, null).card
    if (contrast(now, card) >= Readable) return null
    return generateSequence(0.95f) { it - 0.05f }.map { now.mixInto(Color.White, it) }.first { contrast(it, card) >= Readable }.toArgb()
}
