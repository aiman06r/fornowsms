package com.dhananjaytech.messages.ai

import com.dhananjaytech.messages.intel.ModelInput
import com.dhananjaytech.messages.intel.ModelReading
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What happens around the model. The model itself runs in `ModelOnPhoneTest`. */
class ModelTenTest {
    @get:Rule val temp = TemporaryFolder()
    private val folder by lazy { File(temp.root, "model10") }

    private val opened = AtomicInteger()
    private val closed = AtomicInteger()

    /** Says that a message with an even number of pieces is an offer, else a bill. */
    private inner class Fake : Engine {
        private val inUse = AtomicInteger()
        init { opened.incrementAndGet() }
        override fun run(text: Encoded, out: Scores) {
            assertEquals(1, inUse.incrementAndGet(), "two threads in one engine")
            out.kind.fill(0f)
            out.kind[if (text.size % 2 == 0) 7 else 3] = 9f
            out.roles.fill(0f)
            inUse.decrementAndGet()
        }
        override fun close() { closed.incrementAndGet() }
    }

    private fun packed(name: String) = File(System.getProperty("pack"), name).inputStream()
    private fun model(
        asset: (String) -> java.io.InputStream = ::packed, main: Boolean = false, idle: Long = 60_000, engine: (File?, File?) -> Engine = { _, _ -> Fake() },
    ) = ModelTen(folder, asset, engine, { main }, idle)

    @Test
    fun nothingIsOpenedBeforeTheFirstMessage() {
        val model = model()
        assertEquals(0, opened.get())
        assertFalse(folder.exists())
        assertNotNull(model.read("VM-SHOP-P", "Hello"))
        assertNotNull(model.version)
        assertNotNull(model.read("VM-SHOP-P", "Hello again"))
        assertEquals(1, opened.get())
    }

    @Test
    fun theModelIsAFileThatIsWrittenOnce() {
        val seen = ArrayList<File?>()
        repeat(2) { model(engine = { file, _ -> seen += file; Fake() }).read("", "Hello") }
        assertEquals(1, seen.toSet().size)
        assertTrue(File(System.getProperty("pack"), "model.tflite").readBytes().contentEquals(seen[0]!!.readBytes()))
        assertEquals(1, folder.list()!!.size, "no other file stays behind")
    }

    @Test
    fun manyMessagesKeepTheirOrderOnSeveralThreads() {
        val messages = List(500) { ModelInput("VM-SHOP-P", "word ".repeat(it % 40)) }
        val model = model()
        val one = model.readAll(messages)
        assertEquals(1, opened.get())
        assertEquals(one, model.readAll(messages, workers = 4))
        assertTrue(opened.get() in 1..4)
        assertEquals(500, one.filterNotNull().size)
        assertEquals(emptyList(), model.readAll(emptyList(), workers = 4))
    }

    @Test
    fun aNewMessageDoesNotWaitForTheOldOnes() {
        val old = CountDownLatch(1)
        val free = CountDownLatch(1)
        val model = model(engine = { _, _ ->
            val fake = Fake()
            object : Engine by fake {
                override fun run(text: Encoded, out: Scores) {
                    if (Thread.currentThread().name == "old") { old.countDown(); free.await() }
                    fake.run(text, out)
                }
            }
        })
        model.read("", "It is open now")
        val group = thread(name = "old") { model.readAll(List(3) { ModelInput("", "Hello $it") }) }
        assertTrue(old.await(5, TimeUnit.SECONDS))
        val new = CompletableFuture.supplyAsync { model.read("", "Hello") }
        try { assertNotNull(new.get(5, TimeUnit.SECONDS)) } finally { free.countDown() }
        group.join()
        assertEquals(2, opened.get())
    }

    @Test
    fun itClosesAfterAPauseAndOpensAgain() {
        val model = model(idle = 100)
        model.readAll(List(50) { ModelInput("", "Hello $it") }, workers = 3)
        val before = opened.get()
        val until = System.nanoTime() + 5_000_000_000
        while (closed.get() < before && System.nanoTime() < until) Thread.sleep(20)
        assertEquals(before, closed.get())
        assertNotNull(model.read("", "Hello"))
        assertEquals(before + 1, opened.get())
        model.close()
        assertEquals(before + 1, closed.get())
    }

    @Test
    fun theMainThreadNeverRunsIt() {
        val model = model(main = true)
        assertNull(model.read("", "Hello"))
        assertEquals(0, opened.get())
        assertNull(model.problem)
    }

    @Test
    fun aMissingPackIsNoCrash() = refused(model(asset = { throw java.io.FileNotFoundException(it) }))

    @Test
    fun aDamagedModelIsNotOpened() {
        refused(model(asset = { if (it == "model.tflite") ByteArray(5_000).inputStream() else packed(it) }))
        assertEquals(0, opened.get())
    }

    @Test
    fun damagedTablesAreRefused() {
        refused(model(asset = { if (it == "pack.bin") ByteArray(5_000).inputStream() else packed(it) }))
        refused(model(asset = { if (it == "pack.bin") packed(it).readBytes().copyOf(90_000).inputStream() else packed(it) }))
    }

    @Test
    fun aPhoneThatCannotRunItIsNoCrash() = refused(model(engine = { _, _ -> throw UnsatisfiedLinkError("no library") }))

    @Test
    fun anEngineThatStopsIsNotAskedAgain() {
        var runs = 0
        refused(model(engine = { _, _ ->
            object : Engine {
                override fun run(text: Encoded, out: Scores) { if (++runs > 3) error("stopped") }
                override fun close() = Unit
            }
        }))
        assertEquals(4, runs)
    }

    private fun refused(model: ModelTen) {
        assertNull(model.read("VM-BANK-S", "Rs 5 debited"))
        assertNotNull(model.problem)
        assertEquals(listOf<ModelReading?>(null, null), model.readAll(List(2) { ModelInput("", "Hello") }, workers = 2))
    }

    @Test
    fun aFullDiskRunsTheModelFromTheAssets() {
        temp.root.resolve("model10").writeText("a file in the place of the folder: nothing can be written")
        var seen: Pair<File?, File?>? = null
        assertNotNull(model(engine = { file, weights -> seen = file to weights; Fake() }).read("", "Hello"))
        assertEquals(null to null, seen)
    }

    @Test
    fun aWeightCacheThatCannotBeUsedIsThrownAway() {
        val model = model(engine = { _, weights -> if (weights != null) throw IOException("weights") else Fake() })
        assertNotNull(model.read("", "Hello"))
        assertNull(model.problem)
    }

    /** LiteRT can only end the whole app when it goes wrong inside. The count of the tries then stays on the disk. */
    @Test
    fun afterTwoCrashesInARowItIsLeftAlone() {
        folder.mkdirs()
        val tries = File(folder, "tries").apply { writeBytes(ByteArray(1)) }
        val weights = File(folder, "weights").apply { writeText("half") }
        assertNotNull(model(engine = { _, cache -> assertFalse(cache!!.exists()); Fake() }).read("", "Hello"))
        assertFalse(tries.exists())
        assertFalse(weights.exists())
        tries.writeBytes(ByteArray(2))
        opened.set(0)
        refused(model())
        assertEquals(0, opened.get())
    }
}
