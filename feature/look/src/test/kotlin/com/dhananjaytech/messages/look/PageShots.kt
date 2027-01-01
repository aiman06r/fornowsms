package com.dhananjaytech.messages.look

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.toSpec
import com.dhananjaytech.messages.look.preview.EventSample
import com.dhananjaytech.messages.look.preview.HomePreview
import com.dhananjaytech.messages.look.preview.MiniPhone
import com.dhananjaytech.messages.look.preview.PreviewEvent
import com.dhananjaytech.messages.look.preview.previewOptions
import com.dhananjaytech.messages.look.screen.ChatLookPage
import com.dhananjaytech.messages.look.screen.ChatTab
import com.dhananjaytech.messages.look.screen.LookPage
import com.dhananjaytech.messages.look.screen.LookTab
import com.dhananjaytech.messages.look.theme.WallpaperFiles
import com.dhananjaytech.messages.look.theme.fromPhoto
import com.dhananjaytech.messages.look.theme.surprise
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.settings.ChatLook
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import com.dhananjaytech.messages.model.settings.CodeGrouping
import com.dhananjaytech.messages.model.settings.IconStyle
import com.dhananjaytech.messages.model.settings.MoneyColours
import com.dhananjaytech.messages.model.settings.MotionSettings
import com.dhananjaytech.messages.model.settings.RowStyle
import com.dhananjaytech.messages.model.settings.SavedTheme
import com.dhananjaytech.messages.model.settings.SectionSize
import com.dhananjaytech.messages.model.settings.Side
import com.dhananjaytech.messages.model.settings.TextWeight
import com.dhananjaytech.messages.model.settings.ThemeMode
import com.dhananjaytech.messages.testing.SHOTS_DIR
import com.dhananjaytech.messages.testing.intoView
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config

internal enum class Screen(val draw: @Composable (AppGraph) -> Unit) {
    LOOK({ LookPage(it, LookNav({}, {}, {}, {}, {}), Modifier) }),
    LOOK_COLOUR({ LookPage(it, LookNav({}, {}, {}, {}, {}), Modifier, LookTab.COLOUR) }),
    LOOK_TEXT({ LookPage(it, LookNav({}, {}, {}, {}, {}), Modifier, LookTab.TEXT) }),
    LOOK_BUBBLES({ LookPage(it, LookNav({}, {}, {}, {}, {}), Modifier, LookTab.BUBBLES) }),
    LOOK_WALLPAPER({ LookPage(it, LookNav({}, {}, {}, {}, {}), Modifier, LookTab.WALLPAPER) }),
    LOOK_TICKET({ LookPage(it, LookNav({}, {}, {}, {}, {}), Modifier, LookTab.TICKET) }),
    LOOK_LAYOUT({ LookPage(it, LookNav({}, {}, {}, {}, {}), Modifier, LookTab.LAYOUT) }),
    CHAT_LOOK({ ChatLookPage(it, ConversationId("t2"), {}, Modifier) }),
    TABS({ TabsScreen(it, {}, {}) }),
    CATEGORY({ CategoryScreen(it, CategoryId("school"), {}) }),
    DUAL_SIM({ DualSimScreen(it, {}) }),
    HOME({ HomeLayoutScreen(it, {}) }),
    DEVELOPER({ DeveloperOptionsScreen(it, {}, {}) }),
}

/** Every page in light, dark, black, and with 130 % and 200 % text. */
@RunWith(ParameterizedRobolectricTestRunner::class)
internal class PageShots(private val screen: Screen, private val kind: String) : Stage() {
    @Test fun page() {
        val look = when (kind) {
            "dark" -> still.copy(mode = ThemeMode.DARK)
            "black" -> still.copy(mode = ThemeMode.BLACK)
            "large" -> still.copy(textScale = 1.3f)
            "big" -> still.copy(textScale = 2f)
            else -> still
        }
        val graph = graph(look)
        show(graph) { screen.draw(graph) }
        // The matches of a rule are counted a moment after the last change.
        rule.mainClock.advanceTimeBy(600)
        shoot("${screen.name.lowercase()}_$kind")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}_{1}")
        fun all(): List<Array<Any>> = Screen.entries.flatMap { s -> listOf("light", "dark", "black", "large", "big").map { arrayOf<Any>(s, it) } }
    }
}

