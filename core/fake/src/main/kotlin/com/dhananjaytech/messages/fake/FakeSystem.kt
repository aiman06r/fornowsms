package com.dhananjaytech.messages.fake

import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.BackupProgress
import com.dhananjaytech.messages.model.BackupRepository
import com.dhananjaytech.messages.model.BackupState
import com.dhananjaytech.messages.model.BackupTarget
import com.dhananjaytech.messages.model.SettingsImport
import com.dhananjaytech.messages.model.ContactRepository
import com.dhananjaytech.messages.model.DriveCopy
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.CodeBlocked
import com.dhananjaytech.messages.model.HealthCheck
import com.dhananjaytech.messages.model.HealthFix
import com.dhananjaytech.messages.model.HealthItem
import com.dhananjaytech.messages.model.HealthResult
import com.dhananjaytech.messages.model.ImportResult
import com.dhananjaytech.messages.model.IndexPhase
import com.dhananjaytech.messages.model.IndexState
import com.dhananjaytech.messages.model.LockRepository
import com.dhananjaytech.messages.model.Participant
import com.dhananjaytech.messages.model.PasswordResult
import com.dhananjaytech.messages.model.RestorePreview
import com.dhananjaytech.messages.model.SettingsRepository
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimChoice
import com.dhananjaytech.messages.model.SimRepository
import com.dhananjaytech.messages.model.SimRule
import com.dhananjaytech.messages.model.SystemRepository
import com.dhananjaytech.messages.model.SystemState
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BackupSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.SettingsCodec
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

class FakeSettings(initial: AppSettings) : SettingsRepository {
    private val state = MutableStateFlow(initial)
    override val settings: StateFlow<AppSettings> = state

    override suspend fun update(change: (AppSettings) -> AppSettings) = state.update(change)
    internal fun change(change: (AppSettings) -> AppSettings) = state.update(change)
    override suspend fun export(): String = SettingsCodec.encode(state.value)
    override suspend fun import(json: String): Boolean = SettingsCodec.decode(json)?.also { state.value = it } != null
    override suspend fun reset() { state.value = AppSettings(startDone = state.value.startDone) }
}

internal class FakeSims(private val graph: FakeAppGraph) : SimRepository {
    private fun named(s: AppSettings) = FakeData.sims.map { sim ->
        val look = s.sims.looks[sim.id.value]
        sim.copy(label = look?.label ?: sim.label, colour = look?.colour ?: sim.colour, shortName = look?.shortName, number = look?.number ?: sim.number)
    }

    override val sims: StateFlow<List<Sim>> = graph.settings.settings.map(::named).stateIn(graph.scope, SharingStarted.Eagerly, named(graph.settings.settings.value))

    private fun pick(choice: SimChoice, sims: List<Sim>, sameSim: Sim?): Sim? = when {
        sims.size == 1 -> sims.single()
        choice.rule == SimRule.FIXED -> sims.firstOrNull { it.id == choice.simId }
        choice.rule == SimRule.SAME_SIM -> sameSim
        else -> null
    }

    override fun replySim(conversationId: ConversationId): Flow<Sim?> = combine(graph.db, graph.settings.settings) { d, s ->
        val sims = named(s)
        val own = s.chats[conversationId]?.simId
        val lastSim = d.messages.filter { it.conversationId == conversationId && it.binnedAt == null }.maxByOrNull { it.at }?.simId
        sims.firstOrNull { it.id == own } ?: pick(s.sims.replyWith, sims, sims.firstOrNull { it.id == lastSim })
    }.distinctUntilChanged()

    override fun newMessageSim(): Flow<Sim?> = graph.settings.settings.map { pick(it.sims.newMessagesWith, named(it), null) }.distinctUntilChanged()
}

internal class FakeContacts(private val graph: FakeAppGraph) : ContactRepository {
    private fun all(): List<Participant> = graph.db.value.conversations
        .filter { it.kind != ConversationKind.COMPANY }.flatMap { it.participants }.filter { it.isSavedContact }.distinctBy { it.address }

