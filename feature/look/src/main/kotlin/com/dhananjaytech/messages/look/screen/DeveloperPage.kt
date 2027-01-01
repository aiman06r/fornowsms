package com.dhananjaytech.messages.look.screen

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.AppButton
import com.dhananjaytech.messages.design.component.AppCard
import com.dhananjaytech.messages.design.component.ButtonKind
import com.dhananjaytech.messages.design.component.ChoiceChip
import com.dhananjaytech.messages.design.component.ToggleRow
import com.dhananjaytech.messages.design.component.ref
import com.dhananjaytech.messages.design.component.rememberToastState
import com.dhananjaytech.messages.design.component.sky
import com.dhananjaytech.messages.design.icon.LineIcons
import com.dhananjaytech.messages.design.icon.TileIcon
import com.dhananjaytech.messages.design.motion.ConfettiBurst
import com.dhananjaytech.messages.design.motion.PulseRing
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.toSpec
import com.dhananjaytech.messages.look.R
import com.dhananjaytech.messages.look.common.Choice
import com.dhananjaytech.messages.look.common.Editor
import com.dhananjaytech.messages.look.common.GroupHead
import com.dhananjaytech.messages.look.common.Labelled
import com.dhananjaytech.messages.look.common.LabelledSlider
import com.dhananjaytech.messages.look.common.SettingsPage
import com.dhananjaytech.messages.look.common.rememberEditor
import com.dhananjaytech.messages.look.preview.Aim
import com.dhananjaytech.messages.look.preview.ChatSample
import com.dhananjaytech.messages.look.preview.EventSample
import com.dhananjaytech.messages.look.preview.HomePreview
import com.dhananjaytech.messages.look.preview.MiniPhone
import com.dhananjaytech.messages.look.preview.Part
import com.dhananjaytech.messages.look.preview.PartsOpen
import com.dhananjaytech.messages.look.preview.PlanSample
import com.dhananjaytech.messages.look.preview.PreviewEvent
import com.dhananjaytech.messages.look.preview.SampleCode
import com.dhananjaytech.messages.look.preview.groupCode
import com.dhananjaytech.messages.look.preview.homeShows
import com.dhananjaytech.messages.look.preview.isCards
import com.dhananjaytech.messages.look.preview.previewOptions
import com.dhananjaytech.messages.look.preview.showOnHome
import com.dhananjaytech.messages.look.preview.ticketShown
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.AvatarShape
import com.dhananjaytech.messages.model.settings.BottomBarOptions
import com.dhananjaytech.messages.model.settings.ChatOptions
import com.dhananjaytech.messages.model.settings.CodeGrouping
import com.dhananjaytech.messages.model.settings.HapticLevel
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.InboxOptions
import com.dhananjaytech.messages.model.settings.ListDensity
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.MotionLevel
import com.dhananjaytech.messages.model.settings.MotionPart
import com.dhananjaytech.messages.model.settings.PlanOptions
import com.dhananjaytech.messages.model.settings.Playfulness
import com.dhananjaytech.messages.model.settings.Side
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** What the small phone shows. */
private enum class DevStage { HOME, CHAT, PLAN }

/** The group with the controls of a part of the small phone. */
private fun groupOf(part: Any): DevGroup? = when (part) {
    Part.TICKET, HomeSectionKind.CODE_TICKET -> DevGroup.TICKET
    HomeSectionKind.PINNED, HomeSectionKind.UNREAD, Part.ROWS -> DevGroup.ROWS
    Part.HEADER, Part.TABS -> DevGroup.INBOX
    Part.BAR -> DevGroup.BAR
    Part.BUBBLE, Part.GROUND -> DevGroup.CHAT
    is HomeSectionKind -> DevGroup.CARDS
    else -> null
}

/** The first thing in small Home that this group changes. */
private fun DevGroup.aim(settings: AppSettings): Any? = when (this) {
    DevGroup.TICKET -> HomeSectionKind.CODE_TICKET
    DevGroup.CARDS -> settings.home.sections.firstOrNull { settings.homeShows(it) && it.kind.isCards }?.kind
    DevGroup.ROWS -> Part.ROWS
    DevGroup.INBOX -> Part.HEADER
    else -> null
}

