package com.dhananjaytech.messages.settings

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.EmptyState
import com.dhananjaytech.messages.design.component.IconRef
import com.dhananjaytech.messages.design.component.Page
import com.dhananjaytech.messages.design.component.PageHeader
import com.dhananjaytech.messages.design.component.SearchField
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ToastHost
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.glass.DockContent
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.design.motion.entrance
import com.dhananjaytech.messages.design.motion.rememberEntrance
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.AppPermission
import com.dhananjaytech.messages.model.BackupError
import com.dhananjaytech.messages.model.BackupTarget
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.HealthCheck
import com.dhananjaytech.messages.model.HealthFix
import com.dhananjaytech.messages.model.HealthResult
import com.dhananjaytech.messages.model.HealthItem
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BackupSchedule
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LookPreset
import com.dhananjaytech.messages.model.settings.OtpAutoDelete
import com.dhananjaytech.messages.model.settings.SwipeAction
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** One row of Settings. [words] help the search; [inside] are settings on its page that the search can name. */
internal class Entry(
    val icon: IconRef,
    val color: Color,
    val title: String,
    val value: String?,
    val words: String,
    val inside: List<String>,
    val move: IconMove,
    val open: () -> Unit,
)

internal class Hit(val entry: Entry, val title: String, val value: String?)

/** Rows whose name or words match, then single settings inside the pages. Every typed word must start a word: "lock" does not find "clock". */
internal fun find(entries: List<Entry>, query: String): List<Hit> {
    val words = query.lowercase().split(' ').filter(String::isNotBlank)
    if (words.isEmpty()) return emptyList()
    fun fits(text: String) = text.lowercase().split(' ', '-', '(').let { parts -> words.all { word -> parts.any { it.startsWith(word) } } }
    val rows = entries.filter { fits(it.title + " " + it.words) }.map { Hit(it, it.title, it.value) }
    val inside = entries.flatMap { entry -> entry.inside.filter(::fits).map { Hit(entry, it, entry.title) } }
    return rows + inside
}

private enum class SubPage { SENDING, MOVING }

@Composable
internal fun SettingsHome(graph: AppGraph, nav: SettingsNav, modifier: Modifier, contentPadding: PaddingValues, onScrolled: (Boolean) -> Unit) {
    var sub by rememberSaveable { mutableStateOf<SubPage?>(null) }
    val motion = AppTheme.motion
    BackHandler(sub != null) { sub = null }
    AnimatedContent(
        sub, modifier,
        transitionSpec = {
            val side = if (targetState != null) 1 else -1
            (slideInHorizontally(motion.tween(300)) { side * it / 10 } + fadeIn(motion.fade(300))) togetherWith
                (slideOutHorizontally(motion.tween(180)) { -side * it / 10 } + fadeOut(motion.fade(180)))
        },
        label = "settings",
    ) { page ->
        when (page) {
            null -> Root(
                graph, nav, contentPadding, onScrolled,
                openSending = { nav.openSending?.invoke() ?: run { sub = SubPage.SENDING } },
                openMoving = { nav.openMoving?.invoke() ?: run { sub = SubPage.MOVING } },
            )
            SubPage.SENDING -> SendingPage(graph, { sub = null }, extra = contentPadding)
            SubPage.MOVING -> MovingPage(graph, { sub = null }, nav.openBackup, extra = contentPadding)
        }
    }
}

