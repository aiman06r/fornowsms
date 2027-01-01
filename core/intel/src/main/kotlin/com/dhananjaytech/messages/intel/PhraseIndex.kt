package com.dhananjaytech.messages.intel

import java.nio.ByteBuffer

internal class Hit(val tag: Tag, val start: Int, val end: Int, val value: Int)

/**
 * Finds all phrases of all lists in a text. The phrases form one tree of letters: the children of a node stand next to
 * each other, sorted by letter. The tree comes ready made from words.bin (WordLists in the tests writes it), because
 * building it from the text lists would make the first message after a cold start wait.
 */
internal class PhraseIndex(file: ByteBuffer) {
    private val letter: CharArray
    /** The children of node n are the nodes from from(n) up to from(n + 1); its phrases are found the same way in [phrases]. */
    private val children: IntArray
    private val phrases: IntArray
    private val outTag: ByteArray
    private val outMode: ByteArray
    private val outValue: ShortArray
    private val tags = Tag.entries.toTypedArray()
    /** The first letter of a phrase, for the letters up to the Indian scripts: 0 when no phrase begins with it. */
    private val first = IntArray(FAST)
    /** The same for the first two letters of a phrase from a to z. */
    private val firstTwo = IntArray(26 * 26)

    init {
        val nodes = file.getInt()
        val outs = file.getInt()
        letter = CharArray(nodes)
        file.asCharBuffer().get(letter)
        file.position(file.position() + nodes * 2)
        children = IntArray(nodes + 1)
        phrases = IntArray(nodes + 1)
        // The file holds how many each node has; what is needed is where they begin. The first node has more than a byte can hold.
        var child = 1
        var phrase = 0
        val ofRoot = file.getInt()
        val childCounts = ByteArray(nodes).also(file::get)
        val saidByRoot = file.getInt()
        val phraseCounts = ByteArray(nodes).also(file::get)
        for (n in 0 until nodes) {
            val said = if (n == 0) saidByRoot else phraseCounts[n].toInt() and 0xFF
            children[n] = if (said == 0) child else child or SPEAKS
            phrases[n] = phrase
            child += if (n == 0) ofRoot else childCounts[n].toInt() and 0xFF
            phrase += said
        }
        children[nodes] = child
        phrases[nodes] = phrase
        outTag = ByteArray(outs).also(file::get)
        outMode = ByteArray(outs).also(file::get)
        outValue = ShortArray(outs)
        file.asShortBuffer().get(outValue)
        file.position(file.position() + outs * 2)
        for (n in from(0) until from(1)) {
            if (letter[n].code < FAST) first[letter[n].code] = n
            if (letter[n] in 'a'..'z') for (k in from(n) until from(n + 1)) if (letter[k] in 'a'..'z') firstTwo[(letter[n] - 'a') * 26 + (letter[k] - 'a')] = k
        }
    }

    private fun from(node: Int) = children[node] and SPEAKS.inv()

    private fun child(node: Int, c: Char): Int {
        if (node == 0 && c.code < FAST) return first[c.code]
        var from = from(node)
        var to = from(node + 1) - 1
        while (from <= to) {
            val mid = (from + to) ushr 1
            val at = letter[mid]
            if (at == c) return mid
            if (at < c) from = mid + 1 else to = mid - 1
        }
        return 0
    }

    fun find(low: String): Hits {
        val hits = Hits()
        val text = low.toCharArray()
        // A phrase can go on in the next line.
        for (i in text.indices) if (text[i] == '\n') text[i] = ' '
        var before = ' '
        for (start in text.indices) {
            val c = text[start]
            val last = before
            before = c
            val latin = c in 'a'..'z'
            // Inside a word.
            if (latin && last in 'a'..'z') continue
            var node = child(0, c)
            if (node == 0 || c.isSpacedLetter() && last.isSpacedLetter() && isIndic(c) == isIndic(last)) continue
            var end = start + 1
            while (true) {
                if (children[node] < 0) for (p in phrases[node] until phrases[node + 1]) {
                    if (ends(text, end, outMode[p].toInt())) hits.add(Hit(tags[outTag[p].toInt() and 0xFF], start, end, outValue[p].toInt()))
                }
                if (end == text.size) break
                val next = text[end]
                node = if (latin && end == start + 1 && next in 'a'..'z') firstTwo[(c - 'a') * 26 + (next - 'a')] else child(node, next)
                if (node == 0) break
                end++
            }
        }
        return hits
    }

    private companion object {
        const val FAST = 0x0D80
        /** On the place of the children: the node is the end of a phrase. */
        const val SPEAKS = 1 shl 31
    }

    /** [mode] 0: normal, 1: more letters may follow ("deliver*"), 2: the whole word also in Indian scripts ("से!"). */
    private fun ends(s: CharArray, end: Int, mode: Int): Boolean {
        if (end == s.size || mode == 1) return true
        val after = s[end]
        if (!after.isSpacedLetter()) return true
        if (mode == 2) return false
        val last = s[end - 1]
        return !last.isSpacedLetter() || isIndic(last) || isIndic(after)
    }
}

/** Indian scripts, Devanagari to Malayalam. */
internal fun isIndic(c: Char) = c in '\u0900'..'\u0D7F'

/** A character that belongs to a word in a script that puts spaces between words. */
internal fun Char.isSpacedLetter() =
    this in 'a'..'z' || this in 'A'..'Z' || (isIndic(this) && this != '\u0964' && this != '\u0965') || (this > '\u00BF' && this < '\u0900' && isLetter())

/** The phrases found in one message, by list, in reading order. */
internal class Hits {
    private val byTag = arrayOfNulls<ArrayList<Hit>>(Tag.entries.size)

    /** Hits come in the order of their first letter, then of their length. "avl bal" and "bal": only the longest one stays. */
    fun add(hit: Hit) {
        val list = byTag[hit.tag.ordinal] ?: ArrayList<Hit>(4).also { byTag[hit.tag.ordinal] = it }
        while (list.isNotEmpty() && list.last().start >= hit.start && list.last().end <= hit.end) list.removeAt(list.size - 1)
        if (list.isEmpty() || list.last().end < hit.end) list.add(hit)
    }

    fun all(tag: Tag): List<Hit> = byTag[tag.ordinal] ?: emptyList()
    fun has(tag: Tag): Boolean = byTag[tag.ordinal] != null
    fun has(vararg tags: Tag): Boolean = tags.any { byTag[it.ordinal] != null }
    fun count(tag: Tag): Int = byTag[tag.ordinal]?.size ?: 0
    fun first(tag: Tag): Hit? = byTag[tag.ordinal]?.first()
}
