package io.github.coder7657.epihealth

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View

/** A fast turn passes more hours than this allows. More clicks would run together into a rattle. */
private const val APART_MS = 90L

/** One short sound and one light tap for an hour of the dial, when the person wants them. */
class DialClicks(
    private val isOn: () -> Boolean = { false },
    private val time: () -> Long = SystemClock::uptimeMillis,
    private val sound: () -> Unit = {},
) {
    private var last: Long? = null

    /** Android leaves the tap out when the person switched off touch feedback. */
    fun click(view: View) = click { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }

    /** The [tap] needs the view that is on the screen. */
    fun click(tap: () -> Unit) {
        val now = time()
        if (!isOn() || last?.let { now - it < APART_MS } == true) return
        last = now
        sound()
        tap()
    }
}
