package com.dhananjaytech.messages.look.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.Avatar
import com.dhananjaytech.messages.design.component.CodeTicket
import com.dhananjaytech.messages.design.component.IconTile
import com.dhananjaytech.messages.design.component.cardSurface
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.sky
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.toSpec
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.look.common.Editor
import com.dhananjaytech.messages.look.common.LabelledSlider
import com.dhananjaytech.messages.look.common.OptionTile
import com.dhananjaytech.messages.look.common.Tiles
import com.dhananjaytech.messages.model.settings.AppIcon as LauncherIcon
import com.dhananjaytech.messages.model.settings.AvatarShape
import com.dhananjaytech.messages.model.settings.CardStyle
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.TicketStyle
import kotlin.math.roundToInt

private val TicketStyle.label: Int
    get() = when (this) {
        TicketStyle.CLASSIC -> R.string.look_ticket_classic
        TicketStyle.PAPER -> R.string.look_ticket_paper
        TicketStyle.NIGHT -> R.string.look_ticket_night
        TicketStyle.SUNSET -> R.string.look_ticket_sunset
    }

/** The real ticket, drawn small. */
@Composable
internal fun TicketTiles(look: LookSettings, onPick: (TicketStyle) -> Unit) = Tiles(140.dp, maxColumns = 4) {
    for (style in TicketStyle.entries) OptionTile(stringResource(style.label), look.ticketStyle == style, { onPick(style) }, height = 76.dp) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density * 0.5f, 1f)) {
            AppTheme(look.copy(ticketStyle = style, textScale = 1f).toSpec()) {
                Box(Modifier.fillMaxSize().background(AppTheme.colors.background), Alignment.Center) {
                    CodeTicket(
                        stringResource(R.string.look_s_code_for), "482 913", stringResource(R.string.look_s_code_meta), {},
                        Modifier.requiredWidth(290.dp).clearAndSetSemantics {}, timeLeft = 0.7f, onOpen = null,
                    )
                    // Covers the small Copy button, so a tap anywhere picks the tile.
                    Box(Modifier.fillMaxSize().clearAndSetSemantics {}.pointerInput(style) { detectTapGestures { onPick(style) } })
                }
            }
        }
    }
}

private val CardStyle.label: Int
    get() = when (this) {
        CardStyle.SOFT -> R.string.look_card_soft
        CardStyle.FLAT -> R.string.look_card_flat
        CardStyle.OUTLINE -> R.string.look_card_outline
        CardStyle.TINTED -> R.string.look_card_tinted
        CardStyle.GLASS -> R.string.look_card_glass
    }

@Composable
internal fun CardTiles(look: LookSettings, onPick: (CardStyle) -> Unit) = Tiles(84.dp, maxColumns = 5) {
    for (style in CardStyle.entries) OptionTile(stringResource(style.label), look.cardStyle == style, { onPick(style) }, height = 62.dp) {
        AppTheme(look.copy(cardStyle = style, cardCorner = look.cardCorner / 2, textScale = 1f).toSpec()) {
            Box(Modifier.fillMaxSize().sky(), Alignment.Center) { Box(Modifier.width(56.dp).height(36.dp).cardSurface()) }
        }
    }
}

/** The style and the corners of cards. */
@Composable
internal fun CardChoice(editor: Editor, onTouch: () -> Unit = {}, onHold: () -> Unit = onTouch) {
    val look = editor.value.look
    CardTiles(look) { style -> onTouch(); editor.look { it.copy(cardStyle = style) } }
    LabelledSlider(
        stringResource(R.string.look_corners), look.cardCorner.toFloat(), 0f..30f, { v -> onHold(); editor.holdLook { it.copy(cardCorner = v.roundToInt()) } },
        editor::release, valueText = look.cardCorner.toString(), normal = LookSettings().cardCorner.toFloat(),
    )
}

@Composable
internal fun ShapeTiles(look: LookSettings, onPick: (AvatarShape) -> Unit) = Tiles(84.dp, maxColumns = 5) {
    for (shape in AvatarShape.entries) OptionTile(stringResource(shape.label), look.avatarShape == shape, { onPick(shape) }, height = 58.dp) {
        AppTheme(look.copy(avatarShape = shape, textScale = 1f).toSpec()) {
            Row(Modifier.fillMaxSize().background(AppTheme.colors.card), Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                Avatar(stringResource(R.string.look_s_rohan), size = 30.dp)
                IconTile(CategoryIcon.Food.ref, color = CategoryIcon.Food.color, size = 30.dp)
            }
        }
    }
}

private val LauncherIcon.label: Int
    get() = when (this) {
        LauncherIcon.VIOLET -> DesignR.string.common_colour_violet
        LauncherIcon.SUNSET -> R.string.look_icon_sunset
        LauncherIcon.OCEAN -> R.string.look_icon_ocean
        LauncherIcon.FOREST -> R.string.look_icon_forest
        LauncherIcon.NIGHT -> R.string.look_icon_night
    }

/** The icon of the app on the phone's home screen. */
@Composable
internal fun AppIconTiles(value: LauncherIcon, onPick: (LauncherIcon) -> Unit) = Tiles(60.dp, maxColumns = 5) {
    for (icon in LauncherIcon.entries) OptionTile(stringResource(icon.label), icon == value, { onPick(icon) }, height = 56.dp, corner = 18.dp) {
        val white = Color.White
        Box(Modifier.fillMaxSize().drawBehind { drawRect(Brush.linearGradient(listOf(Color(icon.top), Color(icon.bottom)), Offset.Zero, Offset(size.width, size.height))) }, Alignment.Center) {
            Box(Modifier.width(28.dp).height(22.dp).drawBehind {
                drawRoundRect(white, cornerRadius = CornerRadius(8.dp.toPx()), size = Size(size.width, size.height))
            })
            AppIcon(LineIcons.Check, size = 16.dp, tint = Color(icon.bottom))
        }
    }
}
