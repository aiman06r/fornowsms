package com.dhananjaytech.messages.settings

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.AppIcon
import com.dhananjaytech.messages.design.component.AppSheet
import com.dhananjaytech.messages.design.component.AppText
import com.dhananjaytech.messages.design.component.SettingRow
import com.dhananjaytech.messages.design.component.SmallButton
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.design.text.Times
import com.dhananjaytech.messages.design.text.rememberTimes
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.readableOn
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.FailedMessage
import com.dhananjaytech.messages.model.HealthCheck
import com.dhananjaytech.messages.model.HealthFix
import com.dhananjaytech.messages.model.HealthItem
import com.dhananjaytech.messages.model.HealthResult
import com.dhananjaytech.messages.model.MessageCheck
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun HealthPage(graph: AppGraph, back: () -> Unit, modifier: Modifier) {
    val page = rememberPageState(graph)
    val context = LocalContext.current
    var round by remember { mutableIntStateOf(0) }
    var reads by remember { mutableIntStateOf(0) }
    val items = rememberHealth(graph, round) { reads++ }
    var steps by remember { mutableStateOf(false) }
    // "Fix all": the checks that still wait for their turn.
    var walk by remember { mutableStateOf(emptyList<HealthCheck>()) }
    val messages by remember(graph) { graph.system.messageCheck }.collectAsStateWithLifecycle(null)
    val times = rememberTimes(graph.clock, graph.settingsNow().language.use24Hour)
    var failed by remember { mutableStateOf(false) }
    var readAgain by remember { mutableStateOf(false) }
    val askDefault = rememberDefaultAppRequest(graph)
    val askNotify = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        if (granted) round++ else context.openFirst(context.pagesFor(HealthFix.NOTIFICATION_SETTINGS))
    }

    fun fix(item: HealthItem) {
        when (val fix = item.fix) {
            HealthFix.DEFAULT_APP -> askDefault()
            HealthFix.AUTOSTART_SETTINGS -> steps = true
            HealthFix.REBUILD_INDEX -> page.finish { graph.system.rebuildIndex(); round++ }
            HealthFix.NOTIFICATION_SETTINGS -> {
                val notAsked = Build.VERSION.SDK_INT >= 33 && item.check == HealthCheck.NOTIFICATIONS_ALLOWED
                if (notAsked) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) else context.openFirst(context.pagesFor(fix))
            }
            null -> Unit
            else -> context.openFirst(context.pagesFor(fix))
        }
    }

    /** Opens the next check that is still open. Each has one turn, also when the user came back without a repair. */
    fun next() {
        while (walk.isNotEmpty()) {
            val check = walk.first()
            walk = walk.drop(1)
            items?.firstOrNull { it.check == check && it.canBeFixed }?.let { return fix(it) }
        }
    }
    // Coming back from a page of the phone reads the checks again, and then the next one opens.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(reads) {
        if (walk.isEmpty() || steps) return@LaunchedEffect
        delay(200)
        // A page of the phone is already on its way: the return from it comes here again.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) next()
    }

    SettingsPage(stringResource(R.string.settings_health), back, modifier, page.toast) {
        Verdict(items, messages?.toFix ?: 0)
        if (items != null) AppCard {
            items.forEachIndexed { i, item -> CheckRow(item, i) { walk = emptyList(); fix(item) } }
        }
        val open = items.orEmpty().filter { it.canBeFixed }
        if (open.size > 1) AppButton(stringResource(R.string.settings_fix_all), { walk = open.map { it.check }; next() }, Modifier.fillMaxWidth())
        messages?.let { MessagesCard(it, { failed = true }) { readAgain = true } }
        TestCard()
        AppCard { LinkRow(TileIcon.PermissionDiagnostics.ref, stringResource(R.string.settings_steps_title), { steps = true }, first = true) }
    }
    if (steps) StepsSheet(PhoneMaker.current) { steps = false; round++ }
    if (readAgain) ReadAgainQuestion({ readAgain = false }) { readAgain = false; page.finish { graph.system.rebuildIndex(); round++ } }
    if (failed) FailedSheet(messages?.failed.orEmpty(), times, graph.clock.now(), { page.finish { graph.system.readFailedAgain() } }) { failed = false }
}

