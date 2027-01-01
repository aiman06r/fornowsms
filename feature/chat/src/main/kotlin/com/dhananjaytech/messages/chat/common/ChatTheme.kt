package com.dhananjaytech.messages.chat.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.dhananjaytech.messages.design.component.ChatPattern
import com.dhananjaytech.messages.design.component.chatBackdrop
import com.dhananjaytech.messages.design.component.sky
import com.dhananjaytech.messages.design.theme.AppFont
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.BubbleFill as DesignFill
import com.dhananjaytech.messages.design.theme.BubbleShape as DesignBubble
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.ThemeMode as DesignMode
import com.dhananjaytech.messages.design.theme.accentOf
import com.dhananjaytech.messages.design.theme.appNight
import com.dhananjaytech.messages.model.settings.BubbleFill
import com.dhananjaytech.messages.model.settings.BubbleShape
import com.dhananjaytech.messages.model.settings.ChatLook
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import com.dhananjaytech.messages.model.settings.FontChoice
import com.dhananjaytech.messages.model.settings.ThemeMode

/**
 * The app's look with this chat's own choices on top. Always one theme inside the other, so a first change of the
 * look does not throw the screen's state away.
 */
@Composable
internal fun ChatTheme(look: ChatLook?, /** The user's "Auto" is black at night. */ autoUsesBlack: Boolean, content: @Composable () -> Unit) {
    val app = AppTheme.spec
    val auto = if (!appNight) DesignMode.Light else if (autoUsesBlack) DesignMode.Black else DesignMode.Dark
    val own = remember(app, look, auto) { app.with(look, auto) }
    AppTheme(own, content)
}

internal fun DesignSpec.with(look: ChatLook?, auto: DesignMode): DesignSpec = copy(
    accent = look?.accent?.let(::accentOf) ?: accent,
    // A chat with its own colour keeps it in the dark too.
    darkAccent = if (look?.accent != null) null else darkAccent,
    bubble = look?.bubble?.let {
        when (it) {
            BubbleShape.ROUND -> DesignBubble.Round
            BubbleShape.SOFT -> DesignBubble.Soft
            BubbleShape.SQUARE -> DesignBubble.Square
            BubbleShape.TAIL -> DesignBubble.Tail
            BubbleShape.CLOUD -> DesignBubble.Cloud
            BubbleShape.PILL -> DesignBubble.Pill
        }
    } ?: bubble,
    sentBubble = look?.sentBubble?.let { Color(it) } ?: sentBubble,
    receivedBubble = look?.receivedBubble?.let { Color(it) } ?: receivedBubble,
    bubbleFill = look?.bubbleFill?.let {
        when (it) {
            BubbleFill.SOLID -> DesignFill.Solid
            BubbleFill.TINT -> DesignFill.Tint
            BubbleFill.OUTLINE -> DesignFill.Outline
        }
    } ?: bubbleFill,
    mode = look?.mode?.let {
        when (it) {
            ThemeMode.LIGHT -> DesignMode.Light
            ThemeMode.DARK -> DesignMode.Dark
            ThemeMode.BLACK -> DesignMode.Black
            ThemeMode.AUTO -> auto
        }
    } ?: mode,
    font = look?.font?.let {
        when (it) {
            FontChoice.SORA -> AppFont.Sora
            FontChoice.INTER -> AppFont.Inter
            FontChoice.PHONE -> AppFont.System
            FontChoice.SERIF -> AppFont.Serif
            FontChoice.ROUNDED -> AppFont.Rounded
            FontChoice.MONO -> AppFont.Mono
        }
    } ?: font,
    // The theme around this one has already made the text larger.
    textScale = 1f,
)

/** The page of a chat: the glow, or the user's wallpaper, behind [content]. */
@Composable
internal fun Wallpaper(wallpaper: ChatWallpaper, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val glows = wallpaper is ChatWallpaper.None || wallpaper is ChatWallpaper.Pattern
    Box(modifier.then(if (glows) Modifier.sky() else Modifier.background(AppTheme.colors.background)).chatBackdrop(wallpaper), content = content)
}

/** Loose text such as a date or a delivery mark needs a ground of its own on a colour, a photo or a drawn landscape. */
internal val ChatWallpaper.needsLabelGround: Boolean
    get() = when (this) {
        is ChatWallpaper.Colour, is ChatWallpaper.Photo -> true
        is ChatWallpaper.Pattern -> ChatPattern.of(key).let { it == ChatPattern.Hills || it == ChatPattern.Dusk }
        else -> false
    }
