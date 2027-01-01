package com.dhananjaytech.messages.ai

import android.content.Context
import android.os.Looper
import android.util.Log
import com.dhananjaytech.messages.intel.ModelInput
import com.dhananjaytech.messages.intel.ModelReader
import com.dhananjaytech.messages.intel.ModelReading
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** The model with its own memory for one message at a time. Only one thread uses it at a time. */
internal interface Engine : AutoCloseable {
    /** Reads the first `text.length` ids of [text] and writes the model's numbers into [out]. */
    fun run(text: Encoded, out: Scores)
}

/**
 * Model 10 of the app's assets as a [ModelReader].
 *
 * - **It can never stop the app.** When the model is missing or damaged, or the phone cannot run it, every answer is
 *   null and the rules decide alone. When LiteRT ends the whole app while the model opens, the model is tried one more
 *   time and then left alone until the next version of the app.
 * - **Nothing happens before the first question**, and never on the main thread: there the answer is null.
 * - **Small in memory.** The model lies as a file in the app's code cache, so it is mapped and not copied into memory,
 *   beside the weight cache of XNNPACK, which holds the weights once for all three lengths and all threads. Android
 *   empties this folder at each update of the app or of Android: an old weight cache can never meet a new model.
 *   Without room for the file the model runs from memory.
 * - After [IDLE] without a question everything is closed.
 *
 * No message leaves this class. The log gets only the reason of a failure.
 */