/** The special cases: small and low windows, SIM counts, other scripts, opened parts. */
internal class CaseShots : Stage() {
    private fun page(name: String, graph: AppGraph = graph(), screen: Screen) { show(graph) { screen.draw(graph) }; rule.mainClock.advanceTimeBy(600); shoot(name) }
    private fun tap(text: String) { rule.onNodeWithText(text).performClick(); rule.waitForIdle() }

    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun smallLook() = page("small_look", screen = Screen.LOOK_COLOUR)
    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun previewCanGrowWithoutLeavingTheControls() {
        val graph = graph()
        show(graph) { Screen.LOOK.draw(graph) }
        tap("Text")
        rule.onNodeWithText("Inbox").assertDoesNotExist()
        rule.onNodeWithContentDescription("Expand preview").performClick()
        rule.onNodeWithText("Inbox").assertExists()
        rule.onNodeWithContentDescription("Shrink preview").performClick()
        rule.onNodeWithText("Inbox").assertDoesNotExist()
        rule.onNodeWithText("Text size").assertExists()
    }

    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun smallDark() = page("small_dark", graph(still.copy(mode = ThemeMode.DARK)), Screen.LOOK_BUBBLES)
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun smallBig() = page("small_big", graph(still.copy(textScale = 2f)), Screen.LOOK_TEXT)
    @Test @Config(qualifiers = "hi-rIN-w360dp-h640dp-xhdpi") fun smallHindi() = page("small_hindi", screen = Screen.LOOK_TICKET)
    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun smallTabs() = page("small_tabs", screen = Screen.TABS)
    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun smallSim() = page("small_sim", screen = Screen.DUAL_SIM)
    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun smallHome() = page("small_home", screen = Screen.HOME)
    @Test @Config(qualifiers = "w800dp-h390dp-land-xhdpi") fun wideLook() = page("wide_look", screen = Screen.LOOK)
    @Test @Config(qualifiers = "w800dp-h390dp-land-xhdpi") fun wideHome() = page("wide_home", screen = Screen.HOME)
    @Test fun oneSim() = page("one_sim", WithSims(graph(), 1), Screen.DUAL_SIM)
    @Test fun noSim() = page("no_sim", WithSims(graph(), 0), Screen.DUAL_SIM)
    @Test @Config(qualifiers = "w412dp-h4400dp-xhdpi") fun allDeveloper() = page("developer_all", screen = Screen.DEVELOPER)
    @Test @Config(qualifiers = "w412dp-h1700dp-xhdpi") fun allCategory() = page("category_all", screen = Screen.CATEGORY)
    @Test @Config(qualifiers = "w412dp-h1500dp-xhdpi") fun allHome() = page("home_all", screen = Screen.HOME)
    @Test @Config(qualifiers = "w412dp-h1700dp-xhdpi") fun allTabs() = page("tabs_all", screen = Screen.TABS)
    @Test @Config(qualifiers = "w412dp-h1500dp-xhdpi") fun allBubbles() = page("bubbles_all", screen = Screen.LOOK_BUBBLES)

    @Test @Config(qualifiers = "w412dp-h2400dp-xhdpi") fun allColour() =
        page("colour_all", graph(still.copy(mode = ThemeMode.AUTO, nightFrom = 1260, nightTo = 420, darkAccent = 0xFFFFB74D.toInt())), Screen.LOOK_COLOUR)

    @Test @Config(qualifiers = "w412dp-h1500dp-xhdpi") fun savedThemes() {
        val saved = listOf(SavedTheme("Sea", still.copy(accent = 0xFF0B7A75.toInt())), SavedTheme("Night train", still.copy(mode = ThemeMode.BLACK)))
        page("look_saved", graph(still) { it.copy(savedThemes = saved) }, Screen.LOOK)
    }

    /** The choices that are there only with full motion. */
    @Test @Config(qualifiers = "w412dp-h1500dp-xhdpi") fun motionBubbles() = page("bubbles_motion", graph(still.copy(motion = MotionSettings())), Screen.LOOK_BUBBLES)
    @Test @Config(qualifiers = "w412dp-h1700dp-xhdpi") fun motionLayout() = page("layout_motion", graph(still.copy(motion = MotionSettings())), Screen.LOOK_LAYOUT)

