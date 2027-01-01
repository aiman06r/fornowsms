package com.dhananjaytech.messages.ai

import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.ModelDirection
import com.dhananjaytech.messages.intel.ModelMoney
import com.dhananjaytech.messages.intel.ModelReading
import com.dhananjaytech.messages.intel.ModelRole
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** One case of the pack's cases.json (part 6 of `ml/v10/CONTRACT.md`): what the reference in Python and the model on the Mac gave. */
class Case(private val json: JsonObject) {
    private fun text(name: String) = json.getValue(name).jsonPrimitive.content
    private fun ints(name: String) = json.getValue(name).jsonArray.map { it.jsonPrimitive.int }
    fun floats(name: String) = json.getValue(name).jsonArray.map { it.jsonPrimitive.float }.toFloatArray()

    class Span(val role: ModelRole, val start: Int, val end: Int, val text: String, val conf: Float)

    val sender = text("sender")
    val body = text("body")
    val roleClasses = ints("role_classes")
    val spans = json.getValue("spans").jsonArray.map { it.jsonObject }.map { s ->
        fun part(name: String) = s.getValue(name).jsonPrimitive
        Span(ModelRole.valueOf(part("role").content.uppercase()), part("start").int, part("end").int, part("text").content, part("conf").float)
    }

    internal fun checkPieces(got: Encoded) {
        val name = "\"$sender\" / \"${body.take(40)}\""
        assertEquals(ints("ids"), got.ids.take(got.size), name)
        assertTrue(got.ids.drop(got.size).all { it == 0 }, name)
        assertEquals(json.getValue("offsets").jsonArray.map { o -> o.jsonArray.map { it.jsonPrimitive.int } }, List(got.size) { listOf(got.starts[it], got.ends[it]) }, name)
        assertEquals(text("signature"), "len${got.length}", name)
        assertEquals(json.getValue("cut").jsonPrimitive.boolean, got.cut, name)
    }

    /** The largest distance of a confidence from the Mac's. Null: a label or a span is another one. */
    fun distance(got: ModelReading): Float? {
        val answer = json.getValue("answer").jsonObject
        fun label(head: String) = answer.getValue(head).jsonPrimitive.content
        fun conf(head: String) = answer.getValue("${head}_conf").jsonPrimitive.float
        val direction = if (got.direction.value == ModelDirection.NONE) "-" else got.direction.value.name.lowercase()
        if (label("kind") != got.kind.value.name || label("money") != got.money.value.name.lowercase() || label("direction") != direction) return null
        if (spans.map { listOf(it.role, it.start, it.end) } != got.values.map { listOf(it.role, it.start, it.end) }) return null
        val heads = listOf(conf("kind") - got.kind.confidence, conf("money") - got.money.confidence, conf("direction") - got.direction.confidence)
        return (heads + spans.zip(got.values).map { (want, have) -> want.conf - have.confidence }).maxOf(::abs)
    }

    /**
     * What an app would read in another way: a label or a value that is over its limit ("alone" in labels.json) on one side and
     * missing or under the limit on the other, or a confidence of these more than 0.1 away. An answer under its limit is not used.
     * Within 0.02 of a limit the rounding of the processor decides (seen on one phone: 2 values of 87 cases), no test can ask more.
     */
    internal fun usedOtherwise(got: ModelReading, limits: PackFile.Limits): List<String> {
        val answer = json.getValue("answer").jsonObject
        fun same(a: Float, b: Float, limit: Float) = maxOf(a, b) < limit + 0.02f || minOf(a, b) >= limit - 0.02f && abs(a - b) <= 0.1f
        fun head(name: String, labels: List<String>, of: FloatArray, label: String, conf: Float): String? {
            val want = answer.getValue(name).jsonPrimitive.content; val sure = answer.getValue("${name}_conf").jsonPrimitive.float
            val (mine, other) = labels.indexOf(want) to labels.indexOf(label)
            return if (if (mine == other) same(sure, conf, of[2 * mine]) else sure < of[2 * mine] + 0.02f && conf < of[2 * other] + 0.02f) null else "$name $want $sure -> $label $conf"
        }
        fun key(role: ModelRole, start: Int, end: Int) = "${role.name.lowercase()} $start-$end"
        val want = spans.associate { key(it.role, it.start, it.end) to it.conf }; val have = got.values.associate { key(it.role, it.start, it.end) to it.confidence }
        fun direction(it: ModelDirection) = if (it == ModelDirection.NONE) "-" else it.name.lowercase()
        return listOfNotNull(
            head("kind", MessageKind.entries.map { it.name }, limits.kind, got.kind.value.name, got.kind.confidence),
            head("money", ModelMoney.entries.map { it.name.lowercase() }, limits.money, got.money.value.name.lowercase(), got.money.confidence),
            head("direction", ModelDirection.entries.map(::direction), limits.direction, direction(got.direction.value), got.direction.confidence),
        ) + (want.keys + have.keys).filterNot { same(want[it] ?: 0f, have[it] ?: 0f, limits.roles[2 * ModelRole.valueOf(it.substringBefore(' ').uppercase()).ordinal]) }.map { "$it ${want[it]} -> ${have[it]}" }
    }

