package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.RefRow
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.model.MessageId

/** A place where a message is stored. [source] is one of [Source]. */
data class Ref(val source: Int, val id: Long)

/**
 * "sms:12", "mms:7" or "out:3". A message written in this app keeps its "out" id after it was sent, so a screen that
 * watches it from HELD to DELIVERED never loses it. Both ids of such a message are understood.
 */
object MessageIds {
    fun of(ref: Ref) = MessageId(PREFIX[ref.source] + ref.id)
    fun of(source: Int, providerId: Long, outbox: Long?) = if (outbox != null) of(Ref(Source.OUTBOX, outbox)) else of(Ref(source, providerId))
    fun of(row: RefRow) = of(row.source, row.providerId, row.outbox)
    fun of(row: MessageRow) = of(row.source, row.providerId, row.outbox)

    fun parse(id: MessageId): Ref? {
        val source = PREFIX.indexOfFirst { id.value.startsWith(it) }
        if (source < 0) return null
        return id.value.substring(PREFIX[source].length).toLongOrNull()?.let { Ref(source, it) }
    }

    private val PREFIX = arrayOf("sms:", "mms:", "out:")
}