class ModelTen internal constructor(
    private val folder: File,
    private val asset: (String) -> InputStream,
    /** Opens the model of a file with its weight cache; with null for the file, the one in the assets. */
    private val engine: (model: File?, weights: File?) -> Engine,
    private val onMainThread: () -> Boolean,
    private val idle: Long = IDLE,
) : ModelReader, AutoCloseable {

    constructor(context: Context) : this(
        folder = File(context.codeCacheDir, "model10"),
        asset = { context.assets.open("$ASSETS/$it") },
        engine = { model, weights -> LiteRt(context.assets, "$ASSETS/$MODEL", model, weights) },
        onMainThread = { Looper.myLooper() == Looper.getMainLooper() },
    )

    /** Why the model does not run, for Health and Developer Options. Null = it runs, or nobody asked yet. */
    @Volatile var problem: String? = null
        private set

    /** The version of the pack ("v10-…"), from its first bytes: the model stays closed. Null = no pack that this app can read. */
    override val version: String? by lazy { runCatching { asset("pack.bin").use(PackFile::version) }.getOrNull() }

    private class Reader(val engine: Engine) {
        val text = Encoded()
        val scores = Scores()
    }

    // All under `lock`.
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") private val lock = Object()
    private var pack: PackFile? = null
    private val free = ArrayDeque<Reader>()
    private var open = 0
    /** Counts the closings, so that a reader that was out at that time is closed when it comes back. */
    private var round = 0
    private var lastUse = 0L
    private var closer: Job? = null

    /** Never waits for a [readAll] of old messages on other threads: it gets an engine of its own then. */
    override fun read(sender: String, body: String): ModelReading? = lend(MOST) { pack, reader -> pack.read(reader, sender, body) }

    override fun readAll(messages: List<ModelInput>, workers: Int): List<ModelReading?> {
        val answers = arrayOfNulls<ModelReading>(messages.size)
        val next = AtomicInteger()
        val threads = workers.coerceIn(1, maxOf(1, messages.size))
        val work = {
            lend(threads) { pack, reader ->
                while (true) {
                    val i = next.getAndIncrement()
                    if (i >= messages.size) break
                    answers[i] = pack.read(reader, messages[i].sender, messages[i].body)
                }
            }
        }
        // A new thread has the priority of the one that starts it.
        val helpers = List(threads - 1) { thread(name = "model10-$it", isDaemon = true) { work() } }
        work()
        helpers.forEach { it.join() }
        return answers.asList()
    }

    /** Gives all memory back. The next question opens the model again. Can wait for an opening: not on the main thread. */
    override fun close() = synchronized(lock) {
        round++
        free.forEach { it.engine.close() }
        open -= free.size
        free.clear()
        pack = null
    }

    private fun PackFile.read(reader: Reader, sender: String, body: String): ModelReading {
        pieces.encode(sender, body, reader.text)
        reader.engine.run(reader.text, reader.scores)
        return Reading.of(body, reader.text, reader.scores, limits)
    }

    /** Lends a reader to [use]; at most [most] are open, so a caller may have to wait for one. */
    private fun <T> lend(most: Int, use: (PackFile, Reader) -> T): T? {
        if (problem != null || onMainThread()) return null
        return try {
            val (pack, reader, lentIn) = borrow(most) ?: return null
            var whole = false
            try {
                use(pack, reader).also { whole = true }
            } finally {
                giveBack(reader, whole, lentIn)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (error: Throwable) {
            fail("The model stopped", error)
            null
        }
    }

    private fun borrow(most: Int): Triple<PackFile, Reader, Int>? = synchronized(lock) {
        while (free.isEmpty() && open >= most) lock.wait()
        if (problem != null) return null
        val ready = pack ?: try { load() } catch (error: Throwable) { // Also a missing native library on an unusual phone.
            fail("The model cannot run on this phone", error)
            return null
        }
        val reader = free.removeLastOrNull() ?: Reader(openEngine()).also { open++ }
        lastUse = millis()
        Triple(ready, reader, round)
    }

    private fun giveBack(reader: Reader, whole: Boolean, lentIn: Int) = synchronized(lock) {
        if (whole && lentIn == round) free.addLast(reader) else { open--; runCatching { reader.engine.close() } }
        lastUse = millis()
        if (closer == null) closer = scope.launch { closeWhenIdle() }
        lock.notifyAll()
    }

    private suspend fun closeWhenIdle() {
        while (true) {
            val left = synchronized(lock) {
                val left = if (free.size < open) idle else lastUse + idle - millis()
                if (left <= 0) { close(); closer = null; return }
                left
            }
            delay(left)
        }
    }

    // ---- Opening

    private var model: File? = null
    private var weights: File? = null

    /** The tables, and the model as a file. The first opening after an update also makes the weight cache. */
    private fun load(): PackFile {
        val pack = PackFile.read(ByteBuffer.wrap(asset("pack.bin").use { it.readBytes() }))
        val tries = File(folder, "tries")
        val before = tries.length()
        // Twice the app ended here: LiteRT and this phone do not go together.
        check(before < 2) { "opening it ended the app" }
        // Without room there is no count, no file or no weight cache; the model still runs.
        runCatching { folder.mkdirs(); tries.appendBytes(byteArrayOf(1)) }
        model = try { place(pack) } catch (_: IOException) { null }
        weights = model?.let { File(folder, "weights") }
        if (before > 0) weights?.delete()
        val fresh = weights?.exists() == false
        val first = Reader(try { openEngine() } catch (error: Exception) {
            weights?.delete() ?: throw error
            weights = null
            openEngine()
        })
        // A new weight cache is complete when each length ran once. Only then may a second thread use it.
        try {
            if (fresh) for (body in listOf("", "a ".repeat(100), "a ".repeat(200))) pack.read(first, "", body)
        } catch (error: Throwable) {
            first.engine.close()
            throw error
        }
        tries.delete()
        free.addLast(first)
        open++
        this.pack = pack
        return pack
    }

    private fun openEngine() = engine(model, weights)

    /** The model of the assets as a file. It is compared with its checksum while it is written, and gets its name last. */
    private fun place(pack: PackFile): File {
        val sum = pack.modelSha256.joinToString("") { "%02x".format(it) }
        val file = File(folder, "${sum.take(16)}.tflite")
        if (file.length() == pack.modelBytes.toLong()) return file
        folder.listFiles()?.forEach { if (it.name != "tries") it.delete() }
        val part = File(folder, "part")
        val digest = MessageDigest.getInstance("SHA-256")
        asset(MODEL).use { from ->
            part.outputStream().use { to ->
                val block = ByteArray(1 shl 16)
                while (true) {
                    val size = from.read(block)
                    if (size < 0) break
                    digest.update(block, 0, size)
                    to.write(block, 0, size)
                }
                to.fd.sync()
            }
        }
        check(digest.digest().contentEquals(pack.modelSha256)) { "the model file is damaged" }
        if (!part.renameTo(file)) throw IOException("rename")
        return file
    }

    private fun fail(reason: String, error: Throwable) {
        // LiteRT's own words name files and tensors, never a message.
        problem = "$reason: ${(error as? IllegalStateException)?.message ?: error.javaClass.simpleName}"
        close()
        synchronized(lock) { lock.notifyAll() }
        runCatching { Log.w("ModelTen", "$problem. Messages are read with the rules only.") }
    }

    private companion object {
        const val ASSETS = "model10"
        const val MODEL = "model.tflite"
        const val IDLE = 60_000L
        val MOST = Runtime.getRuntime().availableProcessors() + 1
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        fun millis() = System.nanoTime() / 1_000_000
    }
}
