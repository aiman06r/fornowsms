package com.dhananjaytech.messages.settings

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.settings.CleanUpRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

internal class CleanUpCategoriesTest : Stage() {
    @Test fun aDisabledRuleStillUsesItsCategoryUntilDeleted() {
        val graph = graph()
        val used = runBlocking { graph.categories.categories.first() }
            .filter { it.holdsMessages && it.id != CategoryId.PERSONAL }
            .map { CleanUpRule(it.id.value, it.id, 365, on = false) }
        runBlocking { graph.settings.update { it.copy(cleanUp = it.cleanUp.copy(rules = used)) } }
        show { CleanUpScreen(graph, {}) }
        shoot("cleanup_full")
        rule.onNodeWithText("Clean up a category").assertDoesNotExist()
        rule.onNodeWithText("Offers").performClick()
        rule.onNodeWithText("Delete this rule").performClick()
        rule.onNodeWithText("Clean up a category").performClick()
        rule.onNodeWithText("Save").assertExists()
    }
}
