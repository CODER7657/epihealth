package io.github.coder7657.epihealth.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/** The dial counts on after midnight, so 33 is 9 am tomorrow. */
const val HOURS_A_DAY = 24

/** One run of hours with the same band. */
data class Run(
    val band: Band,
    val from: Int,
    val to: Int,
) {
    val isTomorrow get() = from >= HOURS_A_DAY
}

/** Midnight always begins a new one. */
fun List<Band>.runs(): List<Run> {
    val starts = indices.filter { it == 0 || it == HOURS_A_DAY || this[it] != this[it - 1] }
    return starts.mapIndexed { index, from -> Run(this[from], from, starts.getOrElse(index + 1) { size }) }
}

/** 0 by day, 1 at night, and between them while the sun rises or sets. */
fun nightness(hour: Double): Double {
    fun smooth(x: Double) = x.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
    return if (hour < 12) 1 - smooth((hour - 5) / 1.2) else smooth((hour - 18.3) / 1.6)
}

/**
 * The ring around the glass, seen by the same camera that made the pictures, so that it lies exactly on their ring.
 * An angle of 0 is the front, and a depth of 0 is its outer edge and 1 its inner edge.
 */
object Ring {
    const val HOUR = PI / 12
    private const val WIDTH = 780.0
    private const val HEIGHT = 1560.0
    private const val DISTANCE = 16.4
    private const val TILT = 0.27
    private const val SEARCH = 1.25
    private val sine = sin(TILT)
    private val cosine = cos(TILT)
    private val zoom = HEIGHT / 2 / tan(PI / 12)
    private val cameraY = 1.36 + DISTANCE * sine
    private val cameraZ = DISTANCE * cosine

    private fun radius(depth: Double) = 3 - 0.8 * depth

    private fun height(depth: Double) = 0.3 * depth - cameraY

    private fun back(
        angle: Double,
        depth: Double,
    ) = radius(depth) * cos(angle) - cameraZ

    private fun distance(
        angle: Double,
        depth: Double,
    ) = -height(depth) * sine - back(angle, depth) * cosine

    fun x(
        angle: Double,
        depth: Double,
    ) = WIDTH / 2 + radius(depth) * sin(angle) / distance(angle, depth) * zoom

    fun y(
        angle: Double,
        depth: Double,
    ) = HEIGHT / 2 + 150 - (height(depth) * cosine - back(angle, depth) * sine) / distance(angle, depth) * zoom

    fun angleAt(x: Double): Double {
        var low = -SEARCH
        var high = SEARCH
        repeat(22) {
            val middle = (low + high) / 2
            if (x(middle, 0.5) < x) low = middle else high = middle
        }
        return (low + high) / 2
    }

    /** How many hours to turn, so that the point under the finger stays under it. */
    fun hoursBetween(
        from: Double,
        to: Double,
    ) = (angleAt(from) - angleAt(to)) / HOUR
}

/** The pictures of the day: one every 20 minutes, from 5 am to 10 pm. At night the nearest one stays. */
object Pictures {
    const val COUNT = 52
    private const val FIRST_HOUR = 5
    private const val PER_HOUR = 3
    private const val LAST_HOUR = 23

    /**
     * For example 27.25: a quarter of the way from picture 27 to picture 28. In the last hour of the day the last
     * picture becomes the first, which stays until the morning.
     */
    fun positionAt(hour: Double): Double {
        val ofDay = hour % HOURS_A_DAY
        val position =
            if (ofDay > LAST_HOUR) {
                COUNT - 1 + ofDay - LAST_HOUR
            } else {
                ((ofDay - FIRST_HOUR) * PER_HOUR).coerceIn(0.0, COUNT - 1.0)
            }
        val nearest = floor(position + 0.5)
        // So close to one picture, a second one can't be seen but costs time.
        return if (abs(position - nearest) < 0.02) nearest % COUNT else position
    }

    /** The way from one picture to another, around midnight too. */
    fun between(
        one: Int,
        other: Int,
    ) = abs(one - other).let { minOf(it, COUNT - it) }
}
