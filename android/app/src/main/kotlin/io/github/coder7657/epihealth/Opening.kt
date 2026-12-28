package io.github.coder7657.epihealth

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import io.github.coder7657.epihealth.core.HOURS_A_DAY
import io.github.coder7657.epihealth.core.Stops

/** All in milliseconds from the first frame. */
private const val LENGTH = 1_200f
private const val LONGEST = 1_500f

private const val DOME = 450f

/** A picture that comes later finds the opening over. */
private const val LATEST_DOME = 1_050f
private const val KITE_AFTER = 200f
private const val KITE = 650f

/** After this there is no time for the kite to rise, so it flies already. */
private const val LATEST_KITE = 650f
private const val TURN_AFTER = 250f
private const val SHORTEST_TURN = 700f

/** Later than this the turn would make the opening longer than a second and a half. */
private const val LATEST_TURN = 800f
private const val KITE_GOES = 300f

/** From here on the eye sees the ring standing at now. */
private const val REACH = 0.03

/**
 * A fresh start of the app: the glass comes in, the kite rises, and the ring turns once and clicks into now. It runs
 * while the first answers are on their way, and nothing ever waits for it: the words are there from the first frame.
 */
class Opening {
    var isRunning by mutableStateOf(false)
        private set

    /** The glass stands on the page although nothing is known yet. Without an opening that page has only words. */
    var isShown by mutableStateOf(false)
        private set

    private var time by mutableFloatStateOf(0f)
    private var domeFrom by mutableFloatStateOf(0f)
    private var turnFrom by mutableStateOf<Float?>(null)
    private var end by mutableFloatStateOf(LENGTH)

    /** From 0 to 1. */
    val dome get() = if (isRunning) FastOutSlowInEasing.transform(part(domeFrom, DOME)) else 1f

    /** How far the kite has risen. */
    val rise
        get() =
            if (isRunning && domeFrom <= LATEST_KITE) {
                LinearOutSlowInEasing.transform(part(domeFrom + KITE_AFTER, KITE))
            } else {
                1f
            }

    /** How clearly the kite is seen where the page itself has none, such as in front of the fog. */
    var kite by mutableFloatStateOf(0f)
        private set

    /** How many hours the ring still has to turn until now. */
    fun turn(now: Double): Double {
        val from = turnFrom
        if (!isRunning || from == null) return 0.0
        val left = 1.0 - part(from, end - from)
        // Over the same stops as under a finger.
        return Stops(now, now.toInt() + HOURS_A_DAY).pulled(now + HOURS_A_DAY * left * left * left) - now
    }

    /** Only for a fresh start. */
    fun prepare() {
        isRunning = true
    }

    /** To the end at once, without its click. */
    fun skip() {
        isRunning = false
        kite = 0f
    }

    /** An answer has taken the place of the empty glass. */
    fun close() {
        skip()
        isShown = false
    }

    suspend fun play(
        hasPicture: () -> Boolean,
        /** Null while the ring has no hours to show. */
        now: () -> Double?,
        onNow: () -> Unit,
    ) {
        if (!isRunning) return
        try {
            // The words come alone in the first frame. With the glass in it they would come later.
            val start = withFrameNanos { it }
            isShown = true
            kite = 1f
            var isWaiting = true
            var hasClicked = false
            while (isRunning && time < end) {
                withFrameNanos {
                    time = (it - start) / 1e6f
                    // In the same frame, or a slow one would show the glass before its picture.
                    if (isWaiting) domeFrom = time
                }
                if (isWaiting) {
                    isWaiting = !hasPicture() && time < LATEST_DOME
                    if (!isWaiting) end = maxOf(end, minOf(domeFrom + KITE_AFTER + KITE, LONGEST))
                }
                val hour = now() ?: continue
                val from = maxOf(time, domeFrom + TURN_AFTER)
                if (turnFrom == null && !isWaiting && from <= LATEST_TURN) {
                    turnFrom = from
                    end = maxOf(end, from + SHORTEST_TURN)
                }
                if (isRunning && turnFrom != null && !hasClicked && turn(hour) < REACH) {
                    hasClicked = true
                    onNow()
                }
            }
            if (!isRunning) return
            isRunning = false
            val over = withFrameNanos { it }
            while (kite > 0) withFrameNanos { kite = maxOf(0f, minOf(kite, 1 - (it - over) / 1e6f / KITE_GOES)) }
        } finally {
            skip() // also when the phone is turned in between
        }
    }

    private fun part(
        from: Float,
        length: Float,
    ) = ((time - from) / length).coerceIn(0f, 1f)
}
