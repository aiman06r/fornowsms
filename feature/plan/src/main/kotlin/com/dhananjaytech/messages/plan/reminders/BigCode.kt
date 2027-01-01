package com.dhananjaytech.messages.plan.reminders

import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.sensitiveContent
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.tap
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.LocalCodesHiddenWhenShared

/** The delivery code over the whole screen, black on white and at full brightness, for the courier. A tap closes it. */
@Composable
internal fun BigCode(code: String, onClose: () -> Unit) {
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        DisposableEffect(view) {
            (view.parent as? DialogWindowProvider)?.window?.run {
                attributes = attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL }
                addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                WindowCompat.getInsetsController(this, view).run { isAppearanceLightStatusBars = true; isAppearanceLightNavigationBars = true }
            }
            onDispose { }
        }
        val spoken = stringResource(DesignR.string.common_delivery_code_number, code.toList().joinToString(" "))
        Column(
            Modifier.fillMaxSize().sensitiveContent(LocalCodesHiddenWhenShared.current).background(Color.White).tap(stringResource(DesignR.string.common_close), ink = false, onClick = onClose)
                .semantics(mergeDescendants = true) { contentDescription = spoken }.safeDrawingPadding().padding(horizontal = 20.dp),
            Arrangement.Center, Alignment.CenterHorizontally,
        ) {
            AppText(stringResource(DesignR.string.common_delivery_code), style = AppTheme.type.body, color = Color.Black)
            BasicText(
                code, Modifier.fillMaxWidth().weight(1f, fill = false), AppTheme.type.ticketCode.copy(color = Color.Black, textAlign = TextAlign.Center, lineHeight = 1.1.em),
                softWrap = false, maxLines = 1, autoSize = TextAutoSize.StepBased(16.sp, 300.sp, 2.sp),
            )
        }
    }
}
