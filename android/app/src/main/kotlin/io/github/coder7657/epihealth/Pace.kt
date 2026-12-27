package io.github.coder7657.epihealth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Watches how smoothly the dial turns. A phone that can't keep up gets the drawing without pictures, and keeps it
 * until the app is started again, so that the screen doesn't jump between the two.
 */
class Pace {
    var isSlow by mutableStateOf(false)
        private set

    private var last = 0L
    private var all = 0L
    private var slow = 0L

    fun add(frame: Long) {
        val length = frame - last
        val isFirst = last == 0L
        last = frame
        if (isFirst) return
        all += length
        if (length > TOO_LONG) slow += length
        if (all < WINDOW) return
        if (slow * 2 > all) isSlow = true
        all = 0
        slow = 0
    }

    /** The dial stood still, so the time until the next frame says nothing. */
    fun rest() {
        last = 0
    }

    fun giveUp() {
        isSlow = true
    }

    private companion object {
        /** Fewer than 25 pictures each second. */
        const val TOO_LONG = 40_000_000L
        const val WINDOW = 2_000_000_000L
    }
}
