package com.dhananjaytech.messages.data.repo

import com.dhananjaytech.messages.data.dataJson
import com.dhananjaytech.messages.data.db.BlockRow
import com.dhananjaytech.messages.data.db.RuleRow
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.model.AppClock
import com.dhananjaytech.messages.model.BlockRule
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.SortRule
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Tabs and rules inside the exported settings file, under "organiser". */
class OrganiserFile(private val indexer: Indexer, private val store: CategoryStore, private val clock: AppClock) : SettingsExtras {
    @Serializable private data class Organiser(val categories: List<Category> = emptyList(), val rules: List<SortRule> = emptyList(), val blocks: List<BlockRule> = emptyList())

    private val user = indexer.db.user()

    override suspend fun addTo(json: String): String {
        val own = Organiser(store.all(), store.rules(), user.blocks().map(store::block))
        val root = dataJson.parseToJsonElement(json).jsonObject
        return JsonObject(root + (KEY to dataJson.encodeToJsonElement(Organiser.serializer(), own))).toString()
    }

    override suspend fun readFrom(json: String) {
        val own = runCatching { dataJson.parseToJsonElement(json).jsonObject[KEY]?.let { dataJson.decodeFromJsonElement(Organiser.serializer(), it) } }.getOrNull() ?: return
        replace(own)
    }

    override suspend fun reset() = replace(Organiser())

    private suspend fun replace(own: Organiser) = indexer.change {
        store.store(own.categories.ifEmpty { CategoryStore.BUILT_IN })
        user.clearRules()
        own.rules.forEachIndexed { i, rule -> user.put(RuleRow(rule.id, (own.rules.size - i).toLong(), dataJson.encodeToString(SortRule.serializer(), rule))) }
        user.clearBlocks()
        own.blocks.forEach { user.put(BlockRow(it.id, it.kind.name, it.value, it.allow, clock.now())) }
        indexer.forgetRules()
        indexer.sortAll()
    }

    private companion object { const val KEY = "organiser" }
}