    @Test fun otherLayouts() {
        val look = still.copy(rowStyle = RowStyle.OWN_CARDS, iconStyle = IconStyle.ONE_COLOUR, moneyColours = MoneyColours.ORANGE_BLUE, fontWeight = TextWeight.BOLD)
        val graph = graph(look) {
            it.copy(
                home = it.home.copy(sectionsInOneRow = false, columns = 2),
                screens = it.screens.copy(inbox = it.screens.inbox.copy(tabsAtBottom = true, buttonSide = Side.START, relativeTime = true)),
                otp = it.otp.copy(grouping = CodeGrouping.PAIRS, hideInList = true),
            )
        }
        show(graph) { Screen.HOME.draw(graph) }
        shoot("home_other")
    }

    @Test fun otherRows() = page(
        "look_other", graph(still.copy(rowStyle = RowStyle.PLAIN, iconStyle = IconStyle.LINE, moneyColours = MoneyColours.ORANGE_BLUE, fontWeight = TextWeight.BOLD)), Screen.LOOK_LAYOUT,
    )

    @Test fun lookChatAndCode() {
        val graph = graph(still.copy(chatWallpaper = ChatWallpaper.Pattern("kolam")))
        show(graph) { Screen.LOOK_BUBBLES.draw(graph) }
        tap("Chat"); shoot("look_stage_chat")
        tap("Code"); shoot("look_stage_code")
        tap("Inbox")
        rule.onNodeWithText("Tata Power").performClick(); shoot("look_opened")
    }

    @Test fun picker() {
        val graph = graph()
        show(graph) { Screen.LOOK_COLOUR.draw(graph) }
        rule.onAllNodesWithContentDescription("Any colour").onFirst().performClick(); shoot("look_picker")
    }

    @Test fun hardColour() = page("look_hard", graph(still.copy(accent = 0xFFFFD54F.toInt())), Screen.LOOK_COLOUR)

    @Test fun chatWallpaper() {
        val own = ChatLook(accent = 0xFF0B7A75.toInt(), wallpaper = ChatWallpaper.Pattern("hills", 0.6f))
        val graph = graph { it.copy(chats = mapOf(aai to ChatOverrides(look = own))) }
        show(graph) { ChatLookPage(graph, aai, {}, Modifier, ChatTab.WALLPAPER) }
        shoot("chat_look_wallpaper")
    }

    @Test fun newCategoryWithRule() {
        val graph = graph()
        show(graph) { CategoryScreen(graph, null, {}) }
        rule.onNodeWithText("Name").performClick()
        rule.onNodeWithText("Name").performTextInput("शाळा பள்ளி")
        rule.onNodeWithText("Add a rule").intoView().performClick()
        rule.onNodeWithText("Name or sender ID").intoView()
        rule.onNodeWithText("Name or sender ID").performTextInput("HDFC")
        rule.mainClock.advanceTimeBy(600)
        shoot("category_rule")
        rule.onNodeWithText("Words").intoView().performClick()
        rule.mainClock.advanceTimeBy(600)
        shoot("category_rule_words")
    }

    @Test fun addTab() {
        val graph = graph()
        show(graph) { Screen.TABS.draw(graph) }
        rule.onNodeWithText("Add a tab").intoView().performClick(); shoot("tabs_add")
    }

    /** The end of each event, with its mark. */
    private fun event(event: PreviewEvent, millis: Long = 2_000) {
        val graph = graph(still.copy(motion = MotionSettings()))
        val sims = graph.sims.sims.value
        rule.mainClock.autoAdvance = false
        rule.setContent {
            AppTheme(graph.now.look.toSpec()) {
                MiniPhone(graph.now.look.toSpec(), event.name, Modifier.padding(8.dp), width = 380.dp, height = 380.dp) { EventSample(event, previewOptions(graph.clock, graph.now, sims), 1) }
            }
        }
        rule.mainClock.advanceTimeBy(millis)
        rule.onRoot().captureRoboImage("$SHOTS_DIR/event_${event.name.lowercase()}.png")
    }

    @Test @Config(qualifiers = "w396dp-h396dp-xhdpi") fun eventCode() = event(PreviewEvent.NEW_CODE)
    @Test @Config(qualifiers = "w396dp-h396dp-xhdpi") fun eventSplit() = event(PreviewEvent.SPLIT_SMS)
    @Test @Config(qualifiers = "w396dp-h396dp-xhdpi") fun eventDelay() = event(PreviewEvent.PARCEL_DELAY)
    @Test @Config(qualifiers = "w396dp-h396dp-xhdpi") fun eventSim() = event(PreviewEvent.OTHER_SIM)

