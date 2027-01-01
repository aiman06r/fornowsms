package com.dhananjaytech.messages.telephony

import android.telephony.PhoneNumberUtils
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.CountryNeededException

/** With its country, "+919000000001". Null = no number of [country], or of the one that it names itself. */
private fun full(number: String, country: String?): String? =
    runCatching { PhoneNumberUtils.formatNumberToE164(number, country?.uppercase() ?: "ZZ") }.getOrNull()

private fun digits(number: String) = number.filter { it.isDigit() }

/** "+91 90000 00001" and "090000 00001" are the same person for a SIM of India. [country] = of the SIM; null = unknown. */
internal fun sameNumber(a: String, b: String, country: String?): Boolean {
    val first = digits(a)
    val second = digits(b)
    // Some networks leave out the "+".
    if (first == second) return first.isNotEmpty()
    val one = full(a, country)
    val two = full(b, country)
    val bothFull = a.trim().startsWith('+') && b.trim().startsWith('+')
    // The same last ten digits are two people in two countries. One that is no number at all is never the other one.
    if ((country != null || bothFull) && (one != null || two != null)) return one == two
    if (bothFull) return false
    // Android does not know every new number of a country, or nobody knows the country.
    return first.length >= 10 && second.length >= 10 && first.takeLast(10) == second.takeLast(10)
}

private fun isFull(number: String) = number.trim().startsWith('+')
private fun isNumber(address: String) = '@' !in address && address.none(Char::isLetter)

/** [members] = how the people of a chat were filed, see [TelephonyPorts.filedAs]. [people] = the same people as they are written somewhere. */
private class Filed(private val members: List<String>, people: List<String>, private val chosen: List<String>) {
    private val isOne = people.size == 1
    private val countries = members.filter(::isFull)
    private val named = people.filter(::isFull).mapNotNull { full(it, null) }.toSet()

    /** The full number of [number]. Null = it has none, such as a service number. Equal last digits alone say nothing about a person. */
    fun of(number: String): String? {
        if (!isNumber(number)) return null
        if (isFull(number)) return full(number, null)
        val digits = digits(number)
        if (members.any { !isFull(it) && isNumber(it) && digits(it) == digits }) return null
        if (isOne) return countries.singleOrNull()?.takeIf(::isKnown)
        val end = digits.trimStart('0')
        // All of the number, and in front of it only a country.
        val alike = countries.filter { end.length >= 7 && it.endsWith(end) && it.length - 1 - end.length <= 3 }
        // Those that are written with their country are found already; a number without one is one of the others.
        val found = alike.filter { it !in named }.ifEmpty { alike }
        // A new number that Android does not know yet counts here too: without it an unclear group would look clear.
        val one = if (found.size < 2) found.firstOrNull() else found.singleOrNull { it in chosen } ?: throw CountryNeededException()
        return one?.takeIf(::isKnown)
    }

    private fun isKnown(number: String) = full(number, null) == number

    /** [reading] is somebody who is not in this chat, and one of the chat was not found. */
    fun isStranger(reading: String?) = reading != null && !isOne && reading !in countries && countries.any { it !in named }
}

/**
 * The number that goes to the network. A chat may have its number without a country, as somebody once wrote it, and a
 * SIM of another country reads that as a number of its own: the message would go to a stranger. A number that the user
 * wrote, or that the phone gave, never becomes the number of another person: when it is not clear, nothing goes out.
 */
class Destinations(private val ports: TelephonyPorts?, private val country: (Int) -> String?) {
    /**
     * [people] of [chat] as the SIM [sub] must dial them. [chosen] = how the user wrote them for this message. The chat stays
     * the same one: only the country is added, and only the one that the chat was filed under.
     * Throws [CountryNeededException] when the number can be one of both countries and nothing says which.
     */
    suspend fun of(people: List<String>, chat: ConversationId?, sub: Int, chosen: List<String> = emptyList(), look: suspend () -> Conversation?): List<String> {
        if (ports == null || chat == null) return people
        val here = country(sub)
        val members = ports.filedAs(chat)
        val chosenFull = chosen.filter(::isFull).mapNotNull { full(it, null) }
        val inChat = Filed(members, people, chosenFull)
        val now = Filed(members, chosen, chosenFull)
        val to = people.map { number ->
            val filed = inChat.of(number)
            if (filed == null) {
                if (isNumber(number) && !isFull(number) && inChat.isStranger(full(number, here))) throw CountryNeededException()
                return@map number
            }
            fun isFiled(other: String) = isFull(other) && full(other, null) == filed
            val typed = if (filed in chosenFull) null else chosen.firstOrNull { !isFull(it) && now.of(it) == filed }
            val given = typed ?: number
            val reading = full(given, here)
            val safe = if (isFull(number) || full(number, here) == filed) number else filed
            // The country of this SIM has no such number: then only one reading is left.
            if (reading == filed || filed in chosenFull || here != null && reading == null) return@map safe
            val known = look()
            val last = known?.last?.takeIf { it.simId?.value == sub && !isFiled(it.address) }
            val written = known?.run { participants.map { it.address } + senderIds + listOfNotNull(this.last?.address) }.orEmpty()
            when {
                // This very number wrote to this SIM.
                last != null && !last.outgoing && digits(last.address).trimStart('0') == digits(given).trimStart('0') -> given
                typed == null && written.any(::isFiled) -> safe
                // As it always was: Android does not tell the country of the SIM, or the chat already runs on it.
                here == null -> number
                // Of a message to a group only one number is known here, and it says nothing about the others.
                last != null && last.outgoing && people.size == 1 -> given
                else -> throw CountryNeededException()
            }
        }
        // Two people, and the network would take both numbers for one: somebody gets it twice, and somebody never.
        fun person(at: Int) = inChat.of(people[at]) ?: digits(people[at])
        for (a in to.indices) for (b in 0 until a) if (sameNumber(to[a], to[b], here) && person(a) != person(b)) throw CountryNeededException()
        return to
    }

    /**
     * People who called, with their country, before anybody looks for their chat: the phone files a number for its own country,
     * and the call may have come from another one. [countries] = those that the network of the call can mean.
     */
    fun callers(people: List<String>, countries: Collection<String>): List<String> = people.map { number ->
        if (isFull(number) || !isNumber(number)) return@map number
        val readings = countries.mapNotNull { full(number, it) }.distinct()
        if (readings.size > 1) throw CountryNeededException()
        readings.singleOrNull() ?: number
    }

    /** A number of a person that does not say its country. Only the SIM that was called knows whom it means. */
    fun isNational(number: String) = isNumber(number) && !isFull(number) && digits(number).length >= 7
}