@Composable
internal fun DeveloperPage(graph: AppGraph, back: () -> Unit, openHomeLayout: () -> Unit, modifier: Modifier) {
    val toast = rememberToastState()
    val editor = rememberEditor(graph, toast)
    val categories by graph.categories.categories.collectAsStateWithLifecycle(emptyList())
    val sims by graph.sims.sims.collectAsStateWithLifecycle()
    val settings = editor.value
    val options = previewOptions(editor, sims)
    val spec = settings.look.toSpec(settings.screens.bottomBar.height)
    var stage by rememberSaveable { mutableStateOf(DevStage.HOME) }
    var play by rememberSaveable { mutableIntStateOf(0) }
    var event by rememberSaveable { mutableStateOf<PreviewEvent?>(null) }
    var again by rememberSaveable { mutableIntStateOf(0) }
    var aim by remember { mutableStateOf<Aim?>(null) }
    val undo = stringResource(DesignR.string.common_undo)
    val done = stringResource(R.string.look_reset_done)

    /** The small phone goes to the part that [group] changes. A slider moves often, so it asks only once: [again] is false. */
    fun show(group: DevGroup, to: Any? = group.aim(settings), again: Boolean = true) {
        event = null
        stage = when (group) {
            DevGroup.CHAT -> DevStage.CHAT
            DevGroup.PLAN -> DevStage.PLAN
            else -> DevStage.HOME
        }
        if (to != null && (again || aim?.at != to)) aim = Aim(to, (aim?.turn ?: 0) + 1)
    }

    // The titles in the order of the page, and where each one is.
    val titles = remember { DevGroup.entries.map { it.title }.toMutableList().apply { add(indexOf(DevGroup.TESTING.title), R.string.look_event); add(R.string.look_all_title) }.toList() }
    val places = remember { mutableStateMapOf<Int, Int>() }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val motion = AppTheme.motion
    val slack = with(LocalDensity.current) { 12.dp.roundToPx() }
    val current by remember(slack) { derivedStateOf { titles.lastOrNull { (places[it] ?: Int.MAX_VALUE) <= scroll.value + slack } } }
    fun jump(title: Int) {
        val y = places[title] ?: return
        scope.launch { if (motion.full) scroll.animateScrollTo(y) else scroll.scrollTo(y) }
    }
    fun Modifier.place(title: Int) = onPlaced { places[title] = it.positionInParent().y.roundToInt() }

    @Composable
    fun Group(group: DevGroup, content: @Composable ColumnScope.() -> Unit) {
        GroupHead(stringResource(group.title), stringResource(DesignR.string.common_reset).takeIf { group.changed(settings) }, Modifier.place(group.title)) {
            editor.change({ toast.show(done, undo) { editor.change { group.reset(it, settings) } } }) { group.reset(it, AppSettings()) }
        }
        AppCard(Modifier.padding(bottom = 6.dp), content = content)
    }

    SettingsPage(
        stringResource(DesignR.string.common_developer_options), back, toast, modifier, scroll = scroll,
        jump = {
            Strip(titles, current, Modifier.padding(bottom = 6.dp), gap = 6.dp) { title, place ->
                ChoiceChip(stringResource(title), title == current, { jump(title) }, place)
            }
        },
        pinned = {
            val names = listOf<Any>(*Part.entries.toTypedArray(), *HomeSectionKind.entries.toTypedArray()).mapNotNull { part -> groupOf(part)?.let { part to stringResource(it.title) } }.toMap()
            PartsOpen(names, { part -> groupOf(part)?.let { jump(it.title) } }) {
                Box(contentAlignment = Alignment.Center) {
                    val now = event
                    when {
                        now != null -> MiniPhone(spec, stringResource(now.label), height = 236.dp) { EventSample(now, options, again) }
                        stage == DevStage.CHAT -> MiniPhone(spec, stringResource(R.string.look_chat_preview), height = 236.dp) {
                            ChatSample(stringResource(R.string.look_s_aai), options, settings.look.chatWallpaper, Modifier.fillMaxSize().background(AppTheme.colors.background).sky())
                        }
                        stage == DevStage.PLAN -> MiniPhone(spec, stringResource(R.string.look_plan_preview), height = 236.dp) { PlanSample(options) }
                        else -> HomePreview(spec, categories, options, height = 236.dp, play = play, aim = aim)
                    }
                    if (play > 0) {
                        PulseRing(play)
                        ConfettiBurst(play)
                    }
                }
            }
        },
    ) {
        AppCard(Modifier.padding(bottom = 4.dp)) {
            GoRow(DesignR.string.common_home_layout, TileIcon.HomeLayout.ref, openHomeLayout, false, settings.home.sections.count { settings.homeShows(it) }.let { pluralStringResource(R.plurals.look_n_on, it, it) })
        }
        val look = settings.look
        Group(DevGroup.TICKET) {
            val touch = { show(DevGroup.TICKET) }
            Pad { TicketTiles(look) { style -> touch(); editor.look { it.copy(ticketStyle = style) } } }
            Flip(R.string.look_dev_ticket_on, settings.ticketShown) { on -> touch(); editor.change { it.showOnHome(HomeSectionKind.CODE_TICKET, on) } }
            Flip(DesignR.string.common_hide_codes_in_list, settings.otp.hideInList) { on -> touch(); editor.change { it.copy(otp = it.otp.copy(hideInList = on)) } }
            Pad { CodeChoice(editor, touch) }
        }
        Group(DevGroup.CARDS) { Pad { CardChoice(editor, { show(DevGroup.CARDS) }) { show(DevGroup.CARDS, again = false) } } }
        Group(DevGroup.ROWS) { Rows(editor) { show(DevGroup.ROWS) } }
        Group(DevGroup.INBOX) {
            Pad { TabStyleChoice(editor) { show(DevGroup.INBOX) } }
            inboxFlips.forEach { (label, read, write) ->
                Flip(label, read(settings.screens.inbox)) { on ->
                    // Date headings stand over the messages.
                    if (label == R.string.look_day_headings) show(DevGroup.INBOX, Part.ROWS) else show(DevGroup.INBOX)
                    editor.screens { it.copy(inbox = write(it.inbox, on)) }
                }
            }
            if (settings.screens.inbox.newMessageButton) Pad {
                Labelled(stringResource(R.string.look_dev_button_side)) { place ->
                    val sides = listOf(Side.START to stringResource(R.string.look_side_left), Side.END to stringResource(R.string.look_side_right))
                    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                    // Left and right are the words people use; the setting turns with the writing direction.
                    val names = if (rtl) listOf(Side.END to sides[0].second, Side.START to sides[1].second) else sides
                    Choice(names, settings.screens.inbox.buttonSide, { side -> show(DevGroup.INBOX); editor.screens { it.copy(inbox = it.inbox.copy(buttonSide = side)) } }, place)
                }
            }
        }
        Group(DevGroup.BAR) {
            Pad {
                LabelledSlider(
                    stringResource(R.string.look_bar_height), settings.screens.bottomBar.height.toFloat(), 54f..76f,
                    { v -> show(DevGroup.BAR); editor.hold { it.copy(screens = it.screens.copy(bottomBar = it.screens.bottomBar.copy(height = v.roundToInt()))) } },
                    editor::release, valueText = settings.screens.bottomBar.height.toString(), normal = BottomBarOptions().height.toFloat(),
                )
                LabelledSlider(
                    stringResource(R.string.look_bar_glass), look.glass, 0f..1f, { v -> show(DevGroup.BAR); editor.holdLook { it.copy(glass = (v * 20).roundToInt() / 20f) } },
                    editor::release, valueText = "${(look.glass * 100).roundToInt()}%", normal = LookSettings().glass,
                )
            }
            barFlips.forEach { (label, read, write) -> Flip(label, read(settings.screens.bottomBar)) { on -> show(DevGroup.BAR); editor.screens { it.copy(bottomBar = write(it.bottomBar, on)) } } }
        }
        Group(DevGroup.CHAT) {
            chatFlips.forEachIndexed { i, (label, read, write) ->
                Flip(label, read(settings.screens.chat), i > 0) { on -> show(DevGroup.CHAT); editor.screens { it.copy(chat = write(it.chat, on)) } }
            }
            Pad {
                val bubbles = settings.screens.chat
                fun hold(change: (ChatOptions) -> ChatOptions) { show(DevGroup.CHAT); editor.hold { it.copy(screens = it.screens.copy(chat = change(it.screens.chat))) } }
                LabelledSlider(
                    stringResource(R.string.look_dev_bubble_width), bubbles.bubbleWidth, 0.6f..0.9f, { v -> hold { it.copy(bubbleWidth = (v * 100).roundToInt() / 100f) } },
                    editor::release, valueText = "${(bubbles.bubbleWidth * 100).roundToInt()}%", normal = ChatOptions().bubbleWidth,
                )
                LabelledSlider(
                    stringResource(R.string.look_dev_bubble_gap), bubbles.bubbleGap.toFloat(), 0f..16f, { v -> hold { it.copy(bubbleGap = v.roundToInt()) } },
                    editor::release, valueText = bubbles.bubbleGap.toString(), normal = ChatOptions().bubbleGap.toFloat(),
                )
            }
        }
        Group(DevGroup.PLAN) {
            planFlips.forEachIndexed { i, (label, read, write) -> Flip(label, read(settings.screens.plan), i > 0) { on -> show(DevGroup.PLAN); editor.screens { it.copy(plan = write(it.plan, on)) } } }
        }
        Group(DevGroup.MOTION) {
            Motion(editor) { show(DevGroup.MOTION); play++ }
            if (look.motion.level == MotionLevel.FULL) for (part in MotionPart.entries) Flip(part.label, part !in look.motion.partsOff) { on ->
                editor.look { it.copy(motion = it.motion.copy(partsOff = if (on) it.motion.partsOff - part else it.motion.partsOff + part)) }
            }
        }
        GroupHead(stringResource(R.string.look_event), modifier = Modifier.place(R.string.look_event))
        AppCard(Modifier.padding(bottom = 6.dp)) {
            Pad {
                for (line in PreviewEvent.entries.chunked(if (AppTheme.bigText) 1 else 2)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (one in line) AppButton(stringResource(one.label), { event = one; again++ }, Modifier.weight(1f), if (one == event) ButtonKind.Primary else ButtonKind.Soft, height = 46.dp)
                }
            }
        }
        Group(DevGroup.TESTING) {
            Flip(R.string.look_dev_confidence, settings.developer.showConfidence, false) { on -> editor.change { it.copy(developer = it.developer.copy(showConfidence = on)) } }
            Flip(R.string.look_dev_overlay, settings.developer.debugOverlay) { on -> editor.change { it.copy(developer = it.developer.copy(debugOverlay = on)) } }
        }
        AllSettings(graph, editor.writes, toast, Modifier.place(R.string.look_all_title))
    }
}

