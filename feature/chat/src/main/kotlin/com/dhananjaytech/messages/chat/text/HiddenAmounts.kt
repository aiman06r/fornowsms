package com.dhananjaytech.messages.chat.text

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.model.withoutAmounts

/** This text with [cover] in place of every amount. An address stays whole, so a link still opens the right page. */
internal fun String.withCoveredAmounts(cover: String, detail: Detail?): String = withoutAmounts(cover, detail) { findLinks(this).map { it.range } }

/** The number a biller asks for. Only a whole number that stands there once: "XXXX3310" or two numbers are not sure enough. */
internal fun consumerNumber(body: String): String? =
    Regex("""(?<![a-z])(?:consumer|customer)\s*(?:no|num|number|id|a/c(?:\s*no)?)\b\s*[.:#-]*\s*(?:is\s+)?([0-9][0-9-]{5,15}[0-9])(?![\w*])""", RegexOption.IGNORE_CASE)
        .findAll(body).map { it.groupValues[1] }.distinct().singleOrNull()