    override suspend fun search(text: String, limit: Int): List<Participant> {
        val digits = text.filter(Char::isDigit)
        return all().filter { it.name?.contains(text, true) == true || (digits.isNotEmpty() && it.address.filter(Char::isDigit).contains(digits)) }.take(limit)
    }

    override fun frequent(limit: Int): Flow<List<Participant>> = graph.db.map { all().take(limit) }.distinctUntilChanged()

    /** As in India. */
    override fun numberKey(address: String): String {
        val digits = address.filter(Char::isDigit)
        val home = digits.removePrefix("0")
        return when {
            digits.isEmpty() -> address.trim().lowercase()
            '+' in address -> "+$digits"
            home.length == 10 -> "+91$home"
            digits.length == 12 && digits.startsWith("91") -> "+$digits"
            else -> digits
        }
    }

    override suspend fun named(address: String): Participant =
        all().firstOrNull { numberKey(it.address) == numberKey(address) }?.copy(address = address) ?: Participant(address)
}

internal class FakeBackup(private val graph: FakeAppGraph) : BackupRepository {
    private val flow = MutableStateFlow(BackupState(lastLocalAt = FakeData.dec(24, 23, 0), lastSizeBytes = 4_600_000))
    override val state: StateFlow<BackupState> = flow

    private var stopped = false

    private suspend fun run(restoring: Boolean, target: BackupTarget) {
        val total = graph.db.value.messages.size
        stopped = false
        for (done in listOf(0, total / 2, total)) {
            if (stopped) return
            flow.update { it.copy(running = BackupProgress(restoring, target, done, total), error = null) }
            delay(300)
        }
        flow.update { it.copy(running = null) }
    }

    private fun toSettings(change: (BackupSettings) -> BackupSettings) = graph.settings.change { it.copy(backup = change(it.backup)) }

    override suspend fun backUp(target: BackupTarget) {
        run(false, target)
        val now = graph.clock.now()
        flow.update { if (target == BackupTarget.GOOGLE_DRIVE) it.copy(lastDriveAt = now) else it.copy(lastLocalAt = now) }
    }

    override suspend fun restore(uri: String?, password: String?) = run(true, if (uri == null) BackupTarget.GOOGLE_DRIVE else BackupTarget.LOCAL_FILE)
    override suspend fun importFile(uri: String) = ImportResult(added = 0, alreadyThere = graph.db.value.messages.size, failed = 0)
    override suspend fun exportXml(uri: String) = Unit
    override suspend fun setDriveAccount(account: String?) {
        flow.update { it.copy(driveAccount = account, lastDriveAt = if (account == null) null else it.lastDriveAt) }
        if (account == null) toSettings { it.copy(toDrive = false) }
    }
    override fun cancel() { stopped = true; flow.update { it.copy(running = null) } }

    private val open = MutableStateFlow<ImportResult?>(null)
    private val last = MutableStateFlow<ImportResult?>(null)
    override val openRestore: StateFlow<ImportResult?> = open
    override val lastResult: StateFlow<ImportResult?> = last

    override suspend fun prepareRestore(uri: String?, secret: String?): RestorePreview {
        val messages = graph.db.value.messages
        return RestorePreview(
            createdAt = FakeData.dec(24, 23, 0), device = "Pixel 9", messages = messages.size + 12, new = 12,
            firstDate = messages.minOfOrNull { it.at }, lastDate = messages.maxOfOrNull { it.at }, pictures = 3, locked = password != null,
        )
    }

    override suspend fun startRestore(withSettings: Boolean?) {
        open.value = ImportResult(added = 0, alreadyThere = 0, failed = 0)
        run(true, BackupTarget.LOCAL_FILE)
        open.value = null
        last.value = ImportResult(added = 12, alreadyThere = graph.db.value.messages.size, failed = 0)
    }

    override suspend fun dropRestore() { open.value = null }

