package io.github.coder7657.epihealth.core

import java.math.BigDecimal
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min

private const val METRES_PER_DEGREE = 111_320.0
private const val ORIENTATION_ERROR_BOUND = 4.440892098500626e-16

enum class Position {
    INSIDE,
    MAYBE,
    OUTSIDE,
}

/** A border counts as inside, also the border of a hole. The same steps as the web page's library. */
fun Shape.holds(place: Place): Boolean = bordersFrom(place).isInside

/** Distance to the nearest border, holes included. */
fun Shape.metresToBorder(place: Place): Double = bordersFrom(place).metres

fun Shape.position(place: Place): Position {
    require(place.reachMetres.isFinite() && place.reachMetres >= 0.0) { "Invalid location accuracy" }
    val borders = bordersFrom(place)
    return when {
        borders.isInside -> Position.INSIDE
        borders.metres <= place.reachMetres -> Position.MAYBE
        else -> Position.OUTSIDE
    }
}

internal fun Shape.findBorders(place: Place): Borders {
    checkGeometry(place)
    return Borders(place.lat, place.lon, containsPoint(place), borderDistance(place))
}

/** Like the zone distances: the flat-earth error is tiny inside one city. */
fun Place.metresTo(other: Place): Double {
    val shrink = cos(lat * Math.PI / 180)
    return hypot((lon - other.lon) * shrink * METRES_PER_DEGREE, (lat - other.lat) * METRES_PER_DEGREE)
}

/** About a tenth of a millimetre, for a point that was put on a slanted edge and then rounded. */
private const val SAME_LINE_DEGREES = 1e-9

/** Two closed outlines along the same line, also when one of them has more points on it. */
internal fun sameBoundary(
    one: DoubleArray,
    other: DoubleArray,
): Boolean = liesOn(one, other) && liesOn(other, one)

/** Every point of [ring], and the middle of every edge, is on an edge of [other]. It stops at the first that isn't. */
private fun liesOn(
    ring: DoubleArray,
    other: DoubleArray,
): Boolean =
    (2 until ring.size step 2).all { index ->
        val x = ring[index]
        val y = ring[index + 1]
        isOnEdge(x, y, other) && isOnEdge((ring[index - 2] + x) / 2, (ring[index - 1] + y) / 2, other)
    }

private fun isOnEdge(
    x: Double,
    y: Double,
    ring: DoubleArray,
): Boolean =
    (2 until ring.size step 2).any { index ->
        val startX = ring[index - 2] - x
        val startY = ring[index - 1] - y
        val dx = ring[index] - ring[index - 2]
        val dy = ring[index + 1] - ring[index - 1]
        val length = dx * dx + dy * dy
        val along = if (length == 0.0) 0.0 else (-(startX * dx + startY * dy) / length).coerceIn(0.0, 1.0)
        hypot(startX + along * dx, startY + along * dy) <= SAME_LINE_DEGREES
    }

private fun Shape.checkGeometry(place: Place) {
    require(place.lat.isFinite() && place.lon.isFinite()) { "Invalid location" }
    require(rings.isNotEmpty()) { "Zone has no rings" }
    for (ring in rings) {
        require(
            ring.size >= 8 && ring.size % 2 == 0 &&
                ring[0] == ring[ring.size - 2] && ring[1] == ring.last() && ring.all { it.isFinite() },
        ) { "Invalid zone ring" }
    }
}

private fun Shape.containsPoint(place: Place): Boolean {
    var crossings = 0
    for (ring in rings) {
        // Match the web predicate by rounding the translation before testing orientation.
        var u1 = ring[0] - place.lon
        var v1 = ring[1] - place.lat
        require(u1.isFinite() && v1.isFinite()) { "Location is too far from the zone" }
        for (index in 2 until ring.size step 2) {
            val u2 = ring[index] - place.lon
            val v2 = ring[index + 1] - place.lat
            require(u2.isFinite() && v2.isFinite()) { "Location is too far from the zone" }
            if (v1 == 0.0 && v2 == 0.0) {
                if ((u2 <= 0.0 && u1 >= 0.0) || (u1 <= 0.0 && u2 >= 0.0)) return true
            } else if ((v2 >= 0.0 && v1 <= 0.0) || (v2 <= 0.0 && v1 >= 0.0)) {
                val sign = orientationSign(u1, v1, u2, v2)
                if (sign == 0) return true
                if ((sign > 0 && v2 > 0.0 && v1 <= 0.0) || (sign < 0 && v2 <= 0.0 && v1 > 0.0)) {
                    crossings++
                }
            }
            u1 = u2
            v1 = v2
        }
    }
    return crossings % 2 != 0
}

internal fun orientationSign(
    u1: Double,
    v1: Double,
    u2: Double,
    v2: Double,
): Int {
    val left = u2 * v1
    val right = u1 * v2
    val determinant = left - right
    val magnitude = abs(determinant)
    // Four times the unit roundoff bounds the error for normal products and subtraction.
    if (
        magnitude >= java.lang.Double.MIN_NORMAL &&
        (abs(left) >= java.lang.Double.MIN_NORMAL || u2 == 0.0 || v1 == 0.0) &&
        (abs(right) >= java.lang.Double.MIN_NORMAL || u1 == 0.0 || v2 == 0.0) &&
        magnitude > ORIENTATION_ERROR_BOUND * (abs(left) + abs(right))
    ) {
        return if (determinant > 0.0) 1 else -1
    }
    return (BigDecimal(u2) * BigDecimal(v1)).compareTo(BigDecimal(u1) * BigDecimal(v2))
}

private fun Shape.borderDistance(place: Place): Double {
    val shrink = cos(place.lat * Math.PI / 180)
    var nearest = Double.POSITIVE_INFINITY
    for (ring in rings) {
        var startX = (ring[0] - place.lon) * shrink * METRES_PER_DEGREE
        var startY = (ring[1] - place.lat) * METRES_PER_DEGREE
        for (index in 2 until ring.size step 2) {
            val endX = (ring[index] - place.lon) * shrink * METRES_PER_DEGREE
            val endY = (ring[index + 1] - place.lat) * METRES_PER_DEGREE
            val dx = endX - startX
            val dy = endY - startY
            val length = dx * dx + dy * dy
            val projection = -(startX * dx + startY * dy)
            require(length.isFinite() && projection.isFinite()) { "Zone border distance is not finite" }
            val along = if (length == 0.0) 0.0 else (projection / length).coerceIn(0.0, 1.0)
            val distance = hypot(startX + along * dx, startY + along * dy)
            require(distance.isFinite()) { "Zone border distance is not finite" }
            nearest = min(nearest, distance)
            startX = endX
            startY = endY
        }
    }
    return nearest
}
