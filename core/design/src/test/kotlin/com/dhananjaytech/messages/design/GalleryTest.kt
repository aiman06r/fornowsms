package com.dhananjaytech.messages.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.design.theme.ListDensity
import com.dhananjaytech.messages.design.theme.Preset
import com.dhananjaytech.messages.design.theme.ThemeMode
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws every component in light, dark, black and at 200% text. Look at the pictures after a change. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w392dp-h3400dp-xhdpi")
class GalleryTest {
    @get:Rule val rule = createComposeRule()

    private val light = DesignSpec(mode = ThemeMode.Light)
    private val looks = mapOf(
        "light" to light,
        "dark" to light.copy(mode = ThemeMode.Dark),
        "black" to light.copy(mode = ThemeMode.Black),
        "big" to light.copy(textScale = 2f),
    )

    private fun shoot(name: String, spec: DesignSpec, height: Int? = null, content: @Composable () -> Unit) {
        rule.setContent {
            AppTheme(spec) { Box(Modifier.width(392.dp).then(if (height == null) Modifier else Modifier.height(height.dp))) { content() } }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    private fun each(look: String, name: String, height: Int? = null, content: @Composable () -> Unit) =
        shoot("${name}_$look", looks.getValue(look), height, content)

    @Test fun inboxLight() = each("light", "inbox", 850) { Inbox() }
    @Test fun inboxDark() = each("dark", "inbox", 850) { Inbox() }
    @Test fun inboxBlack() = each("black", "inbox", 850) { Inbox() }
    @Test fun inboxBig() = each("big", "inbox", 850) { Inbox(copied = true, composeOpen = false) }
    @Test fun settingsLight() = each("light", "settings", 850) { Settings() }
    @Test fun settingsDark() = each("dark", "settings", 850) { Settings() }
    @Test fun settingsBlack() = each("black", "settings", 850) { Settings() }
    @Test fun settingsBig() = each("big", "settings", 1100) { Settings() }
    @Test fun detailLight() = each("light", "detail", 850) { Detail() }
    @Test fun detailDark() = each("dark", "detail", 850) { Detail() }
    @Test fun detailBlack() = each("black", "detail", 850) { Detail() }
    @Test fun detailBig() = each("big", "detail", 1100) { Detail() }
    @Test fun controlsLight() = each("light", "controls", 2300) { Controls() }
    @Test fun controlsDark() = each("dark", "controls", 2300) { Controls() }
    @Test fun controlsBlack() = each("black", "controls", 2300) { Controls() }
    @Test fun controlsBig() = each("big", "controls", 3000) { Controls() }
    @Test fun iconsLight() = each("light", "icons", 1420) { Icons() }
    @Test fun iconsDark() = each("dark", "icons", 1420) { Icons() }
    @Test fun iconsBlack() = each("black", "icons", 1420) { Icons() }
    @Test fun iconsBig() = each("big", "icons", 1420) { Icons() }
    @Test fun overlaysLight() = each("light", "overlays", 960) { Overlays() }
    @Test fun overlaysDark() = each("dark", "overlays", 960) { Overlays() }
    @Test fun overlaysBlack() = each("black", "overlays", 960) { Overlays() }
    @Test fun overlaysBig() = each("big", "overlays", 960) { Overlays() }

    @Test fun materialYou() = shoot("preset_material", Preset.MaterialYou.applyTo(light), 850) { Inbox() }
    @Test fun compact() = shoot("preset_compact", Preset.Compact.applyTo(light).copy(mode = ThemeMode.Light), 850) { Inbox() }
    @Test fun large() = shoot("preset_large", Preset.LargeAndClear.applyTo(light).copy(mode = ThemeMode.Light), 850) { Inbox() }
    @Test fun classic() = shoot("preset_classic", Preset.ClassicOrganizer.applyTo(light).copy(mode = ThemeMode.Light), 850) { Inbox() }
    @Test fun stylesLight() = shoot("styles_light", light, 1760) { Styles(light) }
    @Test fun stylesDark() = looks.getValue("dark").let { shoot("styles_dark", it, 1760) { Styles(it) } }
    @Test fun bubblesLight() = shoot("bubbles_light", light, 1590) { Bubbles(light) }
    @Test fun bubblesDark() = looks.getValue("dark").let { shoot("bubbles_dark", it, 1590) { Bubbles(it) } }
    @Test fun roomyDark() = shoot("density_roomy", looks.getValue("dark").copy(density = ListDensity.Roomy, glass = 0f), 850) { Inbox() }
}
