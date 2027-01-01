package com.dhananjaytech.messages.settings

import kotlin.math.abs
import com.dhananjaytech.messages.model.BlockRule
import com.dhananjaytech.messages.model.BlockKind
import com.dhananjaytech.messages.fake.FakeClock
import com.dhananjaytech.messages.design.text.Times
import android.os.Build
import android.content.Intent
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.model.settings.AppLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LogicTest {
    private val india = ZoneId.of("Asia/Kolkata")
    private fun at(text: String) = Instant.parse(text).toEpochMilli()

    @Test fun daysAndTimesFollowTheLanguageWithLatinDigits() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val now = at("2026-12-25T04:11:00Z") // 9:41 in India
        fun words(language: AppLanguage) = Times(app.inLanguage(language), india, false)
        assertEquals("Tomorrow, 12:05 AM", words(AppLanguage.ENGLISH).nearTime(at("2026-12-25T18:35:00Z"), now))
        AppLanguage.entries.forEach { language ->
            val day = words(language).near(at("2025-12-18T03:45:00Z"), now)
            assertTrue(day, day.contains("18") && day.contains("2025"))
            val days = app.inLanguage(language).resources.getQuantityString(R.plurals.settings_days, 90, 90)
            assertTrue(days, days.contains("90"))
        }
    }

    @Test fun makerIsKnownByAnyOfItsNames() {
        assertEquals(PhoneMaker.XIAOMI, PhoneMaker.of("Xiaomi", "POCO"))
        assertEquals(PhoneMaker.OPPO, PhoneMaker.of("OnePlus", "OnePlus"))
        assertEquals(PhoneMaker.OTHER, PhoneMaker.of("Google", "google"))
    }

    @Test fun gateClosesAsPlanned() = listOf(0f to 16f, 0.3f to 10f, 0.6f to 3f, 1f to 0f).forEach { (part, gap) -> assertEquals(gap, gateGap(part), 0.001f) }

    @Test fun theMoveEndsWithSmsOrganizer() {
        fun left(day: String) = daysLeftToMove(FakeClock(at(day)))
        assertEquals(23, left("2026-12-25T04:11:00Z"))
        assertEquals(0, left("2027-01-17T18:29:00Z")) // 23:59 in India
        assertNull(left("2027-01-17T18:31:00Z"))
    }

    @Test fun startOfANumberIsAPatternWithAStarAtItsEnd() {
        fun rule(value: String, kind: BlockKind = BlockKind.PATTERN) = BlockRule("a", kind, value, false).start
        assertEquals("140", rule("140*"))
        assertEquals("+91140", rule("+91140*"))
        assertNull(rule("*140*"))
        assertNull(rule("AD-*"))
        assertNull(rule("*"))
        assertNull(rule("140*", BlockKind.WORD))
    }

    @Test fun padlockShakesSixDegreesAtMostAndRests() {
        val angles = (0..100).map { padlockAngle(it / 100f) }
        assertTrue(angles.all { abs(it) <= 6f })
        assertTrue(angles.max() > 4f && angles.min() < -3f)
        assertEquals(0f, angles.first(), 0.001f)
        assertEquals(0f, angles.last(), 0.001f)
    }

    @Test fun reportHoldsTheVersionAndThePhoneAndNoMessage() {
        val mail = report("help@example.com", "Report a problem", "Example 1.0")
        assertEquals("mailto:", mail.dataString)
        val text = mail.getStringExtra(Intent.EXTRA_TEXT)!!.trim().lines()
        assertEquals(listOf("Example 1.0", "Android ${Build.VERSION.RELEASE}", "${Build.MANUFACTURER} ${Build.MODEL}"), text)
    }

    @Test fun placeOfAFolderIsKnown() {
        fun kind(authority: String, id: String) = folderKind("content://$authority/tree/$id")
        assertEquals(FolderKind.PHONE, kind("com.android.externalstorage.documents", "primary%3ABackups"))
        assertEquals(FolderKind.CARD, kind("com.android.externalstorage.documents", "1A2B-3C4D%3ABackups"))
        assertEquals(FolderKind.OTHER_APP, kind("com.example.cloud.documents", "abc123"))
    }

    @Test fun folderIsShownWithoutTheStorageName() {
        val tree = "content://com.android.externalstorage.documents/tree/"
        assertEquals("Backups/Messages", folderName(tree + "primary%3ABackups%2FMessages"))
        assertEquals("primary", folderName(tree + "primary%3A"))
    }

    @Test fun numbersAreGroupedTheIndianWay() = assertEquals("1,25,000", count(125_000))
}
