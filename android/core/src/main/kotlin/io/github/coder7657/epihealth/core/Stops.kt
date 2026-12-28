package io.github.coder7657.epihealth.core

import kotlin.math.floor
import kotlin.math.pow

/**
 * How stiff the dial feels: how hard an hour holds the ring, and how firmly it snaps into the next one. 1 has no stops
 * at all, 1.6 is soft, 2.2 is like a metal dial, and from 3 on it feels stuck.
 */
const val STIFFNESS = 2.2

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
     * Where the ring stands when the finger is at this [hour]. Each stop holds it, and from the middle on it falls into
     * the next one. It never jumps or turns back, and stays within 11 minutes of the finger.
     */
    fun pulled(hour: Double): Double {
        val before = before(hour)
        val from = at(before)
        val length = at(before + 1) - from
        if (length <= 0) return from
        val way = ((hour - from) / length).coerceIn(0.0, 1.0)
        val held = way.pow(STIFFNESS)
        return from + length * held / (held + (1 - way).pow(STIFFNESS))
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
