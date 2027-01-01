package com.dhananjaytech.messages.inbox.select

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Which chats, or which messages, are picked. A drag over the circles adds or removes a range and can shrink again before the finger lifts. */
@Stable
internal class Selection<T> {
    var on by mutableStateOf(false)
        private set
    var ids by mutableStateOf<Set<T>>(emptySet())
        private set
    private var before: Set<T> = emptySet()
    private var adds = true

    fun start(id: T? = null) {
        on = true
        ids = if (id == null) emptySet() else setOf(id)
    }

    fun stop() {
        on = false
        ids = emptySet()
    }

    fun toggle(id: T) { ids = if (id in ids) ids - id else ids + id }

    /** Picks the whole set, or drops it when all of it is picked already. */
    fun toggle(set: Set<T>) { ids = if (covers(set)) ids - set else ids + set }

    fun covers(set: Set<T>): Boolean = set.isNotEmpty() && ids.containsAll(set)

    fun set(all: Set<T>) { ids = all }

    /** Drops what is gone, for example after an archive from a notification. */
    fun keep(existing: Set<T>) { if (!existing.containsAll(ids)) ids = ids intersect existing }

    fun dragFrom(id: T) {
        before = ids
        adds = id !in ids
        dragOver(setOf(id))
    }

    fun dragOver(range: Set<T>) {
        val next = if (adds) before + range else before - range
        if (next != ids) ids = next
    }

    val size by derivedStateOf { ids.size }
}
