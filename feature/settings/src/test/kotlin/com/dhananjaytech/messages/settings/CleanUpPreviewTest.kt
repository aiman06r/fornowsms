package com.dhananjaytech.messages.settings

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CleanUpRepository
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.CleanUpRule
import com.dhananjaytech.messages.model.settings.CleanUpSettings
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

internal class CleanUpPreviewTest : Stage() {
    @Test fun expiredOffersAloneCanBePreviewedAndCleaned() {
        val graph = graph(AppSettings(cleanUp = CleanUpSettings(deleteExpiredOffers = true)))
        graph.clock.time += 20 * 86_400_000L
        show { CleanUpScreen(graph, {}) }
        shoot("cleanup_expired")
        rule.onNodeWithText("Clean up now · 1").performClick()
        rule.onNodeWithText("Clean up now").assertIsNotEnabled()
    }

    @Test fun changingAgeWaitsForTheNewCountBeforeSaving() {
        val base = graph()
        val delayed = MutableSharedFlow<Int>(replay = 1)
        val graph = object : AppGraph by base {
            override val cleanUp = object : CleanUpRepository by base.cleanUp {
                override fun preview(rule: CleanUpRule) = if (rule.olderThanDays == 7) delayed else flowOf(0)
            }
        }
        val categories = runBlocking { graph.categories.categories.first() }.filter { it.id == CategoryId.OFFERS }
        var saves = 0
        show { RuleEditor(graph, CleanUpRule("a", CategoryId.OFFERS, 365), categories, false, false, { saves++ }, {}) }
        rule.onNodeWithText("Save").assertIsEnabled()
        rule.onNodeWithText("7 days").performClick()
        rule.onNodeWithText("Save").assertIsNotEnabled()
        delayed.tryEmit(42)
        rule.onNodeWithText("Save").performClick()
        rule.onNodeWithText("Delete 42 messages for good?").assertExists()
        assertEquals(0, saves)
    }
}
