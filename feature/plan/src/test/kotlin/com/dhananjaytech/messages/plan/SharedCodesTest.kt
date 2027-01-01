package com.dhananjaytech.messages.plan

import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import com.dhananjaytech.messages.design.theme.LocalCodesHiddenWhenShared
import org.junit.Assert.assertEquals
import org.junit.Test

class SharedCodesTest : Stage() {
    @Test fun parcelAndFullScreenCodeFollowSharingProtection() {
        val graph = graph()
        var hide by mutableStateOf(false)
        lateinit var view: View
        show(waitFor = "Desk lamp", tab = 1) {
            view = LocalView.current
            CompositionLocalProvider(LocalCodesHiddenWhenShared provides hide) {
                RemindersScreen(graph, reminders, contentPadding = bars)
            }
        }
        fun sensitive(v: View) = v.contentSensitivity == View.CONTENT_SENSITIVITY_SENSITIVE
        assertEquals(false, sensitive(view))
        hide = true
        rule.waitForIdle()
        val protectedCard = sensitive(view)
        rule.onNodeWithContentDescription("Copy delivery code 6 0 7 1").performTouchInput { longClick() }
        await("Delivery code 6 0 7 1")
        val dialog = rule.onNodeWithContentDescription("Delivery code 6 0 7 1").fetchSemanticsNode().root as androidx.compose.ui.platform.ViewRootForTest
        assertEquals(true, sensitive(dialog.view))
        assertEquals(true, protectedCard)
        hide = false
        rule.waitForIdle()
        assertEquals(false, sensitive(dialog.view))
        assertEquals(false, sensitive(view))
    }
}