    /** Every section in one size, as the inbox draws it. */
    private fun sections(size: SectionSize) = graph(still) { s -> s.copy(home = s.home.copy(sections = s.home.sections.map { it.copy(on = true, size = size) })) }.let { graph ->
        val sims = graph.sims.sims.value
        show(graph) {
            HomePreview(graph.now.look.toSpec(), graph.categories.categories.collectAsStateWithLifecycle(emptyList()).value, previewOptions(graph.clock, graph.now, sims), Modifier.padding(8.dp), height = 1500.dp)
        }
        shoot("home_sections_${size.name.lowercase()}")
    }

    @Test @Config(qualifiers = "w260dp-h1520dp-xhdpi") fun smallSections() = sections(SectionSize.SMALL)
    @Test @Config(qualifiers = "w260dp-h1520dp-xhdpi") fun mediumSections() = sections(SectionSize.MEDIUM)
    @Test @Config(qualifiers = "w260dp-h1520dp-xhdpi") fun largeSections() = sections(SectionSize.LARGE)

    /** The small phone goes to the group that is changed. */
    private fun developer(name: String, touch: String) {
        val graph = graph()
        show(graph) { Screen.DEVELOPER.draw(graph) }
        rule.onAllNodesWithText(touch).onLast().intoView().performClick()
        shoot(name)
    }

    @Test fun developerRows() = developer("developer_rows", "Sender ID")
    @Test fun developerPlan() = developer("developer_plan", "Date strip")
    @Test fun developerPlanShort() = developer("developer_plan_short", "Parcels")

    @Test fun blackPagesHideWhatDoesNothing() = page("colour_black_all", graph(still.copy(mode = ThemeMode.BLACK, darkAccent = 0xFF5A48E0.toInt())), Screen.LOOK_COLOUR)

    /** A photo in three colours, as a gallery could give it. */
    private fun photo(): String {
        val file = java.io.File.createTempFile("photo", ".png")
        val picture = android.graphics.Bitmap.createBitmap(300, 500, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(picture)
        canvas.drawColor(0xFFF2A65A.toInt())
        canvas.drawRect(0f, 300f, 300f, 500f, android.graphics.Paint().apply { color = 0xFF1B6E8C.toInt() })
        canvas.drawCircle(210f, 210f, 60f, android.graphics.Paint().apply { color = 0xFFFFF1D0.toInt() })
        file.outputStream().use { picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        return android.net.Uri.fromFile(file).toString()
    }

    @Test fun lookFromAPhoto() {
        val uri = photo()
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val colours = kotlinx.coroutines.runBlocking { WallpaperFiles.colours(context, uri) }!!
        val graph = graph(still.fromPhoto(uri, colours))
        show(graph) { Screen.LOOK_WALLPAPER.draw(graph) }
        waitForPhoto()
        shoot("look_photo")
    }

    @Test fun homePhoto() {
        val graph = graph(still.copy(homePhoto = ChatWallpaper.Photo(photo(), 0.6f)))
        show(graph) { Screen.LOOK.draw(graph) }
        waitForPhoto()
        shoot("look_home_photo")
    }

    /** The photo is read on a thread of its own. */
    private fun waitForPhoto() = repeat(10) { Thread.sleep(50); rule.waitForIdle() }

    @Test fun surprise() {
        val graph = graph(still.surprise(kotlin.random.Random(4)))
        show(graph) { Screen.LOOK_BUBBLES.draw(graph) }
        shoot("look_surprise")
    }

    @Test fun hindiFonts() {
        val graph = graph()
        show(graph) {
            val config = android.content.res.Configuration(androidx.compose.ui.platform.LocalConfiguration.current).apply { setLocale(java.util.Locale.forLanguageTag("hi-IN")) }
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalConfiguration provides config) { Screen.LOOK_TEXT.draw(graph) }
        }
        shoot("look_text_hindi")
    }

    @Test fun useInOtherChats() {
        val graph = graph { it.copy(chats = mapOf(aai to ChatOverrides(look = ChatLook(accent = 0xFF0B7A75.toInt())))) }
        show(graph) { Screen.CHAT_LOOK.draw(graph) }
        rule.onNodeWithContentDescription("Use this look in other chats").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Rohan Kulkarni").performClick()
        shoot("chat_look_others")
    }

    @Test fun homeSection() {
        val graph = graph()
        show(graph) { Screen.HOME.draw(graph) }
        rule.onNodeWithText("Bills").performClick(); shoot("home_section")
    }
}
