package com.dhananjaytech.messages.ai

import com.dhananjaytech.messages.intel.ModelMoney
import com.dhananjaytech.messages.intel.ModelReading
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.util.Random
import kotlin.math.ln
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The app reads a message exactly as the training code does. The pack is the one that goes into the app, else the test pack. */
class ContractTest {
    private val cases = Case.all(File(System.getProperty("cases"), "cases.json").readText())
    private val file = File(System.getProperty("pack"), "pack.bin").readBytes()
    private fun pack() = PackFile.read(ByteBuffer.wrap(file))

    @Test
    fun everyCaseGivesTheSamePieces() {
        val pieces = pack().pieces
        val text = Encoded()
        // The second time the words come from the memory of the first.
        repeat(2) { for (case in cases) { pieces.encode(case.sender, case.body, text); case.checkPieces(text) } }
    }

    @Test
    fun everyCaseGivesTheSameAnswers() {
        val pack = pack()
        val text = Encoded()
        val scores = Scores()
        for (case in cases) {
            pack.pieces.encode(case.sender, case.body, text)
            case.floats("kind_logits").copyInto(scores.kind)
            case.floats("money_logits").copyInto(scores.money)
            case.floats("direction_logits").copyInto(scores.direction)
            // The file has the best class of each piece and the confidence of each value: rows that give both.
            scores.roles.fill(0f)
            for ((i, best) in case.roleClasses.withIndex()) {
                val p = case.spans.firstOrNull { text.starts[i] < it.end && text.ends[i] > it.start }?.conf ?: 0.9f
                scores.roles[i * Scores.CLASSES + best] = maxOf(0.001f, ln((Scores.CLASSES - 1) * p / (1.00001f - p))) * pack.limits.roleTemperature
            }
            case.checkReading(Reading.of(case.body, text, scores, pack.limits))
        }
    }

