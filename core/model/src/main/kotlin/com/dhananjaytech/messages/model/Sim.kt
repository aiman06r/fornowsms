package com.dhananjaytech.messages.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The colours a SIM can have, in the order of the Dual SIM page. The first two are the defaults of slot 1 (red) and slot 2 (blue). */
val SimColours: List<Argb> = listOf(0xFFD64545, 0xFF2F6BDE, 0xFF0E8F8E, 0xFFB45309, 0xFF8E44AD, 0xFF147538).map(::argb)

/** [slot] counts from 0. */
fun defaultSimColour(slot: Int): Argb = SimColours[slot.coerceAtLeast(0) % SimColours.size]

/** A SIM that is in the phone now, with the user's own name and colour already applied. */
data class Sim(
    val id: SimId,
    /** 0 or 1. */
    val slot: Int,
    /** "Airtel". */
    val carrier: String,
    /** The user's name for it ("Personal"), or null. */
    val label: String?,
    val colour: Argb,
    /** The user's own number of this SIM: [SimLook.number] when they typed one, else what Android knows, else null. */
    val number: String? = null,
    /** Two letters the user chose for the small SIM mark ([SimLook.shortName]), or null. */
    val shortName: String? = null,
)

/** The switch at the top of the inbox: All, Airtel, Jio. */
@Serializable
sealed interface SimFilter {
    @Serializable @SerialName("all") data object All : SimFilter
    @Serializable @SerialName("one") data class One(val simId: SimId) : SimFilter
    /** Old or restored messages that carry no SIM. */
    @Serializable @SerialName("unknown") data object Unknown : SimFilter
}

@Serializable
enum class SimRule {
    /** Reply on the SIM the last message arrived on. For a new message this behaves like ASK. */
    SAME_SIM,
    ASK,
    /** Always [SimChoice.simId]. */
    FIXED,
}

@Serializable
data class SimChoice(val rule: SimRule, val simId: SimId? = null)

@Serializable
data class SimLook(
    val label: String? = null,
    val colour: Argb? = null,
    /** The one or two letters on the small SIM mark. Null = the slot number. */
    val shortName: String? = null,
    /** The user's own number of this SIM, typed by them, because many SIMs do not tell it to Android. Null = what Android knows. */
    val number: String? = null,
)

@Serializable
data class SimSettings(
    /** Last choice of the inbox switch; the app remembers it. */
    val filter: SimFilter = SimFilter.All,
    val replyWith: SimChoice = SimChoice(SimRule.SAME_SIM),
    val newMessagesWith: SimChoice = SimChoice(SimRule.ASK),
    /** Key: [SimId.value]. Null fields = carrier name and default colour. */
    val looks: Map<Int, SimLook> = emptyMap(),
)