/** How a code is written, and how long its ticket stays. */
@Composable
internal fun CodeChoice(editor: Editor, onTouch: () -> Unit = {}) {
    val otp = editor.value.otp
    Labelled(stringResource(R.string.look_dev_digits), below = true) { place ->
        Choice(
            CodeGrouping.entries.map { it to if (it == CodeGrouping.AUTO) stringResource(DesignR.string.common_auto) else groupCode(SampleCode, it) },
            otp.grouping, { v -> onTouch(); editor.change { it.copy(otp = it.otp.copy(grouping = v)) } }, place,
        )
    }
    if (editor.value.ticketShown) Labelled(stringResource(R.string.look_dev_ticket_stays), below = true) { place ->
        Choice(
            listOf(null to stringResource(DesignR.string.common_auto)) + listOf(5, 10, 30).map { it to pluralStringResource(DesignR.plurals.common_minutes, it, it) },
            otp.ticketMinutes, { v -> editor.change { it.copy(otp = it.otp.copy(ticketMinutes = v)) } }, place,
        )
    }
}

private val MotionPart.label: Int
    get() = when (this) {
        MotionPart.TABS -> R.string.look_part_tabs
        MotionPart.OPENING -> R.string.look_part_opening
        MotionPart.TICKET -> R.string.look_part_ticket
        MotionPart.CELEBRATION -> R.string.look_part_celebration
    }