    fun checkReading(got: ModelReading) {
        val name = "\"$sender\" / \"${body.take(40)}\""
        val answer = json.getValue("answer").jsonObject
        fun check(head: String, label: String, conf: Float) {
            assertEquals(answer.getValue(head).jsonPrimitive.content, label, "$name: $head")
            assertTrue(abs(answer.getValue("${head}_conf").jsonPrimitive.float - conf) <= 0.01f, "$name: $head $conf")
        }
        check("kind", got.kind.value.name, got.kind.confidence)
        check("money", got.money.value.name.lowercase(), got.money.confidence)
        check("direction", if (got.direction.value == ModelDirection.NONE) "-" else got.direction.value.name.lowercase(), got.direction.confidence)
        // Python writes half a surrogate pair as U+FFFD; so does this way there and back.
        fun written(text: String) = String(text.toByteArray(Charsets.UTF_16LE), Charsets.UTF_16LE)
        assertEquals(spans.map { listOf(it.role, it.start, it.end, it.text) }, got.values.map { listOf(it.role, it.start, it.end, written(it.text)) }, name)
        for ((want, have) in spans.zip(got.values)) {
            assertEquals(body.substring(have.start, have.end), have.text)
            assertTrue(abs(want.conf - have.confidence) <= 0.01f, "$name: ${want.role} ${want.conf} ${have.confidence}")
        }
        assertEquals(json.getValue("cut").jsonPrimitive.boolean, got.cut, name)
    }

    companion object {
        fun all(file: String) = Json.parseToJsonElement(file).jsonArray.map { Case(it.jsonObject) }.also { assertTrue(it.size >= 20) }

        /** How far a phone's readings are from the Mac's, for the log. Never a text. */
        internal fun onPhone(cases: List<Case>, got: List<ModelReading>, limits: PackFile.Limits): String {
            val far = cases.zip(got).map { (case, reading) -> case.distance(reading) }
            return "cases ${cases.size}: another label or span in ${far.count { it == null }}, a confidence more than 0.01 away in ${far.count { it != null && it > 0.01f }}, " +
                "more than 0.05 away in ${far.count { it != null && it > 0.05f }}, largest distance ${far.filterNotNull().maxOrNull()}, " +
                "answers that an app could use and that differ: ${cases.zip(got).flatMapIndexed { i, (case, reading) -> case.usedOtherwise(reading, limits).map { "case $i $it" } }}"
        }

        /**
         * A phone's readings against the Mac's. The weights of the model are 8-bit numbers and the numbers between the layers are
         * turned into 8-bit numbers on the way; the kernels that a processor picks round that in their own way. On 26 Dec the Mac
         * with XNNPACK gave cases.json exactly, while LiteRT's own kernels on the same Mac, and an Android emulator (546 of 550
         * nodes on XNNPACK), differed in 5 to 9 of 50 cases. That is rounding, not a fault of the pack or of the app. So a phone
         * passes with the same labels and spans in nine of ten cases and, in those, no confidence more than 0.15 away.
         * Pieces, offsets and cuts depend on no processor and stay exact (`checkPieces`).
         */
        internal fun checkOnPhone(cases: List<Case>, got: List<ModelReading>, limits: PackFile.Limits) {
            val far = cases.zip(got).map { (case, reading) -> case.distance(reading) }
            val same = far.count { it != null }
            assertTrue(same * 10 >= cases.size * 9, "the same labels and spans in only $same of ${cases.size} cases")
            assertTrue(far.filterNotNull().all { it <= 0.15f }, "a confidence is ${far.filterNotNull().maxOrNull()} away from the Mac's")
            val other = cases.zip(got).flatMap { (case, reading) -> case.usedOtherwise(reading, limits) }
            assertTrue(other.isEmpty(), "an app would read this in another way: $other")
        }
    }
}
