package com.dhananjaytech.messages.telephony.sim

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimChoice
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SimRepository
import com.dhananjaytech.messages.model.SimRule
import com.dhananjaytech.messages.model.SimSettings
import com.dhananjaytech.messages.model.argb
import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.telephony.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

/** Android's own check, `isValidSubscriptionId`, is only open to apps from Android 10. This is the same rule. */
internal fun isSim(sub: Int): Boolean = sub > SubscriptionManager.INVALID_SUBSCRIPTION_ID

/** What Android says about one SIM, card or eSIM. */
data class SimFacts(val sub: Int, val slot: Int, val carrier: String, val number: String?)

/** Asks Android which SIMs are in the phone. Every call gives the present state. */
class SimReader(private val context: Context) {
    private val subscriptions get() = context.getSystemService(SubscriptionManager::class.java)
    private val phone get() = context.getSystemService(TelephonyManager::class.java)

    private val permitted by lazy { MutableStateFlow(mayRead()) }

    /** The user may have given the phone permission. Android does not tell, and without it says nothing about SIMs. */
    fun refresh() { permitted.value = mayRead() }

    private fun mayRead() = context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun now(): List<SimFacts> {
        val listed = if (mayRead()) runCatching { subscriptions?.activeSubscriptionInfoList }.getOrNull() else null
        if (listed == null) return withoutPermission()
        return listed.sortedBy { it.simSlotIndex }.map { info ->
            val name = info.carrierName?.toString()?.trim().orEmpty().ifEmpty { info.displayName?.toString()?.trim().orEmpty() }
            SimFacts(info.subscriptionId, info.simSlotIndex, name.ifEmpty { slotName(info.simSlotIndex) }, ownNumber(info.subscriptionId))
        }
    }

    /** Without the phone permission Android only tells the default SIM. A single-SIM phone still works then. */
    private fun withoutPermission(): List<SimFacts> {
        val sub = SmsManager.getDefaultSmsSubscriptionId()
        if (!isSim(sub) || phone?.simState != TelephonyManager.SIM_STATE_READY) return emptyList()
        return listOf(SimFacts(sub, 0, phone?.simOperatorName?.takeIf { it.isNotBlank() } ?: slotName(0), null))
    }

    /** A SIM that has no name of its own. */
    private fun slotName(slot: Int) = context.getString(R.string.tel_sim_slot, "${slot + 1}")

    fun isPresent(sub: Int): Boolean = now().any { it.sub == sub }

    /** Often missing: many Indian SIMs do not store their number. */
    @SuppressLint("MissingPermission", "HardwareIds")
    @Suppress("DEPRECATION")
    fun ownNumber(sub: Int): String? =
        runCatching { phone?.createForSubscriptionId(sub)?.line1Number }.getOrNull()?.takeIf { number -> number.count { it.isDigit() } >= 7 }

    /** Where the SIM is from, also while it is roaming: its network reads a number without a country that way. Null = Android does not say. */
    fun country(sub: Int): String? = runCatching { phone?.createForSubscriptionId(sub)?.simCountryIso }.getOrNull()?.takeIf { it.length == 2 }

    /** Of the SIM that Android itself would take. */
    fun country(): String? = runCatching { phone?.simCountryIso }.getOrNull()?.takeIf { it.length == 2 }

    /**
     * The countries that a caller's number without "+" can be from. A network that the SIM visits may write it in its own way.
     * [sub] null = nobody knows which SIM was called, so each one counts. Empty = Android does not say it of that SIM, or of
     * one of them: the country of another SIM would be a guess.
     */
    fun callCountries(sub: Int?): Set<String> {
        if (sub == null) return now().flatMap { callCountries(it.sub).ifEmpty { return emptySet() } }.toSet()
        val own = country(sub) ?: return emptySet()
        val visited = if (isRoaming(sub)) runCatching { phone?.createForSubscriptionId(sub)?.networkCountryIso }.getOrNull()?.takeIf { it.length == 2 } else null
        return setOfNotNull(own, visited)
    }