@Composable
private fun Rows(editor: Editor, onTouch: () -> Unit) {
    val settings = editor.value
    val look = settings.look
    Pad {
        ShapeTiles(look) { shape -> onTouch(); editor.look { it.copy(avatarShape = shape) } }
        if (look.density != ListDensity.ONE_LINE) Labelled(stringResource(R.string.look_lines)) { place ->
            Choice((1..3).map { it to it.toString() }, look.previewLines, { n -> onTouch(); editor.look { it.copy(previewLines = n) } }, place)
        }
        Labelled(stringResource(R.string.look_clock)) { place ->
            Choice(
                listOf(null to stringResource(DesignR.string.common_auto), false to stringResource(R.string.look_clock_12), true to stringResource(R.string.look_clock_24)),
                settings.language.use24Hour, { v -> onTouch(); editor.change { it.copy(language = it.language.copy(use24Hour = v)) } }, place,
            )
        }
    }
    Flip(R.string.look_pictures, look.pictures) { on -> onTouch(); editor.look { it.copy(pictures = on) } }
    rowFlips.forEach { (label, read, write) -> Flip(label, read(settings.screens.inbox)) { on -> onTouch(); editor.screens { it.copy(inbox = write(it.inbox, on)) } } }
}

@Composable
private fun Motion(editor: Editor, onPlay: () -> Unit) {
    val look = editor.value.look
    Pad {
        MotionChoice(editor)
        if (look.motion.level == MotionLevel.FULL) {
            Labelled(stringResource(R.string.look_speed)) { place ->
                val speeds = listOf(0.7f to stringResource(R.string.look_speed_slow), 1f to stringResource(R.string.look_speed_normal), 1.5f to stringResource(R.string.look_speed_fast))
                Choice(speeds, look.motion.speed, { v -> editor.look { it.copy(motion = it.motion.copy(speed = v)) } }, place)
            }
            Labelled(stringResource(R.string.look_play)) { place -> PlayChoice(editor, place) }
        }
        Labelled(stringResource(R.string.look_haptics)) { place ->
            val levels = listOf(
                HapticLevel.OFF to stringResource(DesignR.string.common_off), HapticLevel.LIGHT to stringResource(R.string.look_haptics_light),
                HapticLevel.FULL to stringResource(R.string.look_haptics_full),
            )
            Choice(levels, look.haptics, { v -> editor.look { it.copy(haptics = v) } }, place)
        }
        if (look.motion.level == MotionLevel.FULL) AppButton(stringResource(R.string.look_play_it), onPlay, Modifier.fillMaxWidth(), ButtonKind.Soft, LineIcons.Spark)
    }
}

