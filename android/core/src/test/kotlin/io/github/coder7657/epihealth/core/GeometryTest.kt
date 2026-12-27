package io.github.coder7657.epihealth.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import kotlin.math.cos
import kotlin.random.Random

class GeometryTest {
    private val square = squareAt(72.5)
    private val middle = Place(23.0625, 72.5625)

    @Test
    fun distanceUsesLatitudeAndProjectsOntoTheEdge() {
        val west = Place(23.0625, 72.5 - 1.0 / 1024)
        val south = Place(23.0 - 1.0 / 1024, 72.5625)
        assertEquals(111_320.0 * cos(west.lat * Math.PI / 180) / 1024, square.metresToBorder(west), 1e-9)
        val edgeDistance = 111_320.0 / 1024
        assertEquals(edgeDistance, square.metresToBorder(south), 0.0)
        assertEquals(Position.MAYBE, square.position(south.copy(reachMetres = edgeDistance)))
        assertEquals(Position.OUTSIDE, square.position(south.copy(reachMetres = Math.nextDown(edgeDistance))))
        assertEquals(0.0, square.metresToBorder(Place(23.0, 72.5)), 0.0)
    }

    @Test
    fun startCornerAndDirectionDoNotMatter() {
        val corners = listOf(72.5 to 23.0, 72.625 to 23.0, 72.625 to 23.125, 72.5 to 23.125)
        val places =
            listOf(
                Place(23.0625, 72.49),
                Place(23.0625, 72.63),
                Place(22.99, 72.55),
                Place(23.13, 72.55),
                Place(23.0, 72.5625),
                Place(23.125, 72.5625),
                middle,
            )
        for (order in listOf(corners, corners.reversed())) {
            for (first in 0..3) {
                val ring = (0..4).flatMap { order[(first + it) % 4].toList() }.toDoubleArray()
                for (place in places) {
                    assertEquals(square.metresToBorder(place), Shape(listOf(ring)).metresToBorder(place), 1e-6)
                    assertEquals(square.holds(place), Shape(listOf(ring)).holds(place))
                }
            }
        }
    }

