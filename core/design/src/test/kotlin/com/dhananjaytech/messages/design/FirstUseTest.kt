package com.dhananjaytech.messages.design

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.design.icon.CategoryIcon
import com.dhananjaytech.messages.design.icon.picture
import com.dhananjaytech.messages.design.theme.AppFont
import com.dhananjaytech.messages.design.theme.AppType
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Work that a page needs only one time may not come back at each visit, and not on the main thread where it can be done before. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class FirstUseTest {
    @get:Rule val rule = createComposeRule()

    @Test fun aPictureIsReadOnce() {
        var shown by mutableStateOf(true)
        val seen = mutableListOf<Painter>()
        rule.setContent { if (shown) seen += picture(CategoryIcon.Food) }
        rule.waitForIdle()
        shown = false
        rule.waitForIdle()
        repeat(3) { System.gc() }
        shown = true
        rule.waitForIdle()
        assertEquals(2, seen.size)
        assertEquals("the same bitmap", seen[0], seen[1])
    }

    @Test fun everyFontOfThePagesIsThereAfterPrepare() {
        for (font in listOf(AppFont.Inter, AppFont.Rounded)) {
            val type = AppType(font)
            val resolver = createFontFamilyResolver(ApplicationProvider.getApplicationContext<Context>())
            thread { type.prepare(resolver) }.join()
            val styles = AppType::class.java.methods.filter { it.returnType == TextStyle::class.java && it.parameterCount == 0 }.map { it.invoke(type) as TextStyle }
            assertTrue("${styles.size} styles", styles.size > 30)
            val first = styles.map { resolver.resolve(it.fontFamily, it.fontWeight!!).value }
            // Compose holds a limited number of fonts. All of ours must fit, or each page would make them again.
            styles.forEachIndexed { i, style -> assertSame("$font $i", first[i], resolver.resolve(style.fontFamily, style.fontWeight!!).value) }
            println("$font: ${first.toSet().size} fonts")
        }
    }
}
