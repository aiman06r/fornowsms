package com.dhananjaytech.messages.data.repo

import com.dhananjaytech.messages.data.MmsDownloads
import com.dhananjaytech.messages.data.db.MessageRow
import com.dhananjaytech.messages.data.db.Source
import com.dhananjaytech.messages.data.index.Indexer
import com.dhananjaytech.messages.model.MmsWaiting

/** Picture messages that are still at the network. Telephony fetches them; this keeps the lists up to date. */
class Downloads(private val indexer: Indexer, private val port: MmsDownloads) {
    private val messages = indexer.db.messages()

    /** By Android's MMS id. */
    @Volatile var now: Map<Long, MmsWaiting> = emptyMap()
        private set

    /** Runs as long as the app. */
    suspend fun follow() = port.waiting.collect { next ->
        val before = now
        now = next
        val changed = (before.keys + next.keys).filter { before[it] != next[it] }
        if (changed.isNotEmpty()) indexer.change { changed.chunked(500).forEach { messages.setRefused(it, false) } }
    }

    suspend fun start(row: MessageRow) {
        if (row.source != Source.MMS || row.waiting == null || now[row.providerId]?.downloading == true) return
        if (!port.download(row.providerId)) indexer.change { messages.setRefused(listOf(row.providerId), true) }
    }
}
