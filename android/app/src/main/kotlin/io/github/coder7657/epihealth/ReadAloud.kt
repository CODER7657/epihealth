package io.github.coder7657.epihealth

import android.content.Context
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import io.github.coder7657.epihealth.core.Band
import io.github.coder7657.epihealth.core.CITY_TIME
import io.github.coder7657.epihealth.core.DayView
import io.github.coder7657.epihealth.core.Headline
import io.github.coder7657.epihealth.core.Position
import io.github.coder7657.epihealth.core.Report
import io.github.coder7657.epihealth.core.Severity
import java.util.Locale
import java.util.MissingResourceException
import android.speech.tts.Voice as PhoneVoice

/** After this long, a hazard that comes back is a new one. */
private const val GONE_MS = 30 * 60_000L

/** Decides what is said when the person opens the app. */
class ReadAloud(
    private val hush: () -> Unit = {},
    private val say: (String) -> Unit = {},
) {
    /** Grows with every opening, so that the same words are said again. */
    var openings by mutableIntStateOf(0)
        private set
    private var isOnScreen = true
    private var last: Headline? = null

    /** The worst of each hazard that was here since the app was opened. */
    private val known = mutableMapOf<String, Int>()

    /** Since when each of [known] is not here any more, on the phone's steady clock. */
    private val gone = mutableMapOf<String, Long>()

    fun onOpened() {
        if (isOnScreen) return
        isOnScreen = true
        startAgain()
    }

    /** Silent at once, also for an answer that is still on its way. Others near the phone could hear it. */
    fun onClosed() {
        isOnScreen = false
        hush()
    }

    /** For the switch in the settings. */
    fun stop() {
        hush()
        startAgain()
    }

    private fun startAgain() {
        openings++
        last = null
        known.clear()
        gone.clear()
    }

    /**
     * Once for each opening. Again only when a new hazard came, when one got worse or was gone for long, or when it
     * could not be checked before.
     */
    fun hear(
        now: DayView,
        words: String,
        hazards: Map<String, Int> = emptyMap(),
    ) {
        if (!isOnScreen || now.headline == Headline.Checking || now.headline == Headline.AskLocation) return
        forgetGone(hazards.keys)
        val isWorse = hazards.any { (name, level) -> level > (known[name] ?: -1) }
        val isKnownNow = last == Headline.CantCheck && now.headline != Headline.CantCheck
        // The highest stays, so that a place at the edge of a zone doesn't make it speak again and again.
        hazards.forEach { (name, level) -> known[name] = maxOf(level, known[name] ?: -1) }
        if (last != null && !isWorse && !isKnownNow) return
        last = now.headline
        say(words)
    }

    private fun forgetGone(here: Set<String>) {
        val time = SystemClock.elapsedRealtime()
        val long = gone.filterValues { time - it >= GONE_MS }.keys
        known -= long
        gone -= here + long
        for (name in known.keys - here - gone.keys) gone[name] = time
    }
}

/** Everything that the person must know about now, with a number that grows as it gets worse. */
fun Report.hazards(now: DayView): Map<String, Int> =
    buildMap {
        affecting.forEach {
            put("zone ${it.zone.id}", it.zone.severity.ordinal * 2 + (if (it.position == Position.INSIDE) 1 else 0))
        }
        warningsHere.filterNot { it.isQuiet }.groupBy { it.hazard }.forEach { (hazard, all) ->
            put(hazard, all.maxOf { it.severity.ordinal })
        }
        now.air?.let { put("the air", it.ordinal) }
        when (now.heat) {
            Band.DANGER -> put("the heat of this hour", Severity.DANGER.ordinal)
            Band.CAUTION -> put("the heat of this hour", Severity.CAUTION.ordinal)
            Band.BELOW, Band.UNKNOWN -> Unit
        }
        now.severity?.let { put("the large words", it.ordinal) }
        // One for each day, so that the danger of the day after is said again.
        val at = now.at
        if (at != null && now.dangerTomorrow != null) {
            put("danger on ${at.atZone(CITY_TIME).toLocalDate().plusDays(1)}", Severity.DANGER.ordinal)
        }
    }

/** The phone's own voice. It starts only when something is said, and never uses the internet. */
class Voice(
    private val context: Context,
    private val language: Locale,
    private val start: (Context, TextToSpeech.OnInitListener) -> TextToSpeech = ::TextToSpeech,
    private val onMissing: () -> Unit,
) {
    @Volatile
    private var engine: TextToSpeech? = null
    private var isReady = false

    /** Tells an answer for this start from one for a voice that was closed. */
    private var turn = 0

    @Volatile
    private var waiting: String? = null

    /** Also while the words wait for the voice to start. */
    val isSpeaking get() = waiting != null || engine?.isSpeaking == true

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
        isReady = status == TextToSpeech.SUCCESS && canSpeak()
        if (isReady) {
            speak()
        } else {
            close()
            onMissing()
        }
    }

    /**
     * The words can name a small zone, so they must not leave the phone for a voice in the internet. Any English is
     * better than none, but another language would read the words wrongly.
     */
    private fun canSpeak(): Boolean {
        val voice =
            engine
                ?.voices
                .orEmpty()
                .filter { codeOf(it.locale::getISO3Language) == language.isO3Language && it.isOnPhone }
                .maxWithOrNull(
                    compareBy(
                        { codeOf(it.locale::getISO3Country) == language.isO3Country },
                        { it.quality },
                        { it.name },
                    ),
                )
        return voice != null && engine?.setVoice(voice) == TextToSpeech.SUCCESS
    }

    /** Null for a language or a place without a code, such as "Latin America". */
    private fun codeOf(code: () -> String) =
        try {
            code()
        } catch (_: MissingResourceException) {
            null
        }

    private val PhoneVoice.isOnPhone
        get() = !isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features.orEmpty()

    private fun speak() {
        val words = waiting ?: return
        waiting = null
        if (engine?.speak(words, TextToSpeech.QUEUE_FLUSH, null, "status") == TextToSpeech.ERROR) onMissing()
    }
}