@Composable
private fun Root(graph: AppGraph, nav: SettingsNav, contentPadding: PaddingValues, onScrolled: (Boolean) -> Unit, openSending: () -> Unit, openMoving: () -> Unit) {
    val settings = graph.settingsNow()
    val page = rememberPageState(graph)
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val scroll = rememberScrollState()
    BarLink(scroll, onScrolled)
    val health = rememberHealth(graph)
    val groups = groups(graph, settings, nav, openSending, openMoving, health, searching = query.isNotBlank())
    // The cards rise only on the first visit, not each time the user comes back from a page.
    var visited by rememberSaveable { mutableStateOf(false) }
    val entrance = rememberEntrance(once = !visited)
    val first = remember { !visited }
    LaunchedEffect(Unit) { visited = true }
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val bottom = maxOf(safe.calculateBottomPadding(), contentPadding.calculateBottomPadding())
    Page {
        Column(
            Modifier.fillMaxSize().gutters().padding(top = maxOf(topInset(), contentPadding.calculateTopPadding())).imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PageHeader(stringResource(DesignR.string.common_settings), Modifier.widthIn(max = WIDEST + 24.dp))
            SearchField(
                query, { query = it }, stringResource(R.string.settings_search),
                Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp).widthIn(max = WIDEST), onSearch = { focus.clearFocus() },
            )
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 12.dp).padding(bottom = bottom + 16.dp)
                    .wrapContentWidth().widthIn(max = WIDEST).fillMaxWidth(),
                Arrangement.spacedBy(12.dp),
            ) {
                if (query.isBlank()) {
                    NeedsAttention(graph, page, health.orEmpty(), settings, nav.openBackup)
                    groups.forEachIndexed { card, group ->
                        AppCard(Modifier.entrance(entrance, card)) {
                            group.forEachIndexed { i, entry -> EntryRow(entry.icon, entry.color, entry.title, entry.value, i == 0, entry.open, entry.move, card + i, first) }
                        }
                    }
                } else {
                    val hits = find(groups.flatten(), query)
                    if (hits.isEmpty()) EmptyState(stringResource(DesignR.string.common_nothing_found), LineIcons.Search.ref)
                    else AppCard { hits.forEachIndexed { i, hit -> EntryRow(hit.entry.icon, hit.entry.color, hit.title, hit.value, i == 0, hit.entry.open) } }
                }
            }
        }
        ToastHost(page.toast, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + 14.dp))
    }
}

/** A tap on the open tab goes to the top, and the bar hears which way the page scrolls. */
@Composable
private fun BarLink(scroll: ScrollState, onScrolled: (Boolean) -> Unit) {
    val motion = AppTheme.motion
    val scope = rememberCoroutineScope()
    val tell by rememberUpdatedState(onScrolled)
    DockContent(onReselect = { scope.launch { if (motion.full) scroll.animateScrollTo(0) else scroll.scrollTo(0) } })
    LaunchedEffect(scroll) {
        snapshotFlow {
            when {
                !scroll.canScrollBackward || scroll.lastScrolledBackward -> false
                scroll.lastScrolledForward -> true
                else -> null
            }
        }.filterNotNull().distinctUntilChanged().collect { tell(it) }
    }
}

/** Takes the parts of an [Entry], not the entry: that is new at each change of the page, and then every row would draw again. */
@Composable
private fun EntryRow(
    icon: IconRef, color: Color, title: String, value: String?, first: Boolean, open: () -> Unit,
    move: IconMove? = null, index: Int = 0, play: Boolean = false,
) {
    val tile = if (move == null) Modifier else Modifier.movesOnce(move, index, play)
    SettingRow(title, value = value, leading = { Box(tile) { RowTile(icon, color) } }, onClick = open, divider = !first)
}

