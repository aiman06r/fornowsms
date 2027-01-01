package com.dhananjaytech.messages.data.index

/**
 * Tells when two payments went to one shop, whichever bank writes: "Corner Store", "CORNER-STORE" and "Corner Store Pvt. Ltd."
 * are the same, "Corner Store Two" is another. Only the way of writing is taken away, never a word of the name.
 */
object ShopName {
    private const val START = "shop:"
    private val FORMS = setOf("pvt", "private", "ltd", "limited", "llp")

    /** The name without capitals, spaces, signs and legal form. Null when nothing is left. */
    fun of(name: String?): String? {
        val words = StringBuilder()
        for (c in name.orEmpty().lowercase()) if (c !in JOINERS) words.append(if (c.isLetterOrDigit() || c.category in MARKS) c else ' ')
        val all = words.split(' ').filter { it.isNotEmpty() }
        return all.dropLastWhile { it in FORMS }.ifEmpty { all }.joinToString("").ifEmpty { null }
    }

    /** The id of the saved correction for this shop. Money that comes from a shop is another matter than money to it. */
    fun id(shop: String, incoming: Boolean) = START + (if (incoming) "in:" else "out:") + shop
    fun isShop(id: String) = id.startsWith(START)
    /** The shop of an [id]. */
    fun ofId(id: String) = id.removePrefix(START).substringAfter(':')

    /** Vowel signs of the Indian languages belong to the word. */
    private val MARKS = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK)
    /** "Domino's" is "Dominos". The other two only shape letters. */
    private const val JOINERS = "'\u2019\u200c\u200d"
}
