package com.dhananjaytech.messages

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What `:app` hands to telephony. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PortsTest {
    /** Telephony must see the same locks as the pages: when the user opens "chosen chats", its lists get their words back. */
    @Test
    fun telephonyGetsTheLocksOfTheData() {
        val parts = RealParts(ApplicationProvider.getApplicationContext())
        assertSame(parts.data.lock, Ports(parts.data, null) {}.lock)
    }

    /** Telephony asks the model of this build, and nothing waits in a build without one. */
    @Test
    fun telephonyAsksTheModelOfTheApp() {
        val parts = RealParts(ApplicationProvider.getApplicationContext())
        assertSame(parts.model, Ports(parts.data, parts.model) {}.model)
        assertEquals("the stored messages are read by it too", parts.model != null, parts.data.modelRead != null)
        assertNull(Ports(parts.data, null) {}.model)
    }
}
