package com.dhananjaytech.messages.chat.text

import android.util.Patterns
import java.net.IDN
import java.net.URI

internal enum class LinkKind { WEB, PHONE, EMAIL }

/** Something in a message that can be tapped. [target] is what opens; [host] is the real site of a web link. */
internal data class TextLink(val range: IntRange, val kind: LinkKind, val target: String, val host: String? = null)

private val lead = Regex("""(?i)\b(?:https?://|www\.)\S+""")
private val bare = Regex("""(?i)(?<![\w@./-])(?:[a-z0-9-]+\.)+(?:com|in|net|org|co|io|gov|app|me|info|ly|gl|link|page|site|xyz|online|shop|example)(?:/\S*)?(?![\w@])""")
private val phone = Regex("""(?<![\w./-])(?:\+91[\s-]?\d{5}[\s-]?\d{5}|0?[6-9]\d{4}[\s-]?\d{5}|1800[\s-]?\d{2,4}[\s-]?\d{3,5})(?![\w-])""")
private const val trailing = ".,;:!?)]}'\"”’>"

/** Finds links, phone numbers and email addresses. Works on any text and never throws. */
internal fun findLinks(body: String): List<TextLink> {
    // Even a toll-free number has at least nine digits. Most short replies need no pattern matching.
    val web = '.' in body
    val email = '@' in body
    val numbers = body.length >= 9 && body.count(Char::isDigit) >= 9
    if (!web && !email && !numbers) return emptyList()
    val found = mutableListOf<TextLink>()
    fun add(range: IntRange, kind: LinkKind, target: String, host: String? = null) {
        if (found.none { it.range.first <= range.last && range.first <= it.range.last }) found += TextLink(range, kind, target, host)
    }
    if (web) for (m in lead.findAll(body) + bare.findAll(body)) {
        val text = m.value.trimEnd { it in trailing }
        if (text.length < 4) continue
        val url = if (text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)) text else "https://$text"
        val host = hostOf(url) ?: continue
        add(m.range.first until m.range.first + text.length, LinkKind.WEB, url, host)
    }
    if (email) {
        val mail = Patterns.EMAIL_ADDRESS.matcher(body)
        while (mail.find()) add(mail.start() until mail.end(), LinkKind.EMAIL, "mailto:" + mail.group())
    }
    if (numbers) for (m in phone.findAll(body)) add(m.range, LinkKind.PHONE, "tel:" + m.value.filter { it.isDigit() || it == '+' })
    return found.sortedBy { it.range.first }
}

/**
 * The site a link really opens. A name before `@` is not the site, for a browser a `\` ends the site like a `/`, and letters of another alphabet that look like
 * Latin ones come out as `xn--…`, so a fake name can be seen.
 */
internal fun hostOf(url: String): String? {
    val rest = url.substringAfter("://", "").takeWhile { it !in "/\\?#" }.substringAfterLast('@')
    val host = runCatching { URI(url).host }.getOrNull() ?: rest.substringBefore(':')
    if (!host.contains('.')) return null
    return runCatching { IDN.toASCII(host) }.getOrDefault(host).lowercase()
}
