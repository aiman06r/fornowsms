package com.dhananjaytech.messages

import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.backup.appdata.AppDataStore
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.telephony.TelephonyPorts
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Method

/**
 * A member of an interface that has a default body compiles without an answer from the real app, and then shows an
 * empty or wrong page only on a phone ("Message check" without numbers, a locked chat without words). So every such
 * member must be answered by the real graph, or stand on the short list below with its reason.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = MessagesApplication::class)
class RealGraphAnswersTest {
    /** "Interface.member" that the real graph may leave to the default, each with the reason. */
    private val allowed = emptySet<String>()

    private interface Probe {
        fun answered() = 1
        fun left() = 2
        val alsoLeft: Int get() = 3
        suspend fun leftToo() {}
    }

    private class Half : Probe {
        override fun answered() = 4
    }

    private fun Method.shortName() = if (name.startsWith("get") && parameterCount == 0) name.removePrefix("get").replaceFirstChar { it.lowercase() } else name

    /** The members of [type] with a default body that [real] does not write itself. */
    private fun unanswered(type: Class<*>, real: Class<*>): List<String> = type.methods
        .filter { it.isDefault && !it.isSynthetic }
        .filter { member ->
            val found = real.getMethod(member.name, *member.parameterTypes)
            found.declaringClass.isInterface || found.isSynthetic || found.isBridge
        }
        .map { "${type.simpleName}.${it.shortName()}" }
        .sorted()

    @Test
    fun theCheckItselfSeesAMemberThatWasLeft() {
        assertEquals(listOf("Probe.alsoLeft", "Probe.left", "Probe.leftToo"), unanswered(Probe::class.java, Half::class.java))
    }

    @Test
    fun theRealGraphAnswersEveryMemberThatHasADefault() {
        val parts = RealParts(ApplicationProvider.getApplicationContext())
        val graph = parts.graph
        val open = AppGraph::class.java.methods
            .filter { it.parameterCount == 0 && it.returnType.isInterface && it.returnType.name.startsWith("com.dhananjaytech.messages.model.") }
            .flatMap { part -> unanswered(part.returnType, checkNotNull(part.invoke(graph)) { "the graph has no ${part.name}" }.javaClass) }
            // What `:app` hands to telephony and to the backup.
            .plus(unanswered(TelephonyPorts::class.java, Ports::class.java))
            .plus(unanswered(AppDataStore::class.java, BackupData::class.java))
        assertEquals("not answered by the real graph, and not on the list of allowed ones", emptyList<String>(), open - allowed)
        assertEquals("on the list of allowed ones, but answered or gone", emptyList<String>(), (allowed - open.toSet()).sorted())
    }
}