    private var password: String? = null
    override val hasPassword: Boolean get() = password != null
    override suspend fun setPassword(password: String, again: String): PasswordResult = when {
        password != again -> PasswordResult.NotTheSame
        password.length < 8 -> PasswordResult.TooShort
        else -> PasswordResult.Saved("7K2M-9QX4-B6TN-W3HC-5RDV-8FJP-2YGZ-4ASE").also { this.password = password; toSettings { it.copy(encrypt = true) } }
    }
    override suspend fun removePassword() { password = null; toSettings { it.copy(encrypt = false, toDrive = false) } }

    override suspend fun exportCsv(uri: String) = Unit
    override suspend fun exportSettings(uri: String) = Unit
    override suspend fun importSettings(uri: String, allowLock: Boolean) = SettingsImport.IMPORTED
    override suspend fun checkFolder() = Unit
    override val isDriveSetUp: Boolean = true
    override fun signInToDrive(email: String?) { flow.update { it.copy(driveAccount = email ?: "asha@example.com") } }

    private val copies = MutableStateFlow(
        listOf(
            DriveCopy("copy-1", "Pixel 9", FakeData.dec(24, 23, 0), 4_600_000, locked = true, thisPhone = true),
            DriveCopy("copy-2", "Pixel 6a", FakeData.dec(2, 9, 30), 3_100_000, locked = true, thisPhone = false),
        ),
    )
    override suspend fun driveCopies(): List<DriveCopy>? = copies.value.takeIf { flow.value.driveAccount != null }
    override suspend fun deleteDriveCopies(ids: Set<String>): Boolean { copies.update { list -> list.filter { it.id !in ids } }; return true }
}

internal class FakeLock(private val graph: FakeAppGraph) : LockRepository {
    private val flow = MutableStateFlow(true)
    private val parts = LockScope.entries.associateWith { MutableStateFlow(true) }
    private val lock get() = graph.settings.settings.value.lock
    override val unlocked: StateFlow<Boolean> = flow
    override fun unlock() {
        parts.values.forEach { it.value = true }
        flow.value = true
    }
    override fun lockNow() {
        parts.forEach { (part, open) -> open.value = !lock.locks(part) }
        flow.value = lock.scope == LockScope.OFF
    }
    override fun unlocked(part: LockScope): StateFlow<Boolean> = parts.getValue(part)
    override fun unlock(part: LockScope) {
        parts.getValue(part).value = true
        if (part == lock.scope) flow.value = true
    }
}

/** Everything is allowed and healthy, except one warning so the health screen has something to show. */
class FakeSystem(initial: SystemState = SystemState(isDefaultSmsApp = true, granted = AppPermission.entries.toSet(), batteryUnrestricted = false)) : SystemRepository {
    val current = MutableStateFlow(initial)
    private val indexFlow = MutableStateFlow(IndexState(IndexPhase.IDLE))
    override val state: StateFlow<SystemState> = current
    override val index: StateFlow<IndexState> = indexFlow

    override suspend fun refresh() = Unit

    override suspend fun rebuildIndex() {
        for (done in 0..4) {
            indexFlow.value = IndexState(IndexPhase.REBUILDING, done * 25, 100)
            delay(200)
        }
        indexFlow.value = IndexState(IndexPhase.IDLE)
    }

    var blocked = emptyList<CodeBlocked>()
    override suspend fun codesBlocked() = blocked

    override suspend fun healthCheck(): List<HealthItem> = HealthCheck.entries.map { check ->
        when (check) {
            HealthCheck.BATTERY -> HealthItem(check, if (current.value.batteryUnrestricted == true) HealthResult.OK else HealthResult.WARNING, HealthFix.BATTERY_SETTINGS)
            HealthCheck.AUTOSTART -> HealthItem(check, HealthResult.UNKNOWN, HealthFix.AUTOSTART_SETTINGS)
            HealthCheck.DEFAULT_APP -> HealthItem(check, if (current.value.isDefaultSmsApp) HealthResult.OK else HealthResult.PROBLEM, HealthFix.DEFAULT_APP)
            else -> HealthItem(check, HealthResult.OK)
        }
    }
}