internal val HealthItem.toFix get() = result == HealthResult.PROBLEM || result == HealthResult.WARNING
private val HealthItem.canBeFixed get() = toFix && fix != null

/** Messages that the phone has and the app neither shows nor failed to read. */
internal val MessageCheck.missing get() = (onPhone - here - failed.size).coerceAtLeast(0)
internal val MessageCheck.toFix get() = (if (missing > 0) 1 else 0) + if (failed.isEmpty()) 0 else 1

/** Android's count beside ours: the proof that no message was left out. */
@Composable
internal fun MessagesCard(check: MessageCheck, onFailed: () -> Unit, onReadAgain: () -> Unit) = AppCard {
    val unread = check.failed.size
    val missing = check.missing
    val again = stringResource(R.string.settings_read_again_yes)
    if (missing > 0) SettingRow(
        pluralStringResource(R.plurals.settings_messages_missing, missing, count(missing)), leading = { MarkPlace(HealthResult.WARNING, TileTint.Gold) },
        trailing = { SmallButton(again, onReadAgain, soft = true) },
    ) else if (unread == 0) SettingRow(pluralStringResource(R.plurals.settings_messages_here, check.here, count(check.here)), leading = { MarkPlace(HealthResult.OK, TileTint.Green) })
    if (unread > 0) SettingRow(
        pluralStringResource(R.plurals.settings_messages_failed, unread, count(unread)), leading = { MarkPlace(HealthResult.WARNING, TileTint.Gold) }, onClick = onFailed, divider = missing > 0,
    )
}

@Composable
private fun MarkPlace(result: HealthResult, color: Color) = Box(Modifier.size(TILE), Alignment.Center) { DrawnMark(result, color, 28.dp) }

@Composable
private fun FailedSheet(failed: List<FailedMessage>, times: Times, now: Long, onAgain: () -> Unit, onDismiss: () -> Unit) {
    AppSheet(onDismiss, title = pluralStringResource(R.plurals.settings_messages_failed, failed.size, count(failed.size))) { closer ->
        FailedList(failed, times, now)
        AppButton(stringResource(DesignR.string.common_try_again), { onAgain(); closer.close { } }, Modifier.fillMaxWidth().padding(top = 12.dp))
    }
}

@Composable
internal fun FailedList(failed: List<FailedMessage>, times: Times, now: Long) = AppCard {
    failed.forEachIndexed { i, message ->
        SettingRow(message.sender ?: stringResource(R.string.settings_sender_unknown), value = message.at?.let { times.nearTime(it, now) }, leading = { RowTile(LineIcons.File.ref, TileTint.Grey) }, divider = i > 0)
    }
}

@Composable
private fun Verdict(items: List<HealthItem>?, messagesToFix: Int) {
    val worst = items?.maxOfOrNull { if (it.result == HealthResult.UNKNOWN) HealthResult.OK else it.result }?.let { if (messagesToFix > 0) maxOf(it, HealthResult.WARNING) else it }
    val open = items.orEmpty().count { it.toFix } + messagesToFix
    val colors = AppTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(vertical = 14.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
    ) {
        val color = when (worst) {
            null -> colors.inkSoft
            HealthResult.OK, HealthResult.UNKNOWN -> TileTint.Green
            HealthResult.WARNING -> TileTint.Gold
            HealthResult.PROBLEM -> TileTint.Red
        }
        DrawnMark(worst, color, 72.dp, delayMillis = STEP * items.orEmpty().size, fills = true)
        AppText(
            when (worst) {
                null -> stringResource(R.string.settings_checking)
                HealthResult.OK, HealthResult.UNKNOWN ->
                    stringResource(if (items.any { it.result == HealthResult.UNKNOWN }) R.string.settings_health_no_problem else R.string.settings_health_good)
                else -> androidx.compose.ui.res.pluralStringResource(R.plurals.settings_health_open, open, open)
            },
            Modifier.padding(horizontal = 12.dp).semantics { heading() }, AppTheme.type.sheetTitle, align = TextAlign.Center,
        )
    }
}

/** From one tick to the next, in milliseconds. */
private const val STEP = 60

/**
 * A round mark whose tick or "!" is drawn by one stroke. Without a result it is an empty ring. With [fills] the colour
 * first grows from the middle: the large mark that closes a row of small ones.
 */
