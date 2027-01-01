package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.SenderInfo
import com.dhananjaytech.messages.intel.SenderSuffix
import com.dhananjaytech.messages.intel.SmsInsight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every text and number is invented. */
class CodeTextTest {
    @Test fun aCodeIsFoundInTheLanguagesOfTheApp() = listOf(
        "Your OTP is 482916", "482 916 is your verification code", "Password: 4829", "आपका ओटीपी 482916 है", "तुमचा कोड 4829 आहे", "আপনার ওটিপি 482916", "તમારો કોડ 4829 છે",
        "ਤੁਹਾਡਾ ਓਟੀਪੀ 482916", "உங்கள் ஓடிபி 482916", "మీ ఓటీపీ 482916", "ನಿಮ್ಮ ಒಟಿಪಿ 482916", "നിങ്ങളുടെ ഒടിപി 482916",
        "Your OTP is 48-29-16", "ఓటిపి 482916", "@shop.example #482916", "ଓଟିପି 482916", "Use 482916 to verify your number", "PIN code 411001. Login PIN 4829",
        "<#> 482916 Sample", "Your login PIN code: 482916", "Hello, 482916.\n@shop.example #482916",
        "See below\n<#> 482916 Sample", "Your verification PIN code: 482916",
    ).forEach { assertTrue(it, it.mayHoldCode()); assertFalse(it, Regex("48-?29").containsMatchIn(it.withCoveredCode())) }

    @Test fun otherDashesAndSpacesHideNoCode() = listOf("Your OTP is 482\u2013916", "Your OTP is 482\u00A0916", "Your OTP is 482  916", "OTP: 48 29", "OTP is 482 - 916", "Your code 4 829", "ओटीपी: 48 29", "Your OTP is 48   29\t 16", "Your OTP is 4 8  2 9 1 6", "Your OTP is 48\u200B2916", "మీ పాస్‌వర్డ్ 482\u2011916").forEach { assertTrue(it, it.mayHoldCode()) }

    @Test fun anOrdinaryTextStays() = listOf("The train leaves at 1830", "Send me the code please", "Call 9000000042 about the code", "The coder paid 1,250.00", "Happy new year 2027", "",
        "One-time fee ₹2500", "Please verify invoice 482916", "தேர்வுக்குப் பின் ₹2500 செலுத்தவும்", "Flat 4, PIN code 411001", "Flat 4, PIN code 411  001", "The code is 12", "OTP 12.50 34", "पिन कोड 411 001", "பின் கோடு 600001")
        .forEach { assertEquals(it, it.withCoveredCode()) }

    /** Text from a friend is not read for codes by the engine. */
    @Test fun aCodeFromAFriendIsNoTitle() {
        val message = Message(MessageId("a"), ConversationId("c"), "+91 90000 00042", "Your OTP is 482916", 0)
        assertTrue(message.hasCode)
        assertEquals(null, message.reminderTitle(80, hidesAmounts = false))
        assertEquals("Dinner at 8?", message.copy(body = "\nDinner at 8?").reminderTitle(80, hidesAmounts = true))
        assertEquals(null, message.copy(body = "Pay CAD 48.20").reminderTitle(80, hidesAmounts = true))
    }

    /** A pasted list of addresses must not hold up the page. */
    @Test fun aLongListIsReadAtOnce() {
        val list = "Flat 4, PIN code 411001\n".repeat(4_000)
        val begin = System.nanoTime()
        assertFalse(list.mayHoldCode())
        assertEquals(list, list.withCoveredCode())
        val empty = "\n".repeat(200_000)
        assertFalse(empty.mayHoldCode())
        val sites = (1..5_000).joinToString("\n") { "@shop.example #A${10_000 + it}" }
        assertFalse("A1" in sites.withCoveredCode())
        val passwords = "password is ".repeat(10_000) + "a1".repeat(20_000) + " is your ".repeat(10_000)
        assertFalse(passwords.mayHoldCode())
        assertTrue("too slow", System.nanoTime() - begin < 2_000_000_000)
    }

    @Test fun everyWebsiteCodeOfAForwardedTextIsCovered() = assertEquals("@shop.example #••••\n@other.example #••••", "@shop.example #A1B2\n@other.example #C3D4".withCoveredCode())

    @Test fun theSubjectOfAPictureMessageCountsToo() =
        assertTrue(Message(MessageId("a"), ConversationId("c"), "+91 90000 00042", "", 0, subject = "OTP 48-29-16").hasCode)

    @Test fun aSubjectAndABodyMakeOneCode() {
        val message = Message(MessageId("a"), ConversationId("c"), "+91 90000 00042", "48-29-16", 0, subject = "Your OTP")
        assertTrue(message.hasCode)
        assertEquals(null, message.reminderTitle(80, hidesAmounts = false))
        assertTrue(message.copy(subject = "OTP 482916", body = "See attached").hasCode)
        // The engine has sorted the body and sees no code in it.
        val sorted = SmsInsight(MessageKind.SERVICE, 0.9f, SenderInfo("VM-SAMPLE-S", "SAMPLE", null, SenderSuffix.SERVICE, false), null, emptyList(), emptyList(), emptyList(), null, emptyList(), emptyList(), 1)
        assertTrue(message.copy(body = "482916", insight = sorted).hasCode)
        assertFalse(message.copy(subject = "Dinner", body = "At 1830").hasCode)
    }

    @Test fun aPasswordWithLettersIsCoveredToo() {
        for (text in listOf("Your password is A7B2C9", "OTP A7B2C9", "OTP\nA7B2C9", "Passcode: a7b2c9", "Login code is A7B2C9.", "Verification code A7B2C9", "A7B2C9 is your OTP", "A7B2C9 is your Sample login code"))
            assertEquals(text, text.replace(Regex("(?i)A7B2C9"), "••••••"), text.withCoveredCode())
        for (text in listOf("Promo code: SAVE20", "Use code SAVE20 for tea", "SAVE20 is your coupon code", "The code is on page B12", "Password reset for Flat B1204", "I forgot the password again"))
            assertEquals(text, text.withCoveredCode())
    }

    @Test fun aKnownCodeIsCoveredAsTheTextWritesIt() {
        for (text in listOf("330918", "330 918", "330  918", "33-09-18", "3 3 0 9 1 8", "330–918", "३३० ९१८", "330\u00A0918", "330\u2212918", "330\u200B918", "330\u200B \u200B918")) assertEquals("Tell the guard ••, gate 4.", "Tell the guard $text, gate 4.".withCovered("330918", "••"))
        assertEquals("Pass •• and AB12345", "Pass ab-1234 and AB12345".withCovered("AB1234", "••"))
        assertEquals("Order 1330918", "Order 1330918".withCovered("330918", "••"))
        assertEquals("•• और ••", "३३०९१८ और 330-918".withCovered("330918", "••"))
        assertEquals("Nothing", "Nothing".withCovered("-", "••"))
    }

    @Test fun onlyTheFiguresAreCovered() = assertEquals("••• ••• is your code. Reply to Isha at 9", "482 916 is your code. Reply to Isha at 9".withCoveredCode())
}
