import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * The folder of the model pack that goes into the app, or null for an app without a model.
 * - Normally `ml/v10/pack`, as soon as it exists.
 * - `-Pmessages.model=off` leaves the model out.
 * - `-Pmessages.pack=ml/v10/pack-test` takes another folder. The answers of the test pack mean nothing: never for a release.
 */
fun Project.modelPack(): File? {
    if (providers.gradleProperty("messages.model").orNull == "off") return null
    val chosen = providers.gradleProperty("messages.pack").orNull
    val folder = rootProject.file(chosen ?: "ml/v10/pack")
    check(chosen == null || folder.isDirectory) { "-Pmessages.pack: there is no folder $folder" }
    return folder.takeIf { it.isDirectory }
}

/**
 * Makes the app's files from a model pack (`ml/v10/CONTRACT.md`):
 * - `model10/model.tflite` as it is,
 * - `model10/pack.bin`: the piece table, the merge rules and labels.json as numbers, ready for `PackFile.kt` of `:core:ai`,
 * - `model10/licence.txt`: Google's notice, what was changed, and the Gemma terms, for the page "Fonts and licences".
 * A pack that the app could not use stops the build here, not on the phone.
 */
@CacheableTask
abstract class PackTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val pack: DirectoryProperty

    @get:OutputDirectory
    abstract val out: DirectoryProperty

    @TaskAction
    fun write() {
        val from = pack.get().asFile
        val to = out.get().asFile.resolve("model10").apply { deleteRecursively(); mkdirs() }
        from.resolve("model.tflite").copyTo(to.resolve("model.tflite"))
        to.resolve("pack.bin").writeBytes(numbers(from))
        to.resolve("licence.txt").writeText(licence(from))
    }

    /** Everything is a 4-byte number, lowest byte first. The order is the one that `PackFile.read` reads. */
    private fun numbers(from: File): ByteArray {
        val labels = JsonSlurper().parse(from.resolve("labels.json")) as Map<*, *>
        // Version 3 only added limits that may be missing.
        check(labels["contract"] in 2..CONTRACT) { "labels.json: the pack follows contract version ${labels["contract"]}, the app follows $CONTRACT" }
        for ((head, names) in LABELS) check(labels[if (head == "kind") "kinds" else head] == names) { "labels.json: the labels of \"$head\" are not those of contract version $CONTRACT" }
        check(labels["lengths"] == listOf(64, 128, 256) && labels["bos"] == 2 && labels["pad"] == 0) { "labels.json: other lengths or special pieces than contract version $CONTRACT" }
        val pieces = lines(from.resolve("pieces.tsv")).map(::unescaped)
        // Two pieces make one 32-bit key: left * count + right.
        check(pieces.size <= 65_536) { "pieces.tsv: ${pieces.size} pieces, but pack.bin holds at most 65536" }

        val out = Numbers()
        out.add(MAGIC, CONTRACT)
        val model = from.resolve("model.tflite").readBytes()
        out.add(model.size)
        out.bytes(MessageDigest.getInstance("SHA-256").digest(model))
        val version = (labels["version"] as String).toByteArray()
        out.add(version.size)
        out.bytes(version.copyOf((version.size + 3) / 4 * 4))
        val temperature = labels["temperature"] as Map<*, *>
        for (head in LABELS.keys) out.add(number(temperature[head]))
        val trust = labels["trust"] as Map<*, *>
        for ((head, names) in LABELS) for (name in names) {
            val limits = (trust[head] as Map<*, *>)[name] as Map<*, *>
            out.add(number(limits["alone"]), number(limits["over_rules"]))
        }
        for (name in LABELS.getValue("money")) out.add(number(((trust["money"] as Map<*, *>)[name] as Map<*, *>)["veto"]))
        val scam = trust["scam_alone"] ?: 0.97
        val pay = trust["pay_alone"] ?: 0.95
        out.add(number(scam), number(pay), number(trust["unscam"] ?: 2.0), number(trust["pay_bare"] ?: 2.0))
        out.add(number(trust["scam_phone"] ?: scam), number(trust["scam_new"] ?: scam), number(trust["scam_known"] ?: 2.0))
        out.add(number(trust["pay_way"] ?: pay), number(trust["pay_proof"] ?: 2.0), number(trust["pay_doubt"] ?: 0.0))

        out.add(pieces.size)
        val single = HashMap<Int, Int>()
        pieces.forEachIndexed { id, piece -> if (piece.isNotEmpty() && piece.codePointCount(0, piece.length) == 1) single[piece.codePointAt(0)] = id }
        out.table(single)
        for (byte in 0..255) out.add(pieces.indexOf("<0x%02X>".format(byte)).also { check(it >= 0) { "pieces.tsv: no piece for byte $byte" } })

        val merges = lines(from.resolve("merges.tsv")).map { line -> line.split('\t').map(String::toInt) }
        check(merges.all { it.size == 3 && it.all { id -> id in pieces.indices } }) { "merges.tsv: a line without three piece ids" }
        val ranks = HashMap<Int, Int>()
        merges.forEachIndexed { rank, (left, right) -> ranks[left * pieces.size + right] = rank }
        out.table(ranks)
        out.add(merges.size)
        for ((_, _, result) in merges) out.add(result)
        return out.toByteArray()
    }

    private fun number(value: Any?) = checkNotNull(value as? Number) { "labels.json: a temperature or a limit is missing" }.toFloat().toRawBits()

    /** Split on the line feed only: a piece can hold any other line end. */
    private fun lines(file: File): List<String> = file.readText().also { check(it.endsWith("\n")) { "${file.name}: the last line has no end" } }.dropLast(1).split('\n')

    private fun unescaped(line: String): String {
        if ('\\' !in line) return line
        val out = StringBuilder()
        var i = 0
        while (i < line.length) when {
            line[i] != '\\' -> out.append(line[i++])
            line[i + 1] == 'u' -> { out.append(line.substring(i + 2, i + 6).toInt(16).toChar()); i += 6 }
            else -> { out.append(line[i + 1]); i += 2 }
        }
        return out.toString()
    }

    private class Numbers {
        private val out = ByteArrayOutputStream()
        fun add(vararg values: Int) = values.forEach { v -> repeat(4) { out.write(v ushr (8 * it)) } }
        fun bytes(value: ByteArray) = out.write(value)
        fun toByteArray(): ByteArray = out.toByteArray()

        /**
         * A finished hash table: its size (a power of two, at most 5/8 full), all keys, all values. A free place has the
         * value -1. `Table` in `Pieces.kt` finds a key with the same first place and the same step.
         */
        fun table(entries: Map<Int, Int>) {
            var size = 16
            while (entries.size * 8L > size * 5L) size *= 2
            val keys = IntArray(size)
            val values = IntArray(size) { -1 }
            for ((key, value) in entries.toSortedMap()) {
                var at = (key * -1640531527) ushr (32 - size.countTrailingZeroBits())
                while (values[at] >= 0) at = (at + 1) and (size - 1)
                keys[at] = key
                values[at] = value
            }
            add(size)
            add(*keys)
            add(*values)
        }
    }

    private fun licence(from: File): String {
        val page = from.resolve("Gemma-Terms.html").readText()
        // The page of gemma.ai: only the terms themselves, without the menus around them.
        val terms = page.substringAfter("<article", "").substringAfter('>').substringBefore("</article>")
        check("Section 4" in terms) { "Gemma-Terms.html: the terms were not found in the page" }
        val text = terms
            .replace(Regex("""(?s)<div class="page-context".*?</div>|<a class="headerlink".*?</a>"""), "")
            .replace(Regex("""\s*\n\s*"""), " ")
            .replace(Regex("""</?(p|h[1-6]|ul|ol)\b[^>]*>"""), "\n\n").replace(Regex("""<li\b[^>]*>"""), "\n• ")
            .replace(Regex("""<[^>]+>"""), "")
            .replace(Regex("""&#(x?)([0-9a-fA-F]+);""")) { String(Character.toChars(it.groupValues[2].toInt(if (it.groupValues[1].isEmpty()) 10 else 16))) }
            .replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replace("&para;", "").replace("&amp;", "&")
            .replace(Regex("""[ \t]+"""), " ").replace(Regex(""" ?\n ?"""), "\n").replace(Regex("""\n{3,}"""), "\n\n").trim()
        val notes = listOf("Notice", "Modifications.txt").map { from.resolve(it).readText().trim() }
        return (notes + text).joinToString("\n\n") + "\n"
    }

    private companion object {
        const val MAGIC = 0x30314d53 // "SM10"
        const val CONTRACT = 3
        /** The order is part of the contract, and `ModelReader.kt` has the same one. */
        val LABELS = linkedMapOf(
            "kind" to "PERSONAL TRANSACTION OTP BILL TRAVEL ORDER APPOINTMENT OFFER SERVICE SPAM SCAM".split(' '),
            "money" to "done failed pending request upcoming due balance offer none".split(' '),
            "direction" to "in out -".split(' '),
            "roles" to ("amount balance limit min_due fee other_amount account party ref code date time other_date from to place number pnr seat " +
                "tracking coupon phone link person").split(' '),
        )
    }
}

/** The test cases of a pack, for the tests on the computer and on a phone. They never go into the app. */
@CacheableTask
abstract class CasesTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val from: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val out: DirectoryProperty

    @TaskAction
    fun write() = from.forEach { it.copyTo(out.file(it.name).get().asFile, overwrite = true) }
}
