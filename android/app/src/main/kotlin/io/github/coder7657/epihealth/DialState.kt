package io.github.coder7657.epihealth

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import io.github.coder7657.epihealth.core.LAST_HOUR
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.sign

private const val STEP = 1.0 / 12
private const val FASTEST = 14.0
private const val WORTH_A_FLING = 0.4

/** Where the dial stands. It can never stand before now, or after today. */
class DialState {
    /** Hours since midnight. Null means now, also while the time goes on. */
    var chosen: Double? by mutableStateOf(null)
        private set

    /** While the dial turns, a screen reader stays silent. */
    var isMoving by mutableStateOf(false)
        private set

    /** The hint about turning isn't needed any more. */
    var wasTurned by mutableStateOf(false)
        private set

    var now by mutableDoubleStateOf(0.0)
        private set

    private var motion: Job? = null

    val hour get() = (chosen ?: now).coerceIn(now, maxOf(now, LAST_HOUR))

    /** Call it with every new time. */
    fun follow(now: Double) {
        val isNewDay = now < this.now
        this.now = now
        if (isNewDay) reset()
        val hour = chosen ?: return
        if (!isMoving && hour <= now) chosen = null
    }

    fun reset() {
        motion?.cancel()
        chosen = null
        isMoving = false
    }

    fun grab() {
        motion?.cancel()
    }

    fun turn(hours: Double) {
        if (!hours.isFinite()) return
        isMoving = true
        wasTurned = true
        chosen = (hour + hours).coerceIn(now, maxOf(now, LAST_HOUR))
    }

    /** The finger is gone. The dial runs on a little, and stops at a full 5 minutes. */
    fun release(
        scope: CoroutineScope,
        hoursPerSecond: Double,
    ) {
        val speed = if (hoursPerSecond.isFinite()) hoursPerSecond.coerceIn(-FASTEST, FASTEST) else 0.0
        move(scope) {
            if (abs(speed) > WORTH_A_FLING && !isStill()) {
                AnimationState(hour.toFloat(), speed.toFloat()).animateDecay(exponentialDecay()) {
                    chosen = value.toDouble()
                    if (value <= now || value >= LAST_HOUR) cancelAnimation()
                }
            }
        }
    }

    fun backToNow(scope: CoroutineScope) =
        move(scope) {
            // Compose jumps to the end by itself when animations are switched off.
            animate(hour.toFloat(), now.toFloat()) { value, _ -> chosen = value.toDouble() }
            chosen = null
        }

    /** For keys and screen readers. However small the way is, it is at least one step. */
    fun set(hour: Double) {
        if (!hour.isFinite()) return
        motion?.cancel()
        wasTurned = true
        val way = hour - this.hour
        chosen = if (abs(way) < STEP) this.hour + STEP * sign(way) else hour
        settle()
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
        chosen = (round(hour / STEP) * STEP).takeIf { it > now + STEP / 2 }
        isMoving = false
    }

    private suspend fun isStill() = currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f
}