/** Show only failures the user can repair. Keep warnings and diagnostics in Message check. */
@Composable
private fun NeedsAttention(graph: AppGraph, page: PageState, health: List<HealthItem>, settings: AppSettings, openBackup: () -> Unit) {
    val system by graph.system.state.collectAsStateWithLifecycle()
    val backup by graph.backup.state.collectAsStateWithLifecycle()
    val askDefault = rememberDefaultAppRequest(graph)
    val owner = rememberOwnerGate(graph)
    val pickFolder = rememberBackupFolder(graph, page)
    var password by remember { mutableStateOf(false) }
    if (password) PasswordSheet(settings.backup.encrypt, settings.backup.toDrive, graph.backup, {}) { password = false }
    val context = LocalContext.current
    fun failed(check: HealthCheck) = health.any { it.check == check && it.result == HealthResult.PROBLEM }
    val fixes = buildList {
        if (!system.isDefaultSmsApp) {
            add(Fix(DesignR.string.common_set_default_app, askDefault))
        } else if (AppPermission.SMS !in system.granted || failed(HealthCheck.SMS_PERMISSION)) {
            add(Fix(DesignR.string.common_sms_access_is_off) { context.openPermissions() })
        }
        if (failed(HealthCheck.SIM)) add(Fix(R.string.settings_no_active_sim) { context.openSimSettings() })
        val notificationsOff = AppPermission.NOTIFICATIONS !in system.granted || failed(HealthCheck.NOTIFICATIONS_ALLOWED)
        if (notificationsOff || failed(HealthCheck.NOTIFICATION_SOUND)) {
            val label = if (notificationsOff) DesignR.string.common_allow_notifications else R.string.settings_channel_off
            add(Fix(label) { context.openFirst(context.pagesFor(HealthFix.NOTIFICATION_SETTINGS)) })
        }
        if (failed(HealthCheck.BATTERY)) {
            add(Fix(R.string.settings_check_battery_bad) { context.openFirst(context.pagesFor(HealthFix.BATTERY_SETTINGS)) })
        }
        if (backup.running == null) for (target in BackupTarget.entries) {
            if (target == BackupTarget.GOOGLE_DRIVE && !settings.backup.toDrive) continue
            val error = backup.problemOf(target) ?: continue
            // Network retries run automatically. The live permission checks above supersede old errors.
            val action: () -> Unit = when (error) {
                BackupError.NO_NETWORK, BackupError.STOPPED, BackupError.NOT_DEFAULT_APP, BackupError.SMS_ACCESS_OFF, BackupError.NOT_SET_UP -> continue
                BackupError.FOLDER_LOST -> ({ owner(pickFolder) })
                BackupError.SIGN_IN_NEEDED -> ({ owner { graph.backup.signInToDrive(backup.driveAccount) } })
                BackupError.PASSWORD_NEEDED -> ({ owner { password = true } })
                BackupError.NO_SPACE -> if (target == BackupTarget.LOCAL_FILE) ({ context.openStorage() }) else openBackup
                else -> openBackup
            }
            add(Fix(error.words(target), action))
        }
    }.distinctBy { it.name }
    if (fixes.isNotEmpty()) AppCard {
        fixes.forEachIndexed { i, fix ->
            LinkRow(LineIcons.Alert.ref, stringResource(fix.name), fix.run, color = TileTint.Red, first = i == 0)
        }
    }
}

/** Asks Android to make this the default SMS app and reads the answer. */
@Composable
internal fun rememberDefaultAppRequest(graph: AppGraph): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(StartActivityForResult()) { scope.launch { graph.system.refresh() } }
    return { context.defaultAppRequest()?.let(launcher::launch) }
}

/** The result of the health check, read again each time the page comes to the front. [onRead] also hears a result that did not change. */
@Composable
internal fun rememberHealth(graph: AppGraph, round: Int = 0, onRead: () -> Unit = {}): List<HealthItem>? {
    var items by remember(graph) { mutableStateOf<List<HealthItem>?>(null) }
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(graph, round) {
        val job = scope.launch {
            graph.system.refresh()
            items = graph.system.healthCheck()
            onRead()
        }
        onPauseOrDispose { job.cancel() }
    }
    return items
}

