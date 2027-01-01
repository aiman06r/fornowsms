package com.dhananjaytech.messages.look

import com.dhananjaytech.messages.look.screen.CategoryModel
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryRepository
import com.dhananjaytech.messages.model.SortRule
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

internal class CategoryWriteTest : Stage() {
    @Test fun aSlowSaveAllowsOnlyOneWriteAndOneReturn() {
        val base = graph()
        val ready = CompletableDeferred<Unit>()
        var saves = 0
        var deletes = 0
        var returns = 0
        val graph = object : AppGraph by base {
            override val categories = object : CategoryRepository by base.categories {
                override suspend fun saveRule(rule: SortRule) {
                    saves++
                    ready.await()
                }
                override suspend fun delete(id: CategoryId) { deletes++ }
            }
        }
        val model = CategoryModel(graph, null)
        model.edit("Invoices")
        model.addRule(null)
        model.rules.single().text = "SHOP"
        model.save { returns++ }
        model.save { returns++ }
        model.delete { returns++ }
        assertEquals(1, saves)
        assertEquals(0, deletes)
        assertFalse(model.canSave)
        assertEquals(0, returns)
        ready.complete(Unit)
        rule.waitForIdle()
        assertEquals(1, returns)
        assertFalse(model.saving)
    }
}
