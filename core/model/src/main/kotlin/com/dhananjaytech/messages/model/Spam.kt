package com.dhananjaytech.messages.model

import kotlinx.serialization.Serializable

@Serializable
enum class BlockKind { NUMBER, SENDER_ID, WORD, PATTERN }

/** [allow] = true puts it on the allow list, which always wins over a block. */
@Serializable
data class BlockRule(val id: String, val kind: BlockKind, val value: String, val allow: Boolean = false)