/** The words of the search are read only while [searching]: they are four times the texts that the page shows. */
@Composable
private fun groups(graph: AppGraph, s: AppSettings, nav: SettingsNav, openSending: () -> Unit, openMoving: () -> Unit, health: List<HealthItem>?, searching: Boolean): List<List<Entry>> {
    val categories by graph.categories.categories.collectAsStateWithLifecycle(emptyList())
    val sims by graph.sims.sims.collectAsStateWithLifecycle()
    val messageCheck by remember(graph) { graph.system.messageCheck }.collectAsStateWithLifecycle(null)
    val blocked by graph.spam.blockRules.collectAsStateWithLifecycle(emptyList())
    val off = stringResource(DesignR.string.common_off)
    val on = stringResource(R.string.settings_on)

    val daysLeft = daysLeftToMove(graph.clock)

    @Composable
    fun entry(icon: IconRef, color: Color, title: Int, value: String?, words: Int, inside: List<Int>, move: IconMove = IconMove.NOD, open: () -> Unit) =
        Entry(
            icon, color, stringResource(title), value, if (searching) stringResource(words) else "",
            if (searching) inside.map { stringResource(it) } else emptyList(), move, open,
        )

    val toFix = health?.let { items -> items.count { it.toFix } + (messageCheck?.toFix ?: 0) }
    val healthText = when (toFix) {
        null -> null
        0 -> stringResource(R.string.settings_health_working)
        else -> pluralStringResource(R.plurals.settings_to_fix, toFix, toFix)
    }

    val messages = listOfNotNull(
        entry(
            TileIcon.Notifications.ref, TileTint.Red, R.string.settings_notifications, null, R.string.settings_find_notifications,
            listOf(R.string.settings_codes_always, R.string.settings_lock_text, R.string.settings_buttons, R.string.settings_quiet, R.string.settings_vibrate, R.string.settings_preview, R.string.settings_sticky), IconMove.SWING, nav.openNotifications,
        ),
        entry(
            LineIcons.Send.ref, TileTint.Teal, R.string.settings_sending, null, R.string.settings_find_sending,
            listOf(
                R.string.settings_delay, R.string.settings_signature, DesignR.string.common_enter_key_sends, R.string.settings_quick_replies, R.string.settings_scheduled,
                R.string.settings_delivery, R.string.settings_group_mms,
            ),
            IconMove.SLIDE, openSending,
        ),
        entry(
            LineIcons.Swipe.ref, TileTint.Brown, R.string.settings_swipes,
            listOf(s.swipes.toRight, s.swipes.toLeft).filter { it != SwipeAction.NONE }.map { it.label() }.joinToString().ifEmpty { off },
            R.string.settings_find_swipes, emptyList(), IconMove.SLIDE, nav.openSwipes,
        ),
        if (sims.size < 2) null else entry(
            LineIcons.Sim.ref, TileTint.Blue, DesignR.string.common_dual_sim, sims.joinToString { it.label ?: it.carrier },
            R.string.settings_find_sim, emptyList(), open = nav.openDualSim,
        ),
    )
    val look = listOf(
        entry(TileIcon.Customise.ref, TileTint.Violet, DesignR.string.common_look, stringResource(s.look.preset.title()), R.string.settings_find_look, emptyList(), IconMove.TURN, nav.openLook),
        entry(
            LineIcons.TextSelect.ref, TileTint.Blue, DesignR.string.common_text_size, stringResource(DesignR.string.common_percent, (s.look.textScale * 100).roundToInt()),
            R.string.settings_find_text_size, emptyList(), open = nav.openTextSize ?: nav.openLook,
        ),
        entry(
            TileIcon.CategoryIcons.ref, TileTint.Violet, DesignR.string.common_tabs_and_categories, categories.count { !it.hidden }.takeIf { it > 0 }?.toString(),
            R.string.settings_find_tabs, emptyList(), open = nav.openTabs,
        ),
        entry(LineIcons.Home.ref, TileTint.Orange, DesignR.string.common_home_layout, null, R.string.settings_find_home, emptyList(), open = nav.openHomeLayout ?: nav.openDeveloperOptions),
        entry(
            LineIcons.Globe.ref, TileTint.Pink, DesignR.string.common_language, s.language.app?.ownName ?: stringResource(R.string.settings_language_phone),
            R.string.settings_find_language, listOf(R.string.settings_time_format), IconMove.TURN, nav.openLanguage,
        ),
    )
    val safety = listOf(
        entry(
            LineIcons.ShieldAlert.ref, TileTint.Red, R.string.settings_blocked, blocked.count { !it.allow }.takeIf { it > 0 }?.toString(),
            R.string.settings_find_blocked,
            listOf(R.string.settings_allow_list, R.string.settings_strictness, R.string.settings_scam_warnings, DesignR.string.common_warn_before_links), open = nav.openBlocked,
        ),
        entry(
            TileIcon.PrivacyLock.ref, TileTint.Violet, R.string.settings_lock, stringResource(if (s.lock.parts.size > 1 && !s.lock.locks(LockScope.WHOLE_APP)) R.string.settings_on else s.lock.scope.title()), R.string.settings_find_lock,
            listOf(R.string.settings_lock_chats, R.string.settings_lock_after, R.string.settings_lock_recents, DesignR.string.common_hide_codes_in_list) +
                if (Build.VERSION.SDK_INT >= 35) listOf(R.string.settings_hide_sharing) else emptyList(), IconMove.CLOSE, nav.openLock,
        ),
    )
    val yours = listOfNotNull(
        entry(
            TileIcon.BackupRestore.ref, TileTint.Blue, R.string.settings_backup, stringResource(s.backup.schedule.title()), R.string.settings_find_backup,
            listOf(
                DesignR.string.common_google_drive, R.string.settings_backup_password, DesignR.string.common_restore_a_backup, R.string.settings_import,
                R.string.settings_export, R.string.settings_pictures, R.string.settings_test_backup,
            ),
            open = nav.openBackup,
        ),
        // Gone with the other app. "Import messages" on the page "Backup" stays.
        if (daysLeft == null) null else entry(
            TileIcon.ImportTransactions.ref, TileTint.Blue, R.string.settings_moving, daysLeft.asDaysLeft(), R.string.settings_find_moving, emptyList(), IconMove.SLIDE, openMoving,
        ),
        entry(
            LineIcons.Clock.ref, TileTint.Orange, R.string.settings_clean_up,
            if (s.otp.autoDelete == OtpAutoDelete.NEVER && s.cleanUp.rules.none { it.on }) off else on, R.string.settings_find_clean_up,
            listOf(R.string.settings_codes_after, R.string.settings_offers_expired, DesignR.string.common_recycle_bin, R.string.settings_bin_days), IconMove.TURN, nav.openCleanUp,
        ),
    )
    val help = listOfNotNull(
        entry(
            TileIcon.PermissionDiagnostics.ref, TileTint.Green, R.string.settings_health, healthText, R.string.settings_find_health,
            listOf(R.string.settings_test_send), open = nav.openHealth,
        ),
        entry(
            TileIcon.About.ref, TileTint.Grey, R.string.settings_about, null, R.string.settings_find_about,
            listOf(R.string.settings_policy, R.string.settings_licences, R.string.settings_reset), open = nav.openAbout,
        ),
        if (!s.developer.shown) null else entry(
            TileIcon.LearningControls.ref, TileTint.Grey, DesignR.string.common_developer_options, null, R.string.settings_find_developer, emptyList(), IconMove.TURN, nav.openDeveloperOptions,
        ),
        entry(LineIcons.Chart.ref, TileTint.Violet, DesignR.string.common_try_our_expense_tracker, null, R.string.settings_find_spendsense, emptyList(), open = nav.openSpendSense),
    )
    return listOf(messages, look, safety, yours, help)
}