    @Test
    fun invalidLocationsAndAccuracyFailEvenForAnInsidePoint() {
        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) { square.position(middle.copy(lat = bad)) }
            assertThrows(IllegalArgumentException::class.java) { square.position(middle.copy(lon = bad)) }
            assertThrows(IllegalArgumentException::class.java) { square.position(middle.copy(reachMetres = bad)) }
        }
        val error =
            assertThrows(IllegalArgumentException::class.java) {
                square.position(middle.copy(reachMetres = -1.0))
            }
        val message = requireNotNull(error.message)
        assertTrue(middle.lat.toString() !in message && middle.lon.toString() !in message)
        assertEquals(Position.INSIDE, square.position(middle.copy(reachMetres = Double.MAX_VALUE)))
    }

    @Test
    fun overflowAndBrokenRingsCannotBecomeOutside() {
        assertThrows(IllegalArgumentException::class.java) { square.position(middle.copy(lon = Double.MAX_VALUE)) }
        assertThrows(IllegalArgumentException::class.java) { square.position(middle.copy(lat = -Double.MAX_VALUE)) }
        val enormous = doubleArrayOf(-1e160, -1e160, 1e160, -1e160, 1e160, 1e160, -1e160, -1e160)
        assertThrows(IllegalArgumentException::class.java) { Shape(listOf(enormous)).position(Place(0.0, 0.0)) }

        val ring = square.rings.single()
        val nonFinite = ring.copyOf().apply { this[2] = Double.NaN }
        val open = ring.copyOf().apply { this[lastIndex] += 1 }
        val outside = middle.copy(lon = 72.4)
        val invalidRings =
            listOf(
                emptyList(),
                listOf(doubleArrayOf()),
                listOf(ring, doubleArrayOf()),
                listOf(nonFinite),
                listOf(open),
            )
        for (rings in invalidRings) {
            assertThrows(IllegalArgumentException::class.java) { Shape(rings).position(outside) }
        }
    }

    @Test
    fun orientationResolvesRoundedZeroOverflowAndUnderflow() {
        val up = Math.nextUp(1.0)
        val down = Math.nextDown(1.0)
        assertEquals(-1, orientationSign(up, 1.0, 1.0, down))
        assertEquals(1, orientationSign(1.0, down, up, 1.0))
        assertEquals(0, orientationSign(up, up, down, down))
        assertEquals(-1, orientationSign(1e200, 1e200, 1e200, Math.nextUp(1e200)))
        assertEquals(1, orientationSign(1e-200, 1e-200, Math.nextUp(1e-200), 1e-200))
    }

    @Test
    fun randomOrientationMatchesExactProducts() {
        val random = Random(2873)
        repeat(2_000) {
            val u = random.nextDouble(-1.0, 1.0)
            val v = random.nextDouble(-1.0, 1.0)
            exactOrientationAgrees(u, v, random.nextDouble(-1.0, 1.0), random.nextDouble(-1.0, 1.0))
            val scale = Math.scalb(1.0, random.nextInt(-500, 501))
            exactOrientationAgrees(u, v, u * scale, Math.nextUp(v * scale))
            exactOrientationAgrees(u * scale, v * scale, Math.nextDown(u * scale), v * scale)
        }
    }

    @Test(timeout = 8_000)
    fun checksFiveHundredZonesAgainstFiveHundredPoints() {
        val zones = List(500) { squareAt(72.5 + it / 10_000.0) }
        val points =
            List(500) { index ->
                when (index % 5) {
                    0 -> middle
                    1 -> Place(23.0625, 72.49, 10_000.0)
                    else -> Place(23.0625, 72.49)
                }
            }
        val counts = IntArray(Position.entries.size)
        for (zone in zones) {
            for (point in points) {
                counts[zone.position(point).ordinal]++
            }
        }
        assertEquals(50_000, counts[Position.INSIDE.ordinal])
        assertEquals(50_000, counts[Position.MAYBE.ordinal])
        assertEquals(150_000, counts[Position.OUTSIDE.ordinal])
    }

    private fun exactOrientationAgrees(
        u1: Double,
        v1: Double,
        u2: Double,
        v2: Double,
    ) {
        val expected = BigDecimal(v1).multiply(BigDecimal(u2)).subtract(BigDecimal(v2).multiply(BigDecimal(u1)))
        assertEquals(expected.signum(), orientationSign(u1, v1, u2, v2))
    }

    private fun squareAt(west: Double): Shape {
        val east = west + 0.125
        return Shape(listOf(doubleArrayOf(west, 23.0, east, 23.0, east, 23.125, west, 23.125, west, 23.0)))
    }

    @Test
    fun `an outline remembers only the last place, and asks again about any other`() {
        val shape = Shape(listOf(Samples.square(72.5, 23.0, 0.125)))
        val inside = Place(23.0625, 72.5625)
        val near = Place(23.0625, 72.626)
        val far = Place(23.0625, 72.9)
        repeat(2) {
            assertEquals(Position.INSIDE, shape.position(inside))
            assertEquals(Position.OUTSIDE, shape.position(near))
            assertEquals(
                "another accuracy at the same place",
                Position.MAYBE,
                shape.position(near.copy(reachMetres = 200.0)),
            )
            assertEquals(Position.OUTSIDE, shape.position(far.copy(reachMetres = 200.0)))
            assertTrue(shape.metresToBorder(near) < 200 && shape.metresToBorder(far) > 20_000)
        }
        val before = shape.metresToBorder(far)
        shape.rings[0].fill(0.0)
        assertEquals("nothing is worked out again for the same place", before, shape.metresToBorder(far), 0.0)
        assertTrue(shape.metresToBorder(near) > 1_000_000)
    }
}