@Composable
internal fun PlayChoice(editor: Editor, modifier: Modifier = Modifier) {
    val levels = listOf(
        Playfulness.CALM to stringResource(R.string.look_play_calm), Playfulness.NORMAL to stringResource(R.string.look_play_normal),
        Playfulness.PLAYFUL to stringResource(R.string.look_play_playful),
    )
    Choice(levels, editor.value.look.motion.playfulness, { v -> editor.look { it.copy(motion = it.motion.copy(playfulness = v)) } }, modifier)
}

@Composable
private fun Pad(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp), content = content)

@Composable
private fun Flip(@StringRes title: Int, on: Boolean, divider: Boolean = true, onChange: (Boolean) -> Unit) = ToggleRow(stringResource(title), on, onChange, divider = divider)

/** A switch of one options class: its label, how to read it and how to write it. */
private data class Switch<T>(@param:StringRes val label: Int, val read: (T) -> Boolean, val write: (T, Boolean) -> T)

private val rowFlips = listOf<Switch<InboxOptions>>(
    Switch(R.string.look_dev_facts, { it.rowFacts }, { o, on -> o.copy(rowFacts = on) }),
    Switch(R.string.look_dev_time, { it.time }, { o, on -> o.copy(time = on) }),
    Switch(R.string.look_dev_relative, { it.relativeTime }, { o, on -> o.copy(relativeTime = on) }),
    Switch(DesignR.string.common_sim, { it.simMark }, { o, on -> o.copy(simMark = on) }),
    Switch(R.string.look_dev_sender, { it.senderId }, { o, on -> o.copy(senderId = on) }),
)