private fun LookPreset.title() = when (this) {
    LookPreset.AURORA -> DesignR.string.common_preset_aurora
    LookPreset.MATERIAL_YOU -> DesignR.string.common_preset_material
    LookPreset.PURE_BLACK -> R.string.settings_preset_black
    LookPreset.COMPACT -> DesignR.string.common_preset_compact
    LookPreset.LARGE_AND_CLEAR -> R.string.settings_preset_large
    LookPreset.CLASSIC -> DesignR.string.common_preset_classic
    LookPreset.CUSTOM -> DesignR.string.common_preset_own
}

internal fun BackupSchedule.title() = when (this) {
    BackupSchedule.OFF -> DesignR.string.common_off
    BackupSchedule.DAILY -> DesignR.string.common_daily
    BackupSchedule.WEEKLY -> DesignR.string.common_weekly
    BackupSchedule.MONTHLY -> DesignR.string.common_monthly
}

internal fun LockScope.title() = when (this) {
    LockScope.OFF -> DesignR.string.common_off
    LockScope.WHOLE_APP -> R.string.settings_lock_app
    LockScope.MONEY -> DesignR.string.common_money
    LockScope.CHOSEN_CHATS -> R.string.settings_lock_chats
}

/** The tab of a category cannot be "All" here: it holds no messages of its own. */
internal val com.dhananjaytech.messages.model.Category.holdsMessages: Boolean get() = id != CategoryId.ALL
