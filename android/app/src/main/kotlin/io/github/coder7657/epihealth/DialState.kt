package io.github.coder7657.epihealth

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import io.github.coder7657.epihealth.core.HOURS_A_DAY
import io.github.coder7657.epihealth.core.STIFFNESS
import io.github.coder7657.epihealth.core.Stops
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.sign

/** In hours each second. */
private const val FASTEST = 14.0
private const val WORTH_A_FLING = 0.4

/** Compose's decay runs on for its speed divided by this. */
private const val DECAY = 4.2

/** So near to its stop, the dial clicks into it. */
private const val NEAR = 0.35
private const val FIRMNESS = (200 * STIFFNESS * STIFFNESS).toFloat()

/** An hour is reached this much before the ring stands exactly on it, where nobody sees a difference. */
private const val REACH = 0.03

/** After this much, coming back to the same hour is a new click. A finger that trembles on one makes none. */
private const val AWAY = 0.25

/** Where the dial stands. It rests only at now and at full hours, and never before now. */
class DialState {
    /** Hours since midnight today, so 33 is 9 am tomorrow. Null means now, also while the time goes on. */
    var chosen: Double? by mutableStateOf(null)
        private set

    /** While the dial turns, a screen reader stays silent. */
    var isMoving by mutableStateOf(false)
        private set

    /** The hint about turning isn't needed any more. */
    var wasTurned by mutableStateOf(false)
        private set

    var now = 0.0
        private set

    var stops by mutableStateOf(Stops(0.0, 0))
        private set

    /** Called for each hour that a person turns past the mark or onto it. */
    var onHour: () -> Unit = {}

    private var motion: Job? = null

    /** The finger's own hour. The nearest stop pulls the ring to itself. */
    private var finger: Double? = null
    private var clicked: Double? = null

    val hour get() = (chosen ?: stops.at(0)).coerceIn(stops.at(0), stops.end)

    /** The number of the stop that is nearest. The words follow it. */
    val stop by derivedStateOf { stops.nearest(hour) }
    val isTurned by derivedStateOf { chosen != null }

    /** Call it with every new time. The dial ends at the hour [last]. */
    fun follow(
        now: Double,
        last: Int,
    ) {
        val back = this.now - now
        if (back > HOURS_A_DAY / 2) {
            startNewDay()
        } else if (back > 0) {
            reset()
        }
        this.now = now
        stops = Stops(now, last)
        finger = finger?.coerceIn(now, stops.end)
        val hour = chosen ?: return
        if (!isMoving) chosen = minOf(hour, stops.end).takeIf { it > now }
    }

    /** Midnight: what was tomorrow is today, and the dial stays where it is. */
    private fun startNewDay() {
        motion?.cancel()
        chosen = chosen?.minus(HOURS_A_DAY)
        finger = finger?.minus(HOURS_A_DAY)
        clicked = clicked?.minus(HOURS_A_DAY)
    }

    fun reset() {
        motion?.cancel()
        chosen = null
        finger = null
        isMoving = false
    }

    fun grab() {
        motion?.cancel()
    }

    fun turn(hours: Double) {
        if (!hours.isFinite()) return
        if (finger == null) clicked = round(hour).takeIf { abs(hour - it) < AWAY }
        isMoving = true
        wasTurned = true
        val next = ((finger ?: stops.unpulled(hour)) + hours).coerceIn(stops.at(0), stops.end)
        finger = next
        show(stops.pulled(next))
    }

    /** The finger is gone. After a fast turn the dial runs on a little. It always clicks into a stop. */
    fun release(
        scope: CoroutineScope,
        hoursPerSecond: Double,
    ) {
        val speed = if (hoursPerSecond.isFinite()) hoursPerSecond.coerceIn(-FASTEST, FASTEST) else 0.0
        finger = null
        move(scope) {
            val isFling = abs(speed) > WORTH_A_FLING && !isStill()
            val target = if (isFling) stopAhead(speed) else stops.at(stop)
            val rest = if (isFling) runTo(target) else 0f
            animate(hour.toFloat(), target.toFloat(), rest, spring(stiffness = FIRMNESS)) { value, _ ->
                show(value.toDouble())
            }
            show(target)
        }
    }

    /** The stop where the dial would run out, but never one behind it. */
    private fun stopAhead(speed: Double): Double {
        val target = stops.at(stops.nearest(hour + speed / DECAY))
        if ((target - hour) * speed >= 0) return target
        return stops.at(stop + sign(speed).toInt())
    }

    /** Slower and slower, as if it ran out exactly there. Returns the speed that is left near the end. */
    private suspend fun runTo(target: Double): Float {
        val run = AnimationState(hour.toFloat(), ((target - hour) * DECAY).toFloat())
        if (abs(target - hour) <= NEAR) return run.velocity
        run.animateDecay(exponentialDecay()) {
            show(value.toDouble())
            if (abs(target - value) <= NEAR) cancelAnimation()
        }
        return run.velocity
    }

    fun backToNow(scope: CoroutineScope) =
        move(scope) {
            // Compose jumps to the end by itself when animations are switched off.
            animate(hour.toFloat(), stops.at(0).toFloat()) { value, _ -> chosen = value.toDouble() }
            chosen = null
        }

    /** For keys and screen readers, which go from stop to stop. */
    fun goTo(stop: Int) {
        motion?.cancel()
        wasTurned = true
        clicked = null
        show(stops.at(stop))
        settle()
    }

    private fun show(wanted: Double) {
        // A new answer can end the dial earlier while it still runs.
        val next = wanted.coerceIn(stops.at(0), stops.end)
        val last = hour
        chosen = next
        if (clicked?.let { abs(next - it) > AWAY } == true) clicked = null
        val passed =
            if (next > last) {
                floor(next + REACH).takeIf { it > last + REACH }
            } else {
                ceil(next - REACH).takeIf { it < last - REACH }
            }
        if (passed == null || passed == clicked) return
        clicked = passed
        onHour()
    }

    private fun move(
        scope: CoroutineScope,
        change: suspend () -> Unit,
    ) {
        motion?.cancel()
        isMoving = true
        motion =
            scope.launch {
                change()
                settle()
            }
        // A new finger, or a screen that goes away, stops it in the middle.
        motion?.invokeOnCompletion { if (it != null) settle() }
    }

    private fun settle() {
        val stop = stops.nearest(hour)
        chosen = if (stop == 0) null else stops.at(stop)
        finger = null
        isMoving = false
    }

    private suspend fun isStill() = currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f
}
