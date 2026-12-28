package io.github.coder7657.epihealth.core

import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

/** How much slower the ring turns at a stop, and faster between two. Under 1, so that it never turns back. */
private const val PULL = 0.6

/** Where the dial can rest: at [now], which is stop 0, and then at each full hour up to [last]. */
data class Stops(
    private val now: Double,
    private val last: Int,
) {
    private val first = floor(now).toInt() + 1

    /** The number of the last stop. */
    val count = maxOf(0, last - first + 1)
    val end get() = at(count)

    fun at(stop: Int): Double {
        val known = minOf(stop, count)
        return if (known <= 0) now else (first + known - 1).toDouble()
    }

    fun nearest(hour: Double): Int {
        val before = before(hour)
        return if (hour - at(before) < at(before + 1) - hour) before else minOf(before + 1, count)
    }

    /**
     * Where the ring stands when the finger is at this [hour]. It lingers a little at each stop, but it is never
     * more than 6 minutes away from the finger, and it never jumps.
     */
    fun pulled(hour: Double): Double {
        val before = before(hour)
        val from = at(before)
        val length = at(before + 1) - from
        if (length <= 0) return from
        val way = ((hour - from) / length).coerceIn(0.0, 1.0)
        return from + length * (way - PULL * sin(2 * PI * way) / (2 * PI))
    }

    /** Where a finger that takes hold of the ring at this [hour] is, so that the ring stays where it is. */
    fun unpulled(hour: Double): Double {
        val before = before(hour)
        var low = at(before)
        var high = at(before + 1)
        if (hour <= low) return low
        if (hour >= high) return high
        repeat(30) {
            val middle = (low + high) / 2
            if (pulled(middle) < hour) low = middle else high = middle
        }
        return (low + high) / 2
    }

    private fun before(hour: Double) = if (hour < first) 0 else (floor(hour).toInt() - first + 1).coerceIn(0, count)
}
