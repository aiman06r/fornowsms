package com.dhananjaytech.messages.intel

import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** The patterns of the rules and rules.bin, which says for a whole text which of them can fit. */
class RxTest {
    /** RxTable writes rules.bin. A pattern that it does not know still works, but as a slow regular expression. */
    @Test fun the_pattern_file_is_up_to_date() {
        val packed = javaClass.getResourceAsStream("/sms-intel/rules.bin")!!.readBytes()
        val made = RxTable.pack(RxTable.patterns())
        if (made.contentEquals(packed)) return
        val new = File("build/reports/rules.bin").apply { parentFile.mkdirs(); writeBytes(made) }
        fail("rules.bin is old from byte ${made.indices.firstOrNull { it >= packed.size || made[it] != packed[it] }} on (${packed.size} bytes, now ${made.size}). Copy $new to src/main/resources/sms-intel")
    }

    /** Every pattern on every tenth message of the tables: the same places and the same groups as java.util.regex. */
    @Test fun patterns_fit_as_regular_expressions_do() {
        val texts = listOf("english_and_world.txt", "indian_languages.txt", "outside.txt", "payments.txt").flatMap { file ->
            javaClass.getResourceAsStream("/intel/$file")!!.bufferedReader().readLines().filter { '~' in it && !it.startsWith("#") }.map { it.substringAfterLast('~') }
        }.filterIndexed { i, _ -> i % 10 == 0 }
        assertTrue(texts.size > 150, "only ${texts.size}")
        // Letters with accents and of other scripts beside digits and words, digits of other scripts, and characters of two halves, whole and broken.
        val random = Random(11)
        val pieces = listOf("é", "ü", "ñ", "e\u0301", "\u0301", "đ", "में", "रु", "ক", "ల్లో", "०५", "٣", "д", "\uD801\uDC28", "\uD83D\uDE00", "\uD801", "\uDC28", "1234", "123456", "5", "12,500.00", " ", " ", " ", "-", "(", "debited", " debited", "rs", "rs.", "apr", "OTP", "code ", "a/c ", "XX", "PNR ", "seat ", "to ", "from ", "will be ", "6E ", "25-12", "_", "K")
        val odd = List(400) { buildString { repeat(random.nextInt(2, 9)) { append(pieces.random(random)) } } }
        val wrong = RxCheck.check(texts + odd + listOf("", " ", "\n", "1", "a", "\uD83D\uDE00", "\uD83D", "1".repeat(300), "Rs. 1,00,000.50\r\n"))
        assertEquals(emptyMap(), wrong)
    }

    @Test fun a_pattern_that_the_file_does_not_know_works_too() {
        val rx = Rx("""(zebra|gnu)s? (\d+)""")
        val f = Folded.of("Two Zebras 12, one gnu 7")
        assertEquals(listOf("zebras 12", "gnu 7"), rx.findAll(f).map { it.value }.toList())
        assertEquals(listOf("gnu 7", "gnu", "7"), rx.find(f, "a gnu 7")!!.groupValues)
        assertNull(rx.findInText(f)?.takeIf { it.value.startsWith("Z") })
        assertEquals("Two x, one x", Rx("""[zg]\w+ \d+""", ignoreCase = true).replace("Two Zebras 12, one gnu 7", "x"))
    }

    /** These patterns have no program, so the regular expressions of this machine run; the test above holds the programs against them. */
    @Test fun a_word_has_accents_but_no_indian_letters() {
        fun fits(pattern: String, text: String) = Rx(pattern).containsMatchIn(text)
        // One Latin word, whatever its accents.
        for ((word, text) in listOf("apr" to "après 5 jours", "cr" to "crédito", "bit" to "débité", "bit" to "de\u0301bite\u0301", "ber" to "über")) assertFalse(fits("\\b$word\\b", text), text)
        for (text in listOf("é1234 paid", "café1234 paid", "a1234 paid", "e\u03011234 paid")) assertFalse(fits("(?<!\\w)\\d{4} paid", text), text)
        assertEquals("débité", Rx("""\w+""").find("débité 500")?.value)
        // A number or a Latin word that touches an Indian word is one of its own, also behind a vowel sign.
        for (text in listOf("500रुपये", "को500", "में500", "₹500ల్లో", "রু500টাকা")) assertTrue(fits("\\b500\\b", text), text)
        for (text in listOf("OTPहै", "आपकेOTP", "ನಿಮ್ಮOTPಯನ್ನು")) assertTrue(fits("\\bOTP\\b", text), text)
        // The digits of all scripts are 0 to 9 in a folded text.
        assertEquals("500", Rx("""\d+""").find(Folded.of("रु ५००"))?.value)
        assertFalse(fits("\\d", "५"))
    }

