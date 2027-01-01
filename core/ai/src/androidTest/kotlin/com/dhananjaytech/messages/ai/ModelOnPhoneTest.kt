package com.dhananjaytech.messages.ai

import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dhananjaytech.messages.intel.ModelDirection
import com.dhananjaytech.messages.intel.ModelInput
import com.dhananjaytech.messages.intel.ModelReading
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The whole way on a phone or emulator: assets, LiteRT, tokenizer, decoder. It passes when the cases of the pack give
 * the answers of the Mac as near as `Case.checkOnPhone` asks. The log (tag `model10`) has the times and the memory.
 */
@RunWith(AndroidJUnit4::class)
class ModelOnPhoneTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val cases = Case.all(InstrumentationRegistry.getInstrumentation().context.assets.open("cases.json").bufferedReader().readText())

    private fun limits() = PackFile.read(java.nio.ByteBuffer.wrap(app.assets.open("model10/pack.bin").readBytes())).limits

    private fun <T> timed(what: String, work: () -> T): T {
        val start = System.nanoTime()
        return work().also { Log.i("model10", "$what: ${(System.nanoTime() - start) / 1_000} µs; ${Debug.getPss() / 1024} MB") }
    }

    @Test
    fun everyCaseGivesTheAnswersOfTheMac() {
        File(app.codeCacheDir, "model10").deleteRecursively()
        Log.i("model10", "before: ${Debug.getPss() / 1024} MB")
        val first = ModelTen(app).use { model ->
            timed("first message after an update") { model.read("", "Hello") }
            assertNull(model.problem)
            val readings = cases.map { assertNotNull(model.read(it.sender, it.body)) }
            Log.i("model10", Case.onPhone(cases, readings, limits()))
            val files = File(app.codeCacheDir, "model10").listFiles()!!.associate { it.name to it.length() }
            Log.i("model10", "pack ${model.version}, files $files")
            assertTrue(files.getValue("weights") > 0, "the weight cache was not written")
            readings
        }
        ModelTen(app).use { model ->
            timed("first message after a pause") { model.read("", "Hello") }
            val short = cases.filter { it.body.length in 40..160 }.map { ModelInput(it.sender, it.body) }
            val many = List(400) { short[it % short.size] }
            timed("400 messages, one thread") { model.readAll(many) }
            timed("400 messages, four threads") { model.readAll(many, workers = 4) }
            // The second time, with the weight file of the first: the same answers on the same phone.
            assertEquals(first, cases.map { assertNotNull(model.read(it.sender, it.body)) })
        }
        // Last, so that the times above are in the log also when the phone is too far from the Mac.
        Case.checkOnPhone(cases, first, limits())
    }

    /**
     * For measuring a model: reads the messages of `files/input.jsonl` of this test app (one `{"id", "sender", "body"}` a line)
     * on four threads and writes one line each to `files/model-readings.jsonl`, in the same order and without any text:
     * the raw numbers of the three heads, the chosen labels with their confidence, and every span the decoder finds. No limit
     * of the pack takes anything away (`Reading.of` only marks). Without the input file it does nothing.
     */
    @Test
    fun readsTheFileOfMessages() {
        val from = File(app.filesDir, "input.jsonl")
        if (!from.isFile) return
        val lines = from.readLines().filter(String::isNotBlank).map { Json.parseToJsonElement(it).jsonObject }
        val pack = PackFile.read(java.nio.ByteBuffer.wrap(app.assets.open("model10/pack.bin").readBytes()))
        val answers = arrayOfNulls<String>(lines.size)
        val next = AtomicInteger()
        timed("${lines.size} messages of the file, four threads") {
            List(4) {
                thread(name = "file-$it") {
                    LiteRt(app.assets, "model10/model.tflite", null, null).use { engine ->
                        val text = Encoded()
                        val scores = Scores()
                        while (true) {
                            val i = next.getAndIncrement()
                            if (i >= lines.size) break
                            answers[i] = runCatching {
                                val body = lines[i].getValue("body").jsonPrimitive.content
                                pack.pieces.encode(lines[i].getValue("sender").jsonPrimitive.content, body, text)
                                engine.run(text, scores)
                                written(lines[i].getValue("id"), Reading.of(body, text, scores, pack.limits), scores)
                            }.getOrElse { error -> buildJsonObject { put("id", lines[i].getValue("id")); put("error", error.javaClass.simpleName) }.toString() }
                        }
                    }
                }
            }.forEach { it.join() }
        }
        File(app.filesDir, "model-readings.jsonl").bufferedWriter().use { out ->
            lines.forEachIndexed { i, line -> out.write(answers[i] ?: buildJsonObject { put("id", line.getValue("id")); put("error", "not read") }.toString()); out.newLine() }
        }
        Log.i("model10", "pack ${ModelTen(app).use { it.version }}: ${answers.count { it != null && "\"error\"" !in it }} readings of ${lines.size} messages of the file")
    }

    private fun written(id: JsonElement, reading: ModelReading, scores: Scores) = buildJsonObject {
        put("id", id)
        put("kind", reading.kind.value.name); put("kind_conf", reading.kind.confidence)
        put("money", reading.money.value.name.lowercase()); put("money_conf", reading.money.confidence)
        put("direction", if (reading.direction.value == ModelDirection.NONE) "-" else reading.direction.value.name.lowercase())
        put("direction_conf", reading.direction.confidence)
        put("cut", reading.cut)
        putJsonArray("kind_logits") { scores.kind.forEach { add(it) } }
        putJsonArray("money_logits") { scores.money.forEach { add(it) } }
        putJsonArray("direction_logits") { scores.direction.forEach { add(it) } }
        putJsonArray("spans") {
            for (value in reading.values) addJsonObject { put("role", value.role.name.lowercase()); put("start", value.start); put("end", value.end); put("conf", value.confidence) }
        }
    }.toString()

    /** Without room for the file the model runs from the assets. */
    @Test
    fun itRunsWithoutAFile() {
        LiteRt(app.assets, "model10/model.tflite", null, null).use { engine ->
            val pack = PackFile.read(java.nio.ByteBuffer.wrap(app.assets.open("model10/pack.bin").readBytes()))
            val text = Encoded()
            val scores = Scores()
            Case.checkOnPhone(cases.take(5), cases.take(5).map { case ->
                pack.pieces.encode(case.sender, case.body, text)
                engine.run(text, scores)
                Reading.of(case.body, text, scores, pack.limits)
            }, pack.limits)
        }
    }
}
