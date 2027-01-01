package com.dhananjaytech.messages.baselineprofile

import android.graphics.Rect
import android.os.SystemClock
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import kotlin.math.abs
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val APP = "com.dhananjaytech.messages"

/** How long the app, which is not compiled here, may take for a new page. */
private const val SLOW = 15_000L

/**
 * Plays what a user does most and writes down which code runs. The app must be the SMS app, past its first start, with
 * messages, in English. The result goes into `:app`.
 */
@RunWith(AndroidJUnit4::class)
class StartProfile {
    @get:Rule
    val rule = BaselineProfileRule()

    /** From the tap on the icon to the rows of Home. */
    @Test
    fun start() = rule.collect(APP, maxIterations = 4, stableIterations = 2, includeInStartupProfile = true) { openHome() }

    /** A process that starts only because a message arrives. The script sends messages all the time. */
    @Test
    fun arrival() = rule.collect(APP, maxIterations = 2, stableIterations = 2, includeInStartupProfile = true) {
        openHome()
        pressHome(2_000)
        // Not `killProcess()`: after a force stop Android can hold the next message back.
        device.executeShellCommand("am kill $APP")
        val end = SystemClock.uptimeMillis() + 40_000
        while (device.executeShellCommand("pidof $APP").isBlank() && SystemClock.uptimeMillis() < end) Thread.sleep(300)
        Thread.sleep(6_000)
    }

    /** Home, a chat of a person or a company, search, and the other tabs. */
    @Test
    fun pages() = rule.collect(APP, maxIterations = 3, stableIterations = 2) {
        openHome()
        scroll()
        for (place in listOf(0.46f, 0.62f)) {
            // The finger stops a list that still moves, and then no chat opens.
            check((0..2).any { val row = restingRow(place); device.click(row.centerX(), row.centerY()); device.wait(Until.gone(tab("Reminders")), SLOW) == true }) { "no chat opened" }
            Thread.sleep(1_500)
            scroll(first = -1)
            device.pressBack()
            check(device.wait(Until.hasObject(tab("Reminders")), SLOW) == true) { "Home did not come back" }
            Thread.sleep(700)
        }
        device.executeShellCommand("am start -a android.intent.action.VIEW -d dtmessages://open/search -n $APP/.MainActivity")
        Thread.sleep(1_500)
        device.executeShellCommand("input text bill")
        Thread.sleep(2_000)
        device.pressBack() // the keyboard
        if (device.wait(Until.hasObject(tab("Reminders")), 4_000) != true) device.pressBack()
        for (name in listOf("Reminders", "Money", "Settings", "Messages")) {
            // Home has words with the same start; the bar is at the bottom.
            device.wait(Until.hasObject(tab(name)), SLOW)
            device.findObjects(tab(name)).maxBy { it.visibleBounds.bottom }.click()
            Thread.sleep(1_200)
            scroll(times = 2)
        }
    }

    private fun MacrobenchmarkScope.openHome() {
        pressHome()
        startActivityAndWait()
        check(device.wait(Until.hasObject(tab("Reminders")), 15_000) == true) { "Home did not come" }
        // The rows come after the bar. Work that waits for them runs in the next seconds.
        Thread.sleep(4_000)
    }

    /**
     * The row of a chat nearest to [place] (0 to 1, from the top), once it stands still. The app is not compiled here and
     * can be seconds behind the fingers that threw its list.
     */
    private fun MacrobenchmarkScope.restingRow(place: Float): Rect {
        var before: Rect? = null
        repeat(40) {
            // A row is as wide as the screen and can be held. The bar at the bottom covers the last one.
            val row = runCatching { device.findObjects(By.clickable(true).longClickable(true)).map { it.visibleBounds } }.getOrDefault(emptyList())
                .filter { it.width() > device.displayWidth * 0.8f && it.bottom < device.displayHeight * 0.85f }
                .minByOrNull { abs(it.centerY() - device.displayHeight * place) }
            if (row != null && row == before) return row
            before = row
            Thread.sleep(700)
        }
        error("no row of a chat stood still")
    }

    /** Throws the list up and down again. [first] = -1 starts downwards, as a chat needs that opens at its end. */
    private fun MacrobenchmarkScope.scroll(times: Int = 4, first: Int = 1) {
        val x = device.displayWidth / 2
        val low = (device.displayHeight * 0.75f).toInt()
        val high = (device.displayHeight * 0.25f).toInt()
        for (way in listOf(first, -first)) repeat(times) {
            if (way > 0) device.swipe(x, low, x, high, 20) else device.swipe(x, high, x, low, 20)
            Thread.sleep(450)
        }
    }

    /** A tab says its name, and after a comma how many messages are unread. */
    private fun tab(name: String): BySelector = By.desc(Pattern.compile("$name(,.*)?", Pattern.DOTALL))
}