    /** decode_cases.json: the decoder alone, with pieces that the tokenizer seldom makes. */
    @Test
    fun everyDecoderCaseGivesTheSameValues() {
        val limits = pack().limits
        val cases = Json.parseToJsonElement(File(System.getProperty("cases"), "decode_cases.json").readText()).jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 9)
        for (case in cases) {
            fun parts(list: String) = case.getValue(list).jsonArray
            val name = case.getValue("name").jsonPrimitive.content
            val text = Encoded()
            val scores = Scores()
            for ((i, offsets) in parts("offsets").withIndex()) {
                text.add(5, offsets.jsonArray[0].jsonPrimitive.int, offsets.jsonArray[1].jsonPrimitive.int)
                scores.roles[i * Scores.CLASSES + parts("role_classes")[i].jsonPrimitive.int] = 100f
            }
            val want = parts("spans").map { it.jsonObject }.map { s -> listOf("role", "start", "end", "text").map { s.getValue(it).jsonPrimitive.content } }
            val got = Reading.of(case.getValue("body").jsonPrimitive.content, text, scores, limits).values
            assertEquals(want, got.map { listOf(it.role.name.lowercase(), "${it.start}", "${it.end}", it.text) }, name)
        }
    }

    /** Part 3 and 5 of the contract: what the model did not read to the end changes no money, and a state other than "done" can stop a payment. */
    @Test
    fun aCutMessageChangesNoMoney() {
        val pack = pack()
        val text = Encoded()
        val scores = Scores()
        val sure = PackFile.Limits(1f, 1f, 1f, 1f, FloatArray(22) { .9f }, FloatArray(18) { .9f }, FloatArray(6) { .9f }, FloatArray(48) { .9f }, FloatArray(9) { .9f })
        fun read(body: String, money: ModelMoney): ModelReading {
            pack.pieces.encode("", body, text)
            scores.money.fill(0f)
            scores.money[money.ordinal] = 50f
            scores.kind[1] = 50f
            scores.direction[1] = 50f
            scores.roles.fill(0f)
            scores.roles[(text.size - 1) * Scores.CLASSES + 1] = 100f // the last piece is an amount
            return Reading.of(body, text, scores, sure)
        }
        val short = read("Rs 5", ModelMoney.PENDING)
        assertTrue(short.veto && short.money.overRules && short.direction.alone && short.values.single().overRules)
        assertFalse(read("Rs 5", ModelMoney.DONE).veto)
        val long = read("Rs 5" + ",a".repeat(300), ModelMoney.PENDING)
        assertTrue(long.cut && long.kind.overRules)
        assertFalse(long.veto || long.money.alone || long.money.overRules || long.direction.alone || long.direction.overRules)
        assertFalse(long.values.single().alone || long.values.single().overRules)
    }

    /** Contract version 3: limits that a pack may leave out. They reach the reading, for `Join` of the rules. */
    @Test
    fun theLimitsForTheModelAloneReachTheReading() {
        val pack = pack()
        assertTrue(pack.limits.scamAlone in 0.5f..2f && pack.limits.payAlone in 0.5f..2f && pack.limits.unscam in 0.5f..2f && pack.limits.payBare in 0.5f..2f)
        val text = Encoded()
        pack.pieces.encode("", "Rs 5", text)
        val reading = Reading.of("Rs 5", text, Scores(), pack.limits)
        assertEquals(pack.limits.scamAlone to pack.limits.payAlone, reading.scamAlone to reading.payAlone)
        assertEquals(pack.limits.unscam to pack.limits.payBare, reading.unscam to reading.payBare)
        assertEquals(
            listOf(pack.limits.scamPhone, pack.limits.scamNew, pack.limits.scamKnown, pack.limits.payWay, pack.limits.payProof, pack.limits.payDoubt),
            listOf(reading.scamPhone, reading.scamNew, reading.scamKnown, reading.payWay, reading.payProof, reading.payDoubt),
        )
    }

    /** Whatever arrives: the pieces cover the body without a gap, and a used memory of words changes nothing. */
    @Test
    fun anyTextIsCoveredByItsPieces() {
        val random = Random(10)
        val shared = pack().pieces
        val text = Encoded()
        val again = Encoded()
        repeat(3_000) { round ->
            val body = buildString {
                repeat(random.nextInt(60)) {
                    when (random.nextInt(8)) {
                        0 -> append("  \u2581\t\n\u00A0"[random.nextInt(6)])
                        1 -> append(random.nextInt(100_000))
                        2 -> append(random.nextInt(0x10000).toChar()) // also half a pair
                        3 -> appendCodePoint(0x1F300 + random.nextInt(0x400))
                        4 -> append((0x900 + random.nextInt(0x480)).toChar())
                        else -> append(cases[random.nextInt(cases.size)].body.split(' ').random(kotlin.random.Random(round)))
                    }
                }
            }
            shared.encode("AX-ODD", body, text)
            var end = 0
            for (i in 0 until text.size) if (text.starts[i] >= 0) {
                assertTrue(text.starts[i] == end || (text.ends[i] == end && text.starts[i] == text.starts[i - 1]), "a gap in \"$body\"")
                end = text.ends[i]
            }
            assertTrue(text.cut || end == body.length)
            shared.encode("AX-ODD", body, again)
            assertEquals(text.ids.toList(), again.ids.toList())
        }
    }

    @Test
    fun aWordWithoutEndCostsNoSeconds() {
        val pieces = pack().pieces
        val start = System.nanoTime()
        for (word in listOf("a", "ab", " ", "क", "漢", "\uD83D")) Encoded().also { pieces.encode("", word.repeat(100_000), it) }.let { assertTrue(it.cut) }
        assertTrue(System.nanoTime() - start < 2_000_000_000)
    }

    @Test
    fun aMessageTakesLessThan50Microseconds() {
        val text = Encoded()
        val times = LongArray(60) {
            val pieces = pack().pieces // No word is known at the start of a round.
            val start = System.nanoTime()
            for (case in cases) pieces.encode(case.sender, case.body, text)
            (System.nanoTime() - start) / cases.size
        }
        val load = LongArray(20) { val start = System.nanoTime(); pack(); System.nanoTime() - start }.min()
        println("pieces: ${times.min() / 1000.0} µs for a message, best round of 60 with no word known; tables loaded in ${load / 1000} µs")
        assertTrue(times.min() < 50_000, "${times.min()} ns")
    }
}
