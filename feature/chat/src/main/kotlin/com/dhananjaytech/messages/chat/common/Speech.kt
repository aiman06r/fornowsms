package com.dhananjaytech.messages.chat.common

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import java.util.Locale

/** Reads a text aloud. */
@Stable
internal interface Speaker {
    val speaks: Boolean

    /** [onNoVoice]: the phone has no voice of its own for this language. */
    fun say(text: String, language: Locale, onNoVoice: () -> Unit)
    fun stop()
    fun close() = stop()
}

/** Another speaker, for tests. */
internal val LocalSpeaker = staticCompositionLocalOf<Speaker?> { null }

/** Silent until the user asks. It stops when the chat or the app goes away. */
@Composable
internal fun rememberSpeaker(): Speaker {
    val given = LocalSpeaker.current
    val context = LocalContext.current.applicationContext
    val speaker = remember(given, context) { given ?: PhoneVoice(context) }
    DisposableEffect(speaker) { onDispose { speaker.close() } }
    LifecycleStartEffect(speaker) { onStopOrDispose { speaker.stop() } }
    return speaker
}

/** The phone's own voice. A voice that works over the network is never used: the words of a message do not leave the phone. */
private class PhoneVoice(private val context: Context) : Speaker {
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var ready = false
    private var turn = 0
    override var speaks by mutableStateOf(false)
        private set

    override fun say(text: String, language: Locale, onNoVoice: () -> Unit) {
        stop()
        val mine = turn
        speaks = true
        fun start() {
            if (mine != turn) return
            val now = engine
            val voice = now?.takeIf { ready }?.voiceOfPhone(language)
            if (now == null || voice == null || now.setVoice(voice) != TextToSpeech.SUCCESS || now.speak(text.take(TextToSpeech.getMaxSpeechInputLength() - 1), TextToSpeech.QUEUE_FLUSH, null, "$mine") != TextToSpeech.SUCCESS) {
                speaks = false
                onNoVoice()
            }
        }
        if (engine != null && ready) return start()
        close()
        turn = mine
        speaks = true
        engine = TextToSpeech(context) { status ->
            main.post {
                ready = status == TextToSpeech.SUCCESS
                engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) = Unit
                    override fun onDone(id: String?) = over(id)
                    override fun onStop(id: String?, interrupted: Boolean) = over(id)

                    @Deprecated("Android still calls it")
                    override fun onError(id: String?) = over(id)
                })
                start()
            }
        }
    }

    private fun over(id: String?) {
        main.post { if (id == "$turn") speaks = false }
    }

    private fun TextToSpeech.voiceOfPhone(language: Locale): Voice? = runCatching {
        voices.orEmpty().filter {
            it.locale.iso() == language.iso() && !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
        }.maxByOrNull { (if (it.locale.country in setOf("IN", "IND")) 10_000 else 0) + it.quality }
    }.getOrNull()

    /** Some voices name their language "hin", others "hi". */
    private fun Locale.iso(): String = runCatching { isO3Language }.getOrDefault(language)

    override fun stop() {
        turn++
        speaks = false
        runCatching { engine?.stop() }
    }

    override fun close() {
        stop()
        runCatching { engine?.shutdown() }
        engine = null
        ready = false
    }
}
