package io.github.coder7657.epihealth

import android.content.Context
import android.speech.tts.TextToSpeech
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import io.github.coder7657.epihealth.core.DayView
import io.github.coder7657.epihealth.core.Headline
import java.util.Locale

/** Decides what is said when the person opens the app. */
class ReadAloud(
    private val hush: () -> Unit = {},
    private val say: (String) -> Unit = {},
) {
    /** Grows with every opening, so that the same words are said again. */
    var openings by mutableIntStateOf(0)
        private set
    private var last: DayView? = null

    /** Silent at once, and ready to speak at the next opening. */
    fun onClosed() {
        hush()
        openings++
        last = null
    }

    /** Once for each opening. Again only when it got worse, or when it could not be checked before. */
    fun hear(
        now: DayView,
        words: String,
    ) {
        if (now.headline == Headline.Checking || now.headline == Headline.AskLocation) return
        val before = last
        val isWorse =
            before != null &&
                (
                    (now.severity?.ordinal ?: -1) > (before.severity?.ordinal ?: -1) ||
                        (now.air?.ordinal ?: -1) > (before.air?.ordinal ?: -1)
                )
        val isKnownNow = before?.headline == Headline.CantCheck && now.headline != Headline.CantCheck
        if (before != null && !isWorse && !isKnownNow) return
        last = now
        say(words)
    }
}

/** The phone's own voice. It starts only when something is said, and works without the internet on most phones. */
class Voice(
    private val context: Context,
    private val language: Locale,
    private val start: (Context, TextToSpeech.OnInitListener) -> TextToSpeech = ::TextToSpeech,
    private val onMissing: () -> Unit,
) {
    private var engine: TextToSpeech? = null
    private var isReady = false

    /** Tells an answer for this start from one for a voice that was closed. */
    private var turn = 0
    private var waiting: String? = null

    fun say(words: String) {
        waiting = words
        if (engine != null) {
            if (isReady) speak()
            return
        }
        val mine = ++turn
        // A phone without any voice answers before this returns.
        val made = start(context) { status -> if (mine == turn) onStarted(status) }
        if (mine == turn) engine = made else made.shutdown()
    }

    fun stop() {
        waiting = null
        engine?.stop()
    }

    fun close() {
        waiting = null
        isReady = false
        turn++
        engine?.shutdown()
        engine = null
    }

    private fun onStarted(status: Int) {
        isReady =
            status == TextToSpeech.SUCCESS &&
            // Any English is better than none, but another language would read the words wrongly.
            listOf(language, Locale.forLanguageTag(language.language)).any(::canSpeak)
        if (isReady) {
            speak()
        } else {
            close()
            onMissing()
        }
    }

    private fun canSpeak(language: Locale) =
        engine?.setLanguage(language)?.let { it >= TextToSpeech.LANG_AVAILABLE } == true

    private fun speak() {
        val words = waiting ?: return
        waiting = null
        if (engine?.speak(words, TextToSpeech.QUEUE_FLUSH, null, "status") == TextToSpeech.ERROR) onMissing()
    }
}
