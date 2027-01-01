package com.dhananjaytech.messages.inbox

import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import com.dhananjaytech.messages.design.theme.LocalCodesHiddenWhenShared
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SharedSearchTest : Stage() {
    @Test fun sharingProtectionFollowsTheCodeInSearch() {
        val graph = graph(Proto.copy(otp = Proto.otp.copy(hideInList = false)))
        var hide by mutableStateOf(false)
        lateinit var view: View
        show {
            view = LocalView.current
            CompositionLocalProvider(LocalCodesHiddenWhenShared provides hide) { SearchScreen(graph, list) }
        }
        // Match near the start so the result excerpt includes the code.
        rule.onNode(hasSetTextAction()).performTextInput("your OTP")
        await("482916", true)
        assertFalse(view.contentSensitivity == View.CONTENT_SENSITIVITY_SENSITIVE)
        hide = true
        rule.waitForIdle()
        assertEquals(View.CONTENT_SENSITIVITY_SENSITIVE, view.contentSensitivity)
    }
}
