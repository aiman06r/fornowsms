package com.dhananjaytech.messages.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.model.settings.AppLanguage
import com.dhananjaytech.messages.model.settings.NotificationButton
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.model.settings.SwipeAction

@Composable
internal fun NotifyMode.label(): String = stringResource(
    when (this) {
        NotifyMode.SOUND -> R.string.settings_mode_sound
        NotifyMode.SILENT -> R.string.settings_mode_silent
        NotifyMode.NONE -> DesignR.string.common_off
    },
)

@Composable
internal fun NotificationButton.label(): String = stringResource(
    when (this) {
        NotificationButton.COPY_CODE -> DesignR.string.common_copy_code
        NotificationButton.MARK_READ -> R.string.settings_button_read
        NotificationButton.REPLY -> R.string.settings_button_reply
        NotificationButton.DELETE -> DesignR.string.common_delete
        NotificationButton.PAID -> R.string.settings_button_paid
        NotificationButton.ARCHIVE -> DesignR.string.common_archive
        NotificationButton.CALL -> DesignR.string.common_call
        NotificationButton.REMIND -> DesignR.string.common_remind_me
    },
)

internal fun NotificationButton.icon(): ImageVector = when (this) {
    NotificationButton.COPY_CODE -> LineIcons.Copy
    NotificationButton.MARK_READ -> LineIcons.MailOpen
    NotificationButton.REPLY -> LineIcons.Reply
    NotificationButton.DELETE -> LineIcons.Trash
    NotificationButton.PAID -> LineIcons.Check
    NotificationButton.ARCHIVE -> LineIcons.Archive
    NotificationButton.CALL -> LineIcons.Phone
    NotificationButton.REMIND -> LineIcons.Bell
}

/** How a swipe action looks, here and in the inbox. */
internal class SwipeLook(val name: Int, val icon: ImageVector, val color: Color, val removes: Boolean = false)

internal fun SwipeAction.look(): SwipeLook = when (this) {
    SwipeAction.NONE -> SwipeLook(R.string.settings_swipe_none, LineIcons.Close, TileTint.Grey)
    SwipeAction.ARCHIVE -> SwipeLook(DesignR.string.common_archive, LineIcons.Archive, TileTint.Violet, removes = true)
    SwipeAction.DELETE -> SwipeLook(DesignR.string.common_delete, LineIcons.Trash, TileTint.Red, removes = true)
    SwipeAction.MARK_READ -> SwipeLook(R.string.settings_swipe_read, LineIcons.MailOpen, TileTint.Blue)
    SwipeAction.PIN -> SwipeLook(DesignR.string.common_pin, LineIcons.Pin, TileTint.Brown)
    SwipeAction.STAR -> SwipeLook(DesignR.string.common_star, LineIcons.Star, TileTint.Gold)
    SwipeAction.SPAM -> SwipeLook(DesignR.string.common_put_in_spam, LineIcons.ShieldAlert, TileTint.Orange, removes = true)
    SwipeAction.CALL -> SwipeLook(DesignR.string.common_call, LineIcons.Phone, TileTint.Green)
    SwipeAction.REMIND -> SwipeLook(DesignR.string.common_remind_me, LineIcons.Bell, TileTint.Teal)
    SwipeAction.MOVE -> SwipeLook(DesignR.string.common_move, LineIcons.Move, TileTint.Pink)
}

@Composable
internal fun SwipeAction.label(): String = stringResource(look().name)

/** Each language in its own script, so a person who opened the wrong one can find the way back. Never translated. */
internal val AppLanguage.ownName: String
    get() = when (this) {
        AppLanguage.ENGLISH -> "English"
        AppLanguage.HINDI -> "हिन्दी"
        AppLanguage.MARATHI -> "मराठी"
        AppLanguage.GUJARATI -> "ગુજરાતી"
        AppLanguage.TAMIL -> "தமிழ்"
        AppLanguage.TELUGU -> "తెలుగు"
        AppLanguage.BENGALI -> "বাংলা"
        AppLanguage.KANNADA -> "ಕನ್ನಡ"
        AppLanguage.MALAYALAM -> "മലയാളം"
        AppLanguage.PUNJABI -> "ਪੰਜਾਬੀ"
    }
