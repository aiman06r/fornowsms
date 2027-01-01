package com.dhananjaytech.messages.start

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.MotionLevel
import com.dhananjaytech.messages.design.theme.toSpec
import com.dhananjaytech.messages.fake.FakeAppGraph
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.ConversationFilter
import com.dhananjaytech.messages.model.ConversationRepository
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.SimRepository
import com.dhananjaytech.messages.model.SystemRepository
import com.dhananjaytech.messages.model.SystemState
import com.dhananjaytech.messages.model.settings.AppSettings
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

/** A phone on its first start: not the default app, nothing allowed yet. */
internal val FirstStart = SystemState(isDefaultSmsApp = false, granted = emptySet(), batteryUnrestricted = true)

/** The same phone after the role was given, with everything it brings. */
internal val AllSet = SystemState(isDefaultSmsApp = true, granted = AppPermission.entries.toSet(), batteryUnrestricted = true)

internal fun firstStartGraph(
    system: SystemState = FirstStart,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
): FakeAppGraph = FakeAppGraph(scope = scope, settings = AppSettings()).also { it.system.current.value = system }

/** The fake graph with a reading of old messages in progress, and as many SIMs as [sims] says. */
internal class StagedGraph(
    private val base: FakeAppGraph,
    index: IndexState = IndexState(IndexPhase.IDLE),
    sims: Int = 2,
    /** How many chats the phone holds. Null = those of the fake. */
    chats: Int? = null,
) : AppGraph by base {
    override val conversations: ConversationRepository = if (chats == null) base.conversations else object : ConversationRepository by base.conversations {
        override fun count(filter: ConversationFilter): Flow<Int> = flowOf(chats)
    }
    val reading = MutableStateFlow(index)
    override val system: SystemRepository = object : SystemRepository by base.system {
        override val index: StateFlow<IndexState> = reading
    }
    override val sims: SimRepository = if (sims == 2) base.sims else object : SimRepository by base.sims {
        override val sims: StateFlow<List<Sim>> = MutableStateFlow(base.sims.sims.value.take(sims))
    }
}

/** A phone without space: every change of a setting fails as the settings store does there. */
internal class FullPhone(base: FakeAppGraph) : AppGraph by base {
    override val settings: SettingsRepository = object : SettingsRepository by base.settings {
        override suspend fun update(change: (AppSettings) -> AppSettings) = throw IOException("No space left on device")
    }
}

@Composable
internal fun Themed(graph: AppGraph, motion: MotionLevel = MotionLevel.Off, content: @Composable () -> Unit) {
    val settings by graph.settings.settings.collectAsState()
    AppTheme(settings.look.toSpec(night = false).copy(motion = motion), content)
}

/** Saved state that opens first start on [step]. */
internal fun onStep(step: Step, source: Source = Source.ORGANIZER, opened: Boolean = false): List<String> =
    listOf(step.name, source.name, if (opened) "1" else "0", "0", "1", "")
