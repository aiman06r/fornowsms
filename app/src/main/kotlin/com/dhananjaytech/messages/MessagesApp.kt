package com.dhananjaytech.messages

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.LocalCodesHiddenWhenShared
import com.dhananjaytech.messages.design.theme.LocalNight
import com.dhananjaytech.messages.design.theme.toSpec
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.DeepLink
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.settings.InLanguage
import com.dhananjaytech.messages.settings.UnlockScreen
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.dhananjaytech.messages.start.StartScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/**
 * The whole app: the user's theme, then first start, the lock, or the navigation.
 * The lock is decided here, above every screen, so nothing private is in the tree while it is locked.
 * [outside] = what the activity knows about leaving: see [Outside] and [AwayLock]. [updates]: see [UpdatePrompt].
 */
// `unlocked.value` is read on purpose, see `locked`.
@SuppressLint("StateFlowValueCalledInComposition")
@Composable
fun MessagesApp(graph: AppGraph, link: DeepLink?, outside: Outside = remember { Outside() }, updates: () -> Updates? = { null }, onLinkOpened: () -> Unit) {
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    // Not "with lifecycle": that stops listening while the app is away, and the first frame back would still be the open app.
    val unlocked by graph.lock.unlocked.collectAsState()
    val scope = rememberCoroutineScope()

    // Role and permissions can change while the app is in the background.
    LifecycleResumeEffect(graph) {
        scope.launch { graph.system.refresh() }
        onPauseOrDispose { }
    }
    // A locked chat or Money is on the screen. The navigation says it; with the lock of the whole app every page counts.
    var lockedPlace by remember { mutableStateOf(false) }
    val secret = settings.lock.locks(LockScope.WHOLE_APP) || lockedPlace
    val paused = lockWhenAway(graph, settings, outside)
    val covered = secret && paused
    // No word about a newer version while the app is started for the first time.
    val firstStart = remember { !settings.startDone }
    // Keeps the place (the pages, where each list stands) of a page that is covered for a moment.
    val pages = rememberSaveableStateHolder()
    val models = viewModel { PageModels() }

    // One value for the whole app: previews and single chats read `LocalNight` and so mean the same by "Auto".
    val night = night(graph, settings.look)
    CompositionLocalProvider(LocalNight provides night, LocalCodesHiddenWhenShared provides settings.lock.hideCodesWhenSharing) {
    AppTheme(settings.look.toSpec(night, settings.screens.bottomBar.height)) {
        Window(settings, lockedPlace)
        FontsAhead()
        InLanguage(settings.language.app) {
            Box(Modifier.fillMaxSize().background(AppTheme.colors.background)) {
                // `unlocked` hears of a lock one frame after the lock closed. The lock itself is asked too, so no frame
                // shows the open app.
                val locked = settings.lock.scope == LockScope.WHOLE_APP && !(unlocked && graph.lock.unlocked.value)
                // The lock comes at once. After the unlock the cover stays 120 ms, so the padlock can open, then it fades.
                var cover by remember { mutableStateOf(locked) }
                LaunchedEffect(locked) {
                    if (!locked) delay(120)
                    cover = locked
                }
                if (!settings.startDone) {
                    StartScreen(graph, done = { scope.launch { graph.settings.update { it.copy(startDone = true) } } })
                } else {
                    // Covered while the page is paused: the card in recent apps is this window, alive. A covered page is
                    // not there at all, so nothing of it can be drawn, read aloud or copied; only the background shows.
                    // `pages` brings it back as it was. A lock throws the place away, as before: Home comes after the unlock.
                    LaunchedEffect(locked) {
                        if (!locked) return@LaunchedEffect
                        pages.removeState(PAGES)
                        models.clear()
                    }
                    if (!locked && !covered) pages.SaveableStateProvider(PAGES) {
                        CompositionLocalProvider(LocalViewModelStoreOwner provides models) {
                            AppNavigation(graph, settings, link, onLinkOpened, onLockedPlace = { lockedPlace = it }, updates = updates.takeUnless { firstStart })
                        }
                    }
                    AnimatedVisibility(locked || cover, enter = EnterTransition.None, exit = fadeOut(AppTheme.motion.fade())) {
                        UnlockScreen(graph, Modifier.fillMaxSize().background(AppTheme.colors.background))
                    }
                }
                UnsavedToast(graph, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
    }
}

private const val PAGES = "pages"

/** The fonts of pages that were not open yet. Home comes first: it has the processor for itself. */
@Composable
private fun FontsAhead() {
    val type = AppTheme.type
    val resolver = LocalFontFamilyResolver.current
    LaunchedEffect(type, resolver) {
        delay(1_500)
        withContext(Dispatchers.Default) { type.prepare(resolver) }
    }
}

/** Keeps the window, the system bars, the start window and the launcher icon equal to the look. */
@Composable
private fun Window(settings: AppSettings, lockedPlace: Boolean) {
    val activity = LocalActivity.current as? ComponentActivity ?: return
    val colors = AppTheme.colors
    val dark = colors.isDark
    // The colour the look ends in. The one on the screen fades there and would be written down on every frame.
    val background = MaterialTheme.colorScheme.background.toArgb()
    LaunchedEffect(dark) {
        // Transparent bars with icons that can be read on the page behind them.
        val style = if (dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT) else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        activity.enableEdgeToEdge(style, style)
    }
    LaunchedEffect(background) { ShellMemory.background(activity, background) }
    LaunchedEffect(settings.look.mode) { ShellMemory.nightMode(activity, settings.look.mode) }
    LaunchedEffect(settings.language.app) { ShellMemory.language(activity, settings.language.app?.tag) }
    // Also without the switch while the whole app is locked, or a locked chat or Money is on the screen: a code or a bank
    // text must not stand in the recent-apps view.
    val hide = settings.lock.hidesRecents || lockedPlace
    LaunchedEffect(hide) { ShellMemory.hideInRecents(activity, hide) }
}

/**
 * Locks again `lock.afterSeconds` after the user left the page ([AwayLock]), and changes the launcher icon while nobody
 * looks. True while the page is paused, but not for a question that the app itself opened: that page must stay, it
 * waits for the answer.
 */
@Composable
private fun lockWhenAway(graph: AppGraph, settings: AppSettings, outside: Outside): Boolean {
    val owner = LocalLifecycleOwner.current
    val activity = LocalActivity.current
    val context = LocalContext.current.applicationContext
    val now by rememberUpdatedState(settings)
    var paused by remember { mutableStateOf(false) }
    // Counts the returns, so the caller is composed again before the first frame back, also when `paused` did not change.
    var returns by remember { mutableIntStateOf(0) }
    DisposableEffect(owner, graph, activity, outside) {
        val away = AwayLock(graph, outside.asked)
        fun left() {
            away.paused()
            paused = !away.own
        }
        fun back() {
            away.resumed(now.lock)
            paused = false
            returns++
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> left()
                Lifecycle.Event.ON_STOP -> {
                    away.stopped(now.lock, activity?.isChangingConfigurations == true)
                    ShellMemory.launcherIcon(context, now.look.appIcon)
                }
                Lifecycle.Event.ON_RESUME -> back()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        // The list of recent apps on Android 10 and later: no pause, the page is only no longer the first one.
        outside.onTop = { first -> if (first) back() else left() }
        outside.onLink = away::handed
        onDispose {
            owner.lifecycle.removeObserver(observer)
            outside.onTop = {}
            outside.onLink = {}
        }
    }
    return paused && returns >= 0
}

/** For the AUTO mode: the phone's dark mode, or the user's own hours when they set them. */
@Composable
private fun night(graph: AppGraph, look: LookSettings): Boolean {
    val phone = isSystemInDarkTheme()
    if (look.nightFrom == null || look.nightTo == null) return phone
    val minute by produceState(minuteOfDay(graph), graph) {
        while (true) {
            delay(60_000L - graph.clock.now() % 60_000L)
            value = minuteOfDay(graph)
        }
    }
    return look.isNight(phone, minute)
}

private fun minuteOfDay(graph: AppGraph): Int =
    Instant.ofEpochMilli(graph.clock.now()).atZone(runCatching { ZoneId.of(graph.clock.zone) }.getOrDefault(ZoneId.systemDefault())).let { it.hour * 60 + it.minute }