@Composable
internal fun DrawnMark(result: HealthResult?, color: Color, size: Dp, delayMillis: Int = 0, fills: Boolean = false) {
    val motion = AppTheme.motion
    val drawn = remember { Animatable(if (motion.full) 0f else 1f) }
    LaunchedEffect(result) {
        if (result == null) return@LaunchedEffect
        if (motion.full) drawn.snapTo(0f)
        drawn.animateTo(1f, motion.tween(if (fills) 360 else 180, delay = delayMillis))
    }
    Box(
        Modifier.size(size).drawWithCache {
            val s = this.size.minDimension
            val path = Path().apply {
                if (result == HealthResult.OK) {
                    moveTo(s * 0.29f, s * 0.52f); lineTo(s * 0.44f, s * 0.66f); lineTo(s * 0.72f, s * 0.36f)
                } else {
                    moveTo(s * 0.5f, s * 0.26f); lineTo(s * 0.5f, s * 0.56f)
                }
            }
            val measure = PathMeasure().apply { setPath(path, false) }
            val part = Path()
            val stroke = Stroke(s * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val ink = readableOn(color)
            onDrawBehind {
                if (result == null || result == HealthResult.UNKNOWN) {
                    drawCircle(color.copy(alpha = 0.5f), s / 2 - stroke.width, style = Stroke(stroke.width * 0.6f))
                    return@onDrawBehind
                }
                val grown = if (fills) (drawn.value * 2f).coerceAtMost(1f) else 1f
                val line = if (fills) (drawn.value * 2f - 1f).coerceAtLeast(0f) else drawn.value
                if (grown < 1f) drawCircle(color.copy(alpha = 0.5f), s / 2 - stroke.width, style = Stroke(stroke.width * 0.6f))
                drawCircle(color, s / 2 * grown)
                part.reset()
                measure.getSegment(0f, measure.length * line, part, true)
                drawPath(part, ink, style = stroke)
                if (result != HealthResult.OK) drawCircle(ink, s * 0.055f, Offset(s / 2, s * 0.72f), alpha = line)
            }
        },
    )
}

@Composable
private fun CheckRow(item: HealthItem, index: Int, onFix: () -> Unit) {
    val good = item.result == HealthResult.OK
    // The app cannot see this one, so it is a way to look and no result.
    if (item.result == HealthResult.UNKNOWN) return TwoLines(
        { Box(Modifier.size(TILE), Alignment.Center) { AppIcon(LineIcons.Help, size = 24.dp, tint = AppTheme.colors.inkSoft) } },
        stringResource(item.check.title()), stringResource(R.string.settings_check_yourself), index > 0, arrow = true, onClick = onFix,
    )
    val state = stringResource(
        when (item.result) {
            HealthResult.OK -> R.string.settings_result_ok
            HealthResult.WARNING -> R.string.settings_result_warning
            HealthResult.PROBLEM -> R.string.settings_result_problem
            HealthResult.UNKNOWN -> R.string.settings_check_yourself
        },
    )
    SettingRow(
        stringResource(item.title()), divider = index > 0, value = if (good || item.fix != null) null else state,
        leading = {
            Box(Modifier.size(TILE).semantics { this[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription] = listOf(state) }, Alignment.Center) {
                DrawnMark(
                    item.result,
                    when (item.result) {
                        HealthResult.OK -> TileTint.Green
                        HealthResult.WARNING -> TileTint.Gold
                        HealthResult.PROBLEM -> TileTint.Red
                        HealthResult.UNKNOWN -> AppTheme.colors.inkSoft
                    },
                    28.dp, delayMillis = STEP * index,
                )
            }
        },
        trailing = if (good || item.fix == null) null else ({
            SmallButton(stringResource(DesignR.string.common_fix), onFix, soft = true)
        }),
    )
}

/** "Battery not restricted" beside a warning would say the opposite of what is true. */
private fun HealthItem.title() = when {
    check != HealthCheck.BATTERY -> check.title()
    result == HealthResult.PROBLEM -> R.string.settings_check_battery_bad
    result == HealthResult.WARNING -> R.string.settings_check_battery_look
    else -> check.title()
}

private fun HealthCheck.title() = when (this) {
    HealthCheck.DEFAULT_APP -> R.string.settings_check_default
    HealthCheck.SMS_PERMISSION -> R.string.settings_check_sms
    HealthCheck.NOTIFICATIONS_ALLOWED -> R.string.settings_check_notifications
    HealthCheck.NOTIFICATION_SOUND -> R.string.settings_check_sound
    HealthCheck.BATTERY -> R.string.settings_check_battery
    HealthCheck.AUTOSTART -> R.string.settings_check_autostart
    HealthCheck.EXACT_ALARMS -> R.string.settings_check_alarms
    HealthCheck.SIM -> R.string.settings_check_sim
    HealthCheck.INDEX -> R.string.settings_check_index
}

@Composable
internal fun StepsSheet(maker: PhoneMaker, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AppSheet(onDismiss, title = stringResource(R.string.settings_steps_title)) { closer ->
        Steps(maker)
        AppButton(
            stringResource(DesignR.string.common_open_settings),
            { context.openFirst(context.pagesFor(HealthFix.AUTOSTART_SETTINGS, maker)); closer.close { } },
            Modifier.fillMaxWidth().padding(top = 16.dp),
        )
    }
}

@Composable
internal fun Steps(maker: PhoneMaker) {
    val app = stringResource(DesignR.string.app_name)
    AppCard {
        stringArrayResource(maker.steps).forEachIndexed { i, step ->
            SettingRow(step.format(app), divider = i > 0, leading = { Box(Modifier.size(TILE), Alignment.Center) { AppText("${i + 1}", style = AppTheme.type.figureSmall, color = AppTheme.colors.onAccentSoft) } })
        }
    }
}

// ---------- the test ----------

private enum class Test { READY, RUNNING, SHOWN, BLOCKED }

/** Sends a real notification and then asks Android whether it is on the screen. */
@Composable
private fun TestCard() {
    val context = LocalContext.current
    var test by remember { mutableStateOf(Test.READY) }
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(round) {
        if (round == 0) return@LaunchedEffect
        test = Test.RUNNING
        test = if (context.sendTestNotification()) Test.SHOWN else Test.BLOCKED
    }
    AppCard {
        Column(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp)) {
            if (test == Test.SHOWN || test == Test.BLOCKED) {
                val good = test == Test.SHOWN
                Row(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    DrawnMark(if (good) HealthResult.OK else HealthResult.PROBLEM, if (good) TileTint.Green else TileTint.Red, 28.dp)
                    AppText(stringResource(if (good) R.string.settings_test_shown else R.string.settings_test_blocked), Modifier.weight(1f), AppTheme.type.bodyStrong)
                }
            }
            AppButton(
                stringResource(if (test == Test.READY || test == Test.RUNNING) R.string.settings_test_send else R.string.settings_test_again),
                { round++ }, Modifier.fillMaxWidth(), icon = LineIcons.Bell, enabled = test != Test.RUNNING,
            )
            if (test == Test.BLOCKED) AppButton(
                stringResource(DesignR.string.common_allow_notifications), { context.openFirst(context.pagesFor(HealthFix.NOTIFICATION_SETTINGS)) },
                Modifier.fillMaxWidth(), kind = com.dhananjaytech.messages.design.component.ButtonKind.Soft,
            )
        }
    }
}

private const val TEST_CHANNEL = "self_test"
private const val TEST_ID = 0x7E57

private suspend fun Context.sendTestNotification(): Boolean {
    val manager = getSystemService(NotificationManager::class.java) ?: return false
    manager.createNotificationChannel(NotificationChannel(TEST_CHANNEL, getString(R.string.settings_test_channel), NotificationManager.IMPORTANCE_HIGH))
    if (!manager.areNotificationsEnabled() || manager.getNotificationChannel(TEST_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return false
    manager.cancel(TEST_ID)
    manager.notify(
        TEST_ID,
        NotificationCompat.Builder(this, TEST_CHANNEL)
            .setSmallIcon(R.drawable.settings_ic_test)
            .setContentTitle(getString(R.string.settings_test_title))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setTimeoutAfter(60_000)
            .build(),
    )
    // Android needs a moment before it lists the notification.
    repeat(10) {
        delay(150)
        if (manager.activeNotifications.any { it.id == TEST_ID }) return true
    }
    return false
}
