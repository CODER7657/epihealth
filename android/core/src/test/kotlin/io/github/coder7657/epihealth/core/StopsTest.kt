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
                assertTrue("$now $finger", ring >= last && ring - last < 0.0018)
                assertTrue("$now $finger: $ring", abs(ring - finger) < 0.1)
                assertEquals("$now $finger", ring, stops.pulled(stops.unpulled(ring)), 1e-6)
                last = ring
            }
        }
        assertTrue("it lingers at a stop", Stops(14.0, 23).pulled(15.1) < 15.05)
    }
}
