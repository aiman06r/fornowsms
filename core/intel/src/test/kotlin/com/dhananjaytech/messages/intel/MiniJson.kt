package com.dhananjaytech.messages.intel

/** Just enough JSON for the test files, so the module needs no library. */
internal class MiniJson(private val s: String) {
    private var i = 0

    fun parse(): Any? { skip(); return value() }

    private fun skip() { while (i < s.length && s[i].isWhitespace()) i++ }

    private fun value(): Any? = when (s[i]) {
        '{' -> {
            i++
            val map = LinkedHashMap<String, Any?>()
            skip()
            while (s[i] != '}') {
                val key = string(); skip(); i++; skip()
                map[key] = value(); skip()
                if (s[i] == ',') { i++; skip() }
            }
            i++
            map
        }
        '[' -> {
            i++
            val list = ArrayList<Any?>()
            skip()
            while (s[i] != ']') { list += value(); skip(); if (s[i] == ',') { i++; skip() } }
            i++
            list
        }
        '"' -> string()
        't' -> { i += 4; true }
        'f' -> { i += 5; false }
        'n' -> { i += 4; null }
        else -> { val from = i; while (i < s.length && s[i] in "+-0123456789.eE") i++; s.substring(from, i).let { it.toLongOrNull() ?: it.toDouble() } }
    }

    private fun string(): String {
        val out = StringBuilder()
        i++
        while (s[i] != '"') {
            if (s[i] == '\\') {
                i++
                when (s[i]) {
                    'n' -> out.append('\n'); 't' -> out.append('\t'); 'r' -> out.append('\r'); 'b' -> out.append('\b'); 'f' -> out.append('\u000C')
                    'u' -> { out.append(s.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }
                    else -> out.append(s[i])
                }
            } else out.append(s[i])
            i++
        }
        i++
        return out.toString()
    }
}
