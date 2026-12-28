package io.github.coder7657.epihealth.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class StopsTest {
    @Test
    fun `now is a stop of its own, and then every full hour`() {
        val stops = Stops(14 + 1 / 6.0, 23)
        assertEquals(9, stops.count)
        assertEquals(listOf(14 + 1 / 6.0, 15.0, 16.0), List(3, stops::at))
        assertEquals(23.0, stops.end, 0.0)
        assertEquals("nothing after the last", 23.0, stops.at(99), 0.0)
        assertEquals("nothing before now", 14 + 1 / 6.0, stops.at(-5), 0.0)
        assertEquals("at a full hour, now is that hour", listOf(14.0, 15.0), List(2, Stops(14.0, 23)::at))
    }

    @Test
    fun `every hour has its nearest stop`() {
        val stops = Stops(14 + 1 / 6.0, 23)
        val cases = mapOf(0.0 to 0, 14.2 to 0, 14.57 to 0, 14.6 to 1, 15.4 to 1, 15.5 to 2, 22.6 to 9, 99.0 to 9)
        for ((hour, stop) in cases) assertEquals("$hour", stop, stops.nearest(hour))
        assertEquals("five minutes before the hour", 1, Stops(14 + 11 / 12.0, 23).nearest(14.97))
    }

    @Test
    fun `in the last hour only now is left`() {
        val stops = Stops(23.5, 23)
        assertEquals(0, stops.count)
        assertEquals(23.5, stops.end, 0.0)
        for (hour in listOf(0.0, 23.5, 30.0)) {
            assertEquals(0, stops.nearest(hour))
            assertEquals(23.5, stops.pulled(hour), 0.0)
            assertEquals(23.5, stops.unpulled(hour), 0.0)
        }
    }

    /** The finger must never feel that the ring jumps, turns back or gets lost. */
    @Test
    fun `the pull is smooth, never turns back and stays near the finger`() {
        for (now in listOf(0.0, 9 + 1 / 12.0, 14 + 1 / 6.0, 14 + 11 / 12.0, 22.5)) {
            val stops = Stops(now, 23)
            var last = stops.pulled(now)
            assertEquals(now, last, 1e-9)
            for (step in 1..((23 - now) * 1000).toInt()) {
                val finger = now + step / 1000.0
                val ring = stops.pulled(finger)
                assertTrue("$now $finger", ring >= last && ring - last < 0.0025)
                assertTrue("$now $finger: $ring", abs(ring - finger) < 0.18)
                assertEquals("$now $finger", ring, stops.pulled(stops.unpulled(ring)), 1e-6)
                last = ring
            }
        }
    }

    @Test
    fun `it takes effort to leave an hour, and then the ring falls into the next one`() {
        val stops = Stops(14.0, 38)
        for (hour in listOf(14.0, 20.0, 23.0, 24.0, 37.0)) {
            assertTrue("it holds", stops.pulled(hour + 0.2) < hour + 0.06)
            assertEquals("the middle is the top of the hill", hour + 0.5, stops.pulled(hour + 0.5), 1e-9)
            assertTrue("it falls", stops.pulled(hour + 0.8) > hour + 0.94)
        }
        val back = stops.pulled(20.0 - 0.2)
        assertTrue("the same on the way back: $back", back > 20 - 0.06)
    }

    @Test
    fun `a full circle needs no more way of the finger than without stops`() {
        for (now in listOf(0.0, 14 + 1 / 6.0, 23.9)) {
            val stops = Stops(now, now.toInt() + 24)
            assertEquals(stops.end, stops.pulled(stops.end), 0.0)
            for (hour in now.toInt() + 1..now.toInt() + 24) assertEquals(hour.toDouble(), stops.pulled(hour + 0.0), 0.0)
        }
    }
}
