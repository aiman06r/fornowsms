package com.dhananjaytech.messages.testing

import android.os.Looper
import org.junit.rules.ExternalResource
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * For tests of a screen with a paged list. Compose has one UI dispatcher for all tests of a process; work that is
 * still queued when a test ends must run before Robolectric empties the looper, or every later paged list stays on
 * "loading". Put it outside the Compose rule:
 *
 *     @get:Rule(order = 0) val drained = DrainedLooper()
 *     @get:Rule(order = 1) val rule = createComposeRule()
 */
class DrainedLooper(private val millis: Long = 200) : ExternalResource() {
    override fun after() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
}