private val inboxFlips = listOf<Switch<InboxOptions>>(
    Switch(R.string.look_tab_counts, { it.unreadCountOnTabs }, { o, on -> o.copy(unreadCountOnTabs = on) }),
    Switch(R.string.look_day_headings, { it.dayHeadings }, { o, on -> o.copy(dayHeadings = on) }),
    Switch(R.string.look_dev_bold_seen, { it.boldUntilSeen }, { o, on -> o.copy(boldUntilSeen = on) }),
    Switch(R.string.look_dev_tabs_bottom, { it.tabsAtBottom }, { o, on -> o.copy(tabsAtBottom = on) }),
    Switch(R.string.look_dev_search, { it.searchInHeader }, { o, on -> o.copy(searchInHeader = on) }),
    Switch(R.string.look_dev_new_button, { it.newMessageButton }, { o, on -> o.copy(newMessageButton = on) }),
)

private val barFlips = listOf<Switch<BottomBarOptions>>(
    Switch(R.string.look_dev_bar_labels, { it.labels }, { o, on -> o.copy(labels = on) }),
    Switch(R.string.look_dev_bar_hide, { it.hideOnScroll }, { o, on -> o.copy(hideOnScroll = on) }),
    Switch(R.string.look_dev_bar_badge, { it.unreadBadge }, { o, on -> o.copy(unreadBadge = on) }),
)

private val chatFlips = listOf<Switch<ChatOptions>>(
    Switch(R.string.look_dev_ready, { it.readyReplies }, { o, on -> o.copy(readyReplies = on) }),
    Switch(R.string.look_dev_remind, { it.remindSuggestion }, { o, on -> o.copy(remindSuggestion = on) }),
    Switch(R.string.look_dev_sim_bubble, { it.simOnBubble }, { o, on -> o.copy(simOnBubble = on) }),
    Switch(R.string.look_dev_time_bubble, { it.timeOnEveryBubble }, { o, on -> o.copy(timeOnEveryBubble = on) }),
    Switch(R.string.look_dev_group_pictures, { it.groupPictures }, { o, on -> o.copy(groupPictures = on) }),
    Switch(R.string.look_dev_pinch, { it.pinchToZoom }, { o, on -> o.copy(pinchToZoom = on) }),
    Switch(DesignR.string.common_enter_key_sends, { it.enterSends }, { o, on -> o.copy(enterSends = on) }),
    Switch(DesignR.string.common_warn_before_links, { it.linkPreviewWarning }, { o, on -> o.copy(linkPreviewWarning = on) }),
)

private val planFlips = listOf<Switch<PlanOptions>>(
    Switch(R.string.look_dev_dates, { it.dateStrip }, { o, on -> o.copy(dateStrip = on) }),
    Switch(DesignR.string.common_trips, { it.showTrips }, { o, on -> o.copy(showTrips = on) }),
    Switch(DesignR.string.common_parcels, { it.showParcels }, { o, on -> o.copy(showParcels = on) }),
)

internal val AvatarShape.label: Int
    get() = when (this) {
        AvatarShape.MIXED -> R.string.look_shape_mixed
        AvatarShape.CIRCLE -> R.string.look_shape_circle
        AvatarShape.ROUNDED -> R.string.look_shape_rounded
        AvatarShape.SQUARE -> R.string.look_shape_square
        AvatarShape.DROP -> R.string.look_shape_drop
    }
