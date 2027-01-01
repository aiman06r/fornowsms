package com.dhananjaytech.messages.look.screen

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dhananjaytech.messages.design.phone.SafeWrites
import com.dhananjaytech.messages.look.common.CategoryColours
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.Argb
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryOrigin
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.RulePreview
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SortRule
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

internal enum class RuleKind { SENDER, WORDS, SIM }

/** One rule while it is edited. [fixed] rules were made elsewhere with more than one condition: they are shown and can be switched off or removed. */
@Stable
internal class RuleDraft(val id: String, private val saved: SortRule?) {
    private val first = saved?.conditions?.singleOrNull()
    val fixed: List<RuleCondition>? =
        saved?.conditions?.takeIf { it.size != 1 || first is RuleCondition.SenderIs || first is RuleCondition.KindIs || first is RuleCondition.InTab }
    var kind by mutableStateOf(if (first is RuleCondition.BodyContains) RuleKind.WORDS else if (first is RuleCondition.OnSim) RuleKind.SIM else RuleKind.SENDER)
    var text by mutableStateOf((first as? RuleCondition.SenderContains)?.text ?: (first as? RuleCondition.BodyContains)?.text.orEmpty())
    /** "gas" is then not found in "gasp". A rule of an older version keeps its loose way until the user changes it. */
    var whole by mutableStateOf((first as? RuleCondition.BodyContains)?.whole ?: true)
    var sim by mutableStateOf((first as? RuleCondition.OnSim)?.simId)
    var enabled by mutableStateOf(saved?.enabled ?: true)

    /** A stored rule whose words were cleared. To save would leave the old one at work, unseen. A new empty rule is only left out. */
    fun isBroken(target: CategoryId) = saved != null && rule(target) == null

    /** Null while the rule is not complete. One letter would match nearly everything. */
    fun rule(target: CategoryId): SortRule? {
        if (fixed != null) return saved?.copy(enabled = enabled)
        val words = text.trim()
        val condition = when (kind) {
            RuleKind.SENDER -> words.takeIf { it.length >= 2 }?.let(RuleCondition::SenderContains)
            RuleKind.WORDS -> words.takeIf { it.length >= 2 }?.let { RuleCondition.BodyContains(it, whole) }
            RuleKind.SIM -> sim?.let(RuleCondition::OnSim)
        } ?: return null
        return (saved ?: SortRule(id, target, emptyList())).copy(conditions = listOf(condition), enabled = enabled)
    }
}

/** One category while it is edited. Nothing is stored before [save]. */
internal class CategoryModel(private val graph: AppGraph, categoryId: CategoryId?) : ViewModel() {
    val writes = SafeWrites(viewModelScope)
    val isNew = categoryId == null
    val id = categoryId ?: CategoryId("own-${UUID.randomUUID()}")

    var loading by mutableStateOf(!isNew)
        private set
    /** The category was deleted while its page was open. */
    var gone by mutableStateOf(false)
        private set
    var category by mutableStateOf(Category(id, "", CategoryOrigin.OWN, CategoryColours.first(), "food"))
        private set
    val rules = mutableStateListOf<RuleDraft>()
    var others by mutableStateOf<List<Category>>(emptyList())
        private set

    /** The row size of this tab alone. Null = the same as everywhere. */
    var density by mutableStateOf(graph.settings.settings.value.tabs.density[id])
    private val savedDensity = density
    private var savedCategory = category
    private var savedRules: List<SortRule> = emptyList()

    init {
        viewModelScope.launch {
            val all = graph.categories.categories.first()
            others = all.filter { it.id != id }
            if (isNew) return@launch
            val found = all.firstOrNull { it.id == id }
            if (found == null) gone = true else {
                savedCategory = found
                category = found
                savedRules = graph.categories.rules.first().filter { it.target == id }
                rules += savedRules.map { RuleDraft(it.id, it) }
            }
            loading = false
        }
    }

    fun edit(name: String? = category.name, colour: Argb = category.colour, icon: String = category.iconKey) {
        category = category.copy(name = name, colour = colour, iconKey = icon)
    }

    fun addRule(sim: SimId?) {
        rules += RuleDraft("rule-${UUID.randomUUID()}", null).also { it.sim = sim }
    }

    private fun wanted(): List<SortRule> = rules.mapNotNull { it.rule(id) }
    private fun clean() = category.copy(name = category.name?.trim()?.ifEmpty { null })

    val changed: Boolean get() = clean() != savedCategory.copy(name = savedCategory.name?.ifEmpty { null }) || wanted() != savedRules || density != savedDensity

    /** A category of the user needs a name; a built-in one falls back to its own. */
    val canSave: Boolean get() = !saving && !loading && !gone && changed && rules.none { it.isBroken(id) } && (category.origin != CategoryOrigin.OWN || !category.name.isNullOrBlank())

    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    fun preview(draft: RuleDraft): Flow<RulePreview?> =
        snapshotFlow { draft.rule(id)?.copy(enabled = true) }.debounce { if (it == null) 0 else 250 }
            .flatMapLatest { rule -> if (rule == null) flowOf(null) else graph.categories.preview(rule) }

    var saving by mutableStateOf(false)
        private set

    private fun store(done: () -> Unit, change: suspend () -> Unit) {
        if (saving) return
        saving = true
        writes.write {
            try {
                change()
                done()
            } finally {
                saving = false
            }
        }
    }

    /** [done] runs only when everything is stored. */
    fun save(done: () -> Unit) = store(done) {
        val keep = wanted()
        graph.categories.save(clean())
        val own = density
        if (own != savedDensity) graph.settings.update { it.copy(tabs = it.tabs.copy(density = if (own == null) it.tabs.density - id else it.tabs.density + (id to own))) }
        savedRules.filter { old -> keep.none { it.id == old.id } && rules.none { it.id == old.id } }.forEach { graph.categories.deleteRule(it.id) }
        keep.filter { it !in savedRules }.forEach { graph.categories.saveRule(it) }
    }

    /**
     * The app offers Undo for it. The row size and "Open on" stay in the settings, so they are right again after an
     * undo; without the tab nobody reads them.
     */
    fun delete(done: () -> Unit) = store(done) { graph.categories.delete(id) }
}
