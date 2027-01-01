package com.dhananjaytech.messages.intel

import com.dhananjaytech.messages.intel.Detail.Event.Type

/** Says what a booking is: the kind with the most words in the message, and the sender's trade counts as two words. */
internal object EventType {
    private class Row(val type: Type, val words: Tag, vararg val sectors: String)

    /** With the same number of words the first one wins: an interview at a hospital is a meeting, a blood sample taken at home is no repair. */
    private val rows = listOf(
        Row(Type.MEETING, Tag.TYPE_MEETING), Row(Type.DOCTOR, Tag.TYPE_DOCTOR, "health"), Row(Type.TABLE, Tag.TYPE_TABLE, "food"), Row(Type.FILM, Tag.TYPE_FILM, "film"),
        Row(Type.SHOW, Tag.TYPE_SHOW), Row(Type.SERVICE, Tag.TYPE_SERVICE, "service", "auto"),
    )

    /** [film]: seats or a screen, which only a film has when no word says something else. */
    fun of(m: Message, film: Boolean): Type {
        var best = if (film) Type.FILM else Type.OTHER
        var most = 0
        for (row in rows) {
            val score = m.count(row.words) + if (m.sender.sectorIs(*row.sectors)) 2 else 0
            if (score > most) { best = row.type; most = score }
        }
        return best
    }
}