    fun isRoaming(sub: Int): Boolean = runCatching { phone?.createForSubscriptionId(sub)?.isNetworkRoaming }.getOrNull() == true

    /** Sends a new list when a SIM is put in, taken out, switched on or off. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun changes(): Flow<List<SimFacts>> = permitted.flatMapLatest { watch() }.distinctUntilChanged()

    private fun watch(): Flow<List<SimFacts>> = callbackFlow {
        trySend(now())
        val main = Handler(Looper.getMainLooper())
        var listener: SubscriptionManager.OnSubscriptionsChangedListener? = null
        main.post {
            // Android allows this object only on a thread with a looper, so it is made here and not outside.
            listener = object : SubscriptionManager.OnSubscriptionsChangedListener() {
                override fun onSubscriptionsChanged() { trySend(now()) }
            }
            @Suppress("DEPRECATION")
            runCatching { subscriptions?.addOnSubscriptionsChangedListener(listener) }
        }
        awaitClose { main.post { listener?.let { runCatching { subscriptions?.removeOnSubscriptionsChangedListener(it) } } } }
    }.conflate()
}

/** SIMs with the user's own names and colours, and the rules for which SIM to use. */
class Sims(
    private val reader: SimReader,
    private val settings: Flow<AppSettings>,
    private val conversation: (ConversationId) -> Flow<Conversation?>,
    scope: CoroutineScope,
) : SimRepository {
    override val sims: StateFlow<List<Sim>> =
        combine(reader.changes(), settings) { facts, all -> facts.map { it.dressed(all.sims) } }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override fun replySim(conversationId: ConversationId): Flow<Sim?> =
        combine(sims, settings, conversation(conversationId)) { sims, all, chat ->
            val own = all.chats[conversationId]?.simId
            pick(sims, if (own != null) SimChoice(SimRule.FIXED, own) else all.sims.replyWith, chat?.last?.simId)
        }.distinctUntilChanged()

    override fun newMessageSim(): Flow<Sim?> =
        combine(sims, settings) { sims, all -> pick(sims, all.sims.newMessagesWith, null) }.distinctUntilChanged()

    companion object {
        private val COLOURS = intArrayOf(argb(0xFFD64545), argb(0xFF2F6FDB), argb(0xFF147538), argb(0xFFB7791F))

        fun SimFacts.dressed(settings: SimSettings): Sim {
            val look = settings.looks[sub]
            return Sim(SimId(sub), slot, carrier, look?.label?.takeIf { it.isNotBlank() }, look?.colour ?: COLOURS[slot.coerceAtLeast(0) % COLOURS.size], look?.number?.takeIf { it.isNotBlank() } ?: number, look?.shortName?.takeIf { it.isNotBlank() })
        }

        /**
         * The SIM for an answer in a notification. There nobody can be asked, so "Ask" means the SIM that received the
         * message. Null = that SIM, or the fixed one, is gone: the answer is written in the app.
         */
        fun answer(sims: List<Sim>, fixed: SimId?, rule: SimChoice, received: SimId?): SimId? {
            // With one SIM the settings do not show the rule, so there a rule for a SIM that is gone does not count.
            val ruled = rule.simId.takeIf { rule.rule == SimRule.FIXED && (sims.size != 1 || sims[0].id == it) }
            val wanted = fixed ?: ruled ?: received ?: return sims.singleOrNull()?.id
            // Without a list Android does not say what is in the phone; sending will.
            return wanted.takeIf { sims.isEmpty() || sims.any { sim -> sim.id == it } }
        }

        /** One SIM: that one. More: only a SIM that a rule names and that is in the phone. Never a guess: null asks the user. */
        fun pick(sims: List<Sim>, choice: SimChoice, last: SimId?): Sim? {
            if (sims.size <= 1) return sims.firstOrNull()
            val wanted = when (choice.rule) {
                SimRule.SAME_SIM -> last
                SimRule.FIXED -> choice.simId
                SimRule.ASK -> null
            }
            return sims.firstOrNull { it.id == wanted }
        }
    }
}
