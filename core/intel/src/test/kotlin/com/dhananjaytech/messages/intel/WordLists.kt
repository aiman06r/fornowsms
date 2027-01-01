package com.dhananjaytech.messages.intel

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

/**
 * Turns the word lists and the weights in src/main/lists into src/main/resources/sms-intel/words.bin, which the app
 * reads. Run it after each change to a list, to brands.txt, to merchants.txt or to the weights: docs/build/INTEL.md has
 * the command. EngineTest fails when the file is not up to date.
 */
internal object WordLists {
    private class Node(val letter: Char) {
        val children = java.util.TreeMap<Char, Node>()
        val outs = ArrayList<Out>(1)
    }
    private class Out(val tag: Tag, val value: Int, val mode: Int)

    @JvmStatic fun main(args: Array<String>) {
        val file = File(args[1])
        file.writeBytes(pack(File(args[0])))
        println("${file.name}: ${file.length() / 1024} KB")
    }

    fun pack(lists: File): ByteArray {
        val root = Node(' ')
        fun add(phrase: String, tag: Tag, value: Int = 0) {
            val trimmed = phrase.trim()
            val mode = if (trimmed.endsWith("*")) 1 else if (trimmed.endsWith("!") && isIndic(trimmed[0])) 2 else 0
            val word = Folded.plain(if (mode == 0) trimmed else trimmed.dropLast(1)).trim()
            if (word.isEmpty()) return
            var node = root
            for (c in word) node = node.children.getOrPut(c) { Node(c) }
            if (node.outs.none { it.tag == tag }) node.outs += Out(tag, value, mode)
        }
        for (name in listOf("signals.txt", "meaning.txt")) sections(File(lists, name)) { tag, line -> line.split('|').forEach { add(it, tag) } }
        sections(File(lists, "calendar.txt")) { tag, line ->
            val (value, words) = line.split('|', limit = 2)
            words.split(',').forEach { add(it, tag, value.trim().toInt()) }
        }
        IntelData.default.phrases(::add)

        // Level by level, so that the children of a node stand next to each other.
        val nodes = arrayListOf(root)
        var at = 0
        while (at < nodes.size) nodes += nodes[at++].children.values
        val outs = nodes.flatMap { it.outs }
        check(Tag.entries.size < 256 && nodes.drop(1).all { it.children.size < 256 }) { "Too much for one byte" }
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        out.writeInt(nodes.size)
        out.writeInt(outs.size)
        nodes.forEach { out.writeChar(it.letter.code) }
        out.writeInt(root.children.size)
        nodes.forEach { out.writeByte(it.children.size) }
        out.writeInt(root.outs.size)
        nodes.forEach { out.writeByte(it.outs.size) }
        outs.forEach { out.writeByte(it.tag.ordinal) }
        outs.forEach { out.writeByte(it.mode) }
        outs.forEach { out.writeShort(it.value) }
        weights(File(lists, "weights.txt").readLines()).forEach { row -> row.forEach(out::writeFloat) }
        return bytes.toByteArray()
    }

    fun weights(lines: List<String>): Array<FloatArray> {
        val out = Array(KindJudge.SIZE) { FloatArray(KindJudge.KINDS.size) }
        val byName = (0 until KindJudge.SIZE).associateBy(KindJudge::name)
        for (line in lines) {
            if (line.isBlank() || line.startsWith("#")) continue
            val cells = line.split(' ')
            // A sign that no longer exists is skipped, so the lists can change before the weights are fitted again.
            val row = out[byName[cells[0]] ?: continue]
            for (cell in cells.drop(1)) row[KindJudge.KINDS.indexOf(MessageKind.valueOf(cell.substringBefore(':')))] = cell.substringAfter(':').toFloat()
        }
        return out
    }

    private fun sections(file: File, line: (tag: Tag, text: String) -> Unit) {
        var tag: Tag? = null
        file.forEachLine {
            when {
                it.isBlank() || it.startsWith("#") -> Unit
                it.startsWith("[") -> tag = requireNotNull(Tag.of(it.trim().removeSurrounding("[", "]"))) { "Unknown list $it in ${file.name}" }
                else -> line(tag!!, it)
            }
        }
    }
}
