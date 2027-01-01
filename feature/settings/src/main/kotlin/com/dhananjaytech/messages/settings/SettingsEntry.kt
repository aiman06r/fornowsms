package com.dhananjaytech.messages.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.settings.LockScope

/* Public entry points of :feature:settings. */

@Immutable
class SettingsNav(
    val openLook: () -> Unit,
    val openTabs: () -> Unit,
    val openDualSim: () -> Unit,
    val openNotifications: () -> Unit,
    val openSwipes: () -> Unit,
    val openCleanUp: () -> Unit,
    val openBlocked: () -> Unit,
    val openLanguage: () -> Unit,
    val openLock: () -> Unit,
    val openBackup: () -> Unit,
    /** The notification health check. */
    val openHealth: () -> Unit,
    val openDeveloperOptions: () -> Unit,
    val openAbout: () -> Unit,
    /** The row at the bottom: opens SpendSense Pro's Play page. */
    val openSpendSense: () -> Unit,
    /** [SendingScreen] and [MovingScreen] on routes of their own. Without one, Settings shows the page inside itself. */
    val openSending: (() -> Unit)? = null,
    val openMoving: (() -> Unit)? = null,
    /** Look, open on its tab "Text". Without it the row "Text size" opens Look as it is. */
    val openTextSize: (() -> Unit)? = null,
    /** The layout of Home. Without it the row opens Developer Options, where the same page is. */
    val openHomeLayout: (() -> Unit)? = null,
)

/** A tap on the open tab comes through the dock and scrolls to the top. [onScrolled] says which way the page goes. */
@Composable
fun SettingsScreen(
    graph: AppGraph, nav: SettingsNav, modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(),
    onScrolled: (down: Boolean) -> Unit = {},
) = SettingsHome(graph, nav, modifier, contentPadding, onScrolled)

/** Rules for each category, the buttons on a notification, lock-screen text. */
@Composable
fun NotificationsScreen(graph: AppGraph, back: () -> Unit, modifier: Modifier = Modifier) = NotificationsPage(graph, back, modifier)

@Composable
fun SwipesScreen(graph: AppGraph, back: () -> Unit, modifier: Modifier = Modifier) = SwipesPage(graph, back, modifier)

/** Clean-up rules, code auto-delete and the bin. [openBin] shows the deleted messages; without it there is no row for them. */
@Composable
fun CleanUpScreen(graph: AppGraph, back: () -> Unit, modifier: Modifier = Modifier, openBin: (() -> Unit)? = null) = CleanUpPage(graph, back, modifier, openBin)

/** Block and allow lists, strictness. */
@Composable
fun BlockedScreen(graph: AppGraph, back: () -> Unit, modifier: Modifier = Modifier) = BlockedPage(graph, back, modifier)

/** Send delay, signature, quick replies, delivery reports and the scheduled messages. */
@Composable
fun SendingScreen(graph: AppGraph, back: () -> Unit, modifier: Modifier = Modifier) = SendingPage(graph, back, modifier)

/** What comes along from SMS Organizer and what does not. */
@Composable
fun MovingScreen(graph: AppGraph, back: () -> Unit, openBackup: () -> Unit, modifier: Modifier = Modifier) = MovingPage(graph, back, openBackup, modifier)

@Composable
fun LanguageScreen(graph: AppGraph, back: () -> Unit, modifier: Modifier = Modifier) = LanguagePage(graph, back, modifier)

/** The settings of the app lock. The lock itself is [UnlockScreen]. */
@Composable
fun LockSettingsScreen(graph: AppGraph, back: () -> Unit, modifier: Modifier = Modifier) = LockPage(graph, back, modifier)

/** Local folder, Google Drive, password, restore, import and export. Without [openMoving] the page about SMS Organizer opens inside. */
@Composable
fun BackupScreen(graph: AppGraph, back: () -> Unit, modifier: Modifier = Modifier, openMoving: (() -> Unit)? = null) =
    BackupPage(graph, back, modifier, openMoving, BackupTester(graph.backup.lastCheck, graph.backup.testing, graph.backup::testBackup))

/** Checks what can stop notifications and offers the fix for each. */
@Composable
fun HealthScreen(graph: AppGraph, back: () -> Unit, modifier: Modifier = Modifier) = HealthPage(graph, back, modifier)

@Composable
fun AboutScreen(graph: AppGraph, back: () -> Unit, openSpendSense: () -> Unit, modifier: Modifier = Modifier) = AboutPage(graph, back, openSpendSense, modifier)

/** Covers what [part] locks until fingerprint, face or PIN has passed, and then calls `graph.lock.unlock(part)`. */
@Composable
fun UnlockScreen(graph: AppGraph, modifier: Modifier = Modifier, part: LockScope = LockScope.WHOLE_APP) = Unlock(graph, modifier, part)