    @Test fun a_character_of_two_halves_is_one() {
        val otherLetter = "\uD801\uDC28"
        val number = Rx("""(?<![\p{L}\d.,/:₹$€£+*-])(\d{4,8}|\d{3} \d{3})(?![\p{L}\d%]|[.,/:-]\d| \d{3})""")
        assertNull(number.find(Folded.of(otherLetter + "123456")))
        assertEquals("123456", number.find(Folded.of("\uD83D\uDE00123456"))?.value)
        // The limit does not cut one in two.
        val f = Folded.of("a".repeat(Folded.LIMIT - 1) + otherLetter)
        assertEquals("a".repeat(Folded.LIMIT - 1), f.text)
        assertEquals(Folded.LIMIT, Folded.of("a".repeat(Folded.LIMIT - 2) + otherLetter + "b").length)
    }

    @Test fun a_damaged_or_old_file_is_not_used() {
        val file = javaClass.getResourceAsStream("/sms-intel/rules.bin")!!.readBytes()
        assertNotNull(RxTables.of(file))
        fun changed(at: Int) = file.clone().also { it[at] = (it[at] + 1).toByte() }
        val bad = listOf(ByteArray(0), file.copyOf(5), file.copyOf(RxTables.HEAD), file.copyOf(file.size / 2), file.copyOf(file.size - 1), file + 0, changed(3), changed(20), changed(file.size / 2), changed(file.size - 1), file.copyOfRange(RxTables.HEAD, file.size))
        for (b in bad) assertNull(RxTables.of(b), "${b.size} bytes")

        // Without the file the engine says the same, in its own classes.
        val apart = RxTable.apart(changed(file.size / 2))
        val path = "com.dhananjaytech.messages.intel"
        val engine = apart.loadClass("$path.RuleIntel").getDeclaredConstructor().newInstance()
        val input = apart.loadClass("$path.SmsInput")
        val make = input.constructors.first { it.parameterCount == 6 }
        val analyze = engine.javaClass.getMethod("analyze", input)
        val mine = RuleIntel()
        val texts = listOf("Rs 450.00 debited from A/c XX4821 to Ravi Stores on 25-12-26. UPI Ref 635912345678.", "482913 is your OTP. Do not share it.", "é1234 debited", "खाता x5520 में500 रुपये जमा। शेष ₹9,300।", "Le 5 après-midi, 40 EUR débités", "PNR 9000041008, train 12951, 28 Dec 17:40, S4 21")
        for (text in texts) {
            val now = 1798171320000L
            val there = make.newInstance("VM-HDFCBK-S", text, now, false, "IN", "Asia/Kolkata")
            assertEquals(mine.analyze(SmsInput("VM-HDFCBK-S", text, now, false, "IN", "Asia/Kolkata")).toString(), analyze.invoke(engine, there).toString())
        }
    }

    /** Each round of a repeated group takes a piece of the stack. 256 KB is a quarter of what a thread of the app has. */
    @Test fun a_long_list_needs_little_stack() {
        val engine = RuleIntel()
        fun long(start: String, again: String, end: String = "") = start + again.repeat((Folded.LIMIT - start.length - end.length) / again.length) + end
        val flight = "Flight 6E 718 BOM-DEL on 28 Dec 17:40, PNR ABC123, seat 1"
        val texts = listOf(long(flight, ",1"), long(flight, ",1", ",9:"), flight + (2..99).joinToString("") { ",$it" }, long("Your film ticket, seats A1", ",A1"), long("Order no 1", "-1"),
            long("debited 1", ",11"), long("Rs 5 will ", "be "), long("Refund", " of"), long("Rs 5 ", "in "))
        var error: Throwable? = null
        val seats = ArrayList<List<String>>()
        Thread(null, {
            try { for (text in texts) for (sender in listOf("VM-INDIGO-S", "+919000041007")) engine.analyze(SmsInput(sender, text, 1798171320000L)).let { (it.detail as? Detail.Trip)?.let { d -> seats += d.seats } } } catch (e: Throwable) { error = e }
        }, "small", 256 * 1024).apply { start(); join() }
        assertNull(error, "$error")
        assertTrue(listOf("1") in seats && (1..10).map { "$it" } in seats, "$seats")
        val group = Regex("""\)[*+]|\)\{\d+,\}""")
        assertEquals(emptyList(), RxTable.patterns().map { it.pattern }.filter { group.containsMatchIn(it.replace(Regex("""\\.|\[(?:\\.|[^\]])*]"""), "x")) })
    }
}
