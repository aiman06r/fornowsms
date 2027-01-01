package com.dhananjaytech.messages.model

/**
 * The text with the user's signature under it, as [ComposerRepository] sends and counts it. Only the side that sends adds
 * it; a screen gives and gets the text without it. A picture without words gets none.
 */
fun String.signed(signature: String): String = if (isBlank()) this else this + ending(signature)

/** The text as the user wrote it. */
fun String.unsigned(signature: String): String = removeSuffix(ending(signature))

private fun ending(signature: String) = if (signature.isBlank()) "" else "\n" + signature.trim()
