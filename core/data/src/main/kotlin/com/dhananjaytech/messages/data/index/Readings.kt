package com.dhananjaytech.messages.data.index

import com.dhananjaytech.messages.data.db.MetaRow
import com.dhananjaytech.messages.data.db.UserDao
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.ModelAnswer
import com.dhananjaytech.messages.intel.ModelDirection
import com.dhananjaytech.messages.intel.ModelMoney
import com.dhananjaytech.messages.intel.ModelReader
import com.dhananjaytech.messages.intel.ModelReading
import com.dhananjaytech.messages.intel.ModelRole
import com.dhananjaytech.messages.intel.ModelValue
import kotlin.math.roundToInt

/** What the AI model said about one message: [model] and [text] go into the columns `model` and `model_reading`. */
class Said internal constructor(val model: Int, val text: String)

/** The number of the model in the app, for the column `model`. A new pack gets the next number, so the old rows need no change. */
class ModelNumber(private val user: UserDao, val reader: ModelReader?) {
    @Volatile private var known = 0

    /** 0 = this app has no model. */
    suspend fun now(): Int {
        if (known != 0) return known
        val version = reader?.version ?: return 0
        val last = user.meta(MODEL)?.split(' ', limit = 2)
        val number = last?.first()?.toIntOrNull() ?: 0
        if (last?.getOrNull(1) == version) return number.also { known = it }
        user.put(MetaRow(MODEL, "${number + 1} $version"))
        return (number + 1).also { known = it }
    }

    suspend fun said(reading: ModelReading): Said? = now().takeIf { it != 0 }?.let { Said(it, readingText(reading)) }

    /** How often [lookAgain] was called: a pass that began before the last one has not seen every message. */
    @Volatile var asked = 0; private set

    /** Some messages lost their reading, or need one now: [ModelRead] must look at all of them again. Call inside `Indexer.change`. */
    suspend fun lookAgain() { if (reader != null) { asked++; user.removeMeta(READ) } }

    companion object {
        /** "3 v10-…": the number and the version of the newest model. */
        private const val MODEL = "model"
        /** "3 25817": model 3 has read every row up to this one. */
        const val READ = "modelRead"
    }
}

/*
 * About 100 letters for a message. A new version of the rules is joined with this, so the join always gets the reading
 * from here, also the first time: it must not change its mind because of a rounded number.
 * The limits of the pack are one word: three letters for each, in base 36. Older rows have the first two (form 1) or
 * four (form 2) as numbers; the others then have the value of a pack that does not name them.
 */
private const val FORM = "3"
private const val BASE = 36
private const val STEPS = 10_000

private fun share(confidence: Float) = (confidence * STEPS).roundToInt()
private fun marks(confidence: Float, alone: Boolean, overRules: Boolean) = share(confidence) * 4 + (if (alone) 1 else 0) + (if (overRules) 2 else 0)

fun readingText(r: ModelReading): String = buildString {
    fun <T> add(name: Any, a: ModelAnswer<T>) { append(' ').append(name).append(' ').append(marks(a.confidence, a.alone, a.overRules)) }
    append(FORM).append(' ').append((if (r.veto) 1 else 0) + (if (r.cut) 2 else 0)).append(' ')
    for (limit in listOf(r.scamAlone, r.payAlone, r.unscam, r.payBare, r.scamPhone, r.scamNew, r.scamKnown, r.payWay, r.payProof, r.payDoubt)) append(share(limit.coerceIn(0f, 2f)).toString(BASE).padStart(3, '0'))
    add(r.kind.value.name, r.kind)
    // The order of these lists never changes, see `ModelReader.kt`.
    add(r.money.value.ordinal, r.money)
    add(r.direction.value.ordinal, r.direction)
    for (v in r.values) append(' ').append(v.role.ordinal).append(' ').append(v.start).append(' ').append(v.end).append(' ').append(marks(v.confidence, v.alone, v.overRules))
}

/** Null = there is none, or it is about other words than [body]. */
fun readingOf(text: String?, body: String): ModelReading? = if (text == null) null else runCatching {
    val parts = text.split(' ')
    val at = when (parts[0]) { FORM -> 3; "2" -> 6; "1" -> 4; else -> return null }
    val limits = (if (parts[0] == FORM) parts[2].chunked(3).map { it.toInt(BASE) } else parts.subList(2, at).map(String::toInt)).map { it / STEPS.toFloat() }
    fun limit(i: Int, other: Float) = limits.getOrElse(i) { other }
    fun int(i: Int) = parts[i].toInt()
    fun confidence(i: Int) = (int(i) shr 2) / STEPS.toFloat()
    fun <T> answer(value: T, i: Int) = ModelAnswer(value, confidence(i), int(i) and 1 != 0, int(i) and 2 != 0)
    ModelReading(
        kind = answer(MessageKind.valueOf(parts[at]), at + 1), money = answer(ModelMoney.entries[int(at + 2)], at + 3), direction = answer(ModelDirection.entries[int(at + 4)], at + 5),
        values = (at + 6 until parts.size step 4).map { i -> ModelValue(ModelRole.entries[int(i)], int(i + 1), int(i + 2), body.substring(int(i + 1), int(i + 2)), confidence(i + 3), int(i + 3) and 1 != 0, int(i + 3) and 2 != 0) },
        veto = int(1) and 1 != 0, cut = int(1) and 2 != 0, scamAlone = limits[0], payAlone = limits[1], unscam = limit(2, 2f), payBare = limit(3, 2f),
        scamPhone = limit(4, limits[0]), scamNew = limit(5, limits[0]), scamKnown = limit(6, 2f), payWay = limit(7, limits[1]), payProof = limit(8, 2f), payDoubt = limit(9, 0f),
    )
}.getOrNull()
