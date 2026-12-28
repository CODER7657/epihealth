package io.github.coder7657.epihealth.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class DialTest {
    /** These points were measured on the blank ring of the pictures. */
    @Test
    fun `the ring lies on the ring of the pictures`() {
        listOf(
            listOf(0.0, 0.0, 390.000, 1372.989),
            listOf(0.0, 1.0, 390.000, 1251.517),
            listOf(0.5, 0.0, 684.320, 1341.921),
            listOf(0.5, 0.8, 614.016, 1253.092),
            listOf(1.0, 1.0, 736.843, 1180.806),
            listOf(-1.0, 0.3, -51.830, 1238.525),
        ).forEach { (angle, depth, x, y) ->
            assertEquals(x, Ring.x(angle, depth), 0.001)
            assertEquals(y, Ring.y(angle, depth), 0.001)
        }
    }

    @Test
    fun `the ring stays under the finger`() {
        for (from in 60..720 step 20) {
            for (to in listOf(90.0, 390.0, 700.0)) {
                val angle = Ring.angleAt(from.toDouble()) - Ring.hoursBetween(from.toDouble(), to) * Ring.HOUR
                assertEquals("$from to $to", to, Ring.x(angle, 0.5), 0.6)
            }
        }
        assertTrue(Ring.hoursBetween(600.0, 300.0) > 0) // to the left is later
    }

    @Test
    fun `a finger beyond the edge turns no further`() {
        assertTrue(Ring.hoursBetween(1e9, -1e9) in 9.0..10.0)
    }

    @Test
    fun `runs cover the whole day once`() {
        val random = Random(3)
        repeat(300) {
            val bands = List(24) { Band.entries.random(random) }
            val runs = bands.runs()
            assertEquals(bands, runs.flatMap { run -> List(run.to - run.from) { run.band } })
            assertEquals(runs.map { it.from }, listOf(0) + runs.dropLast(1).map { it.to })
            assertTrue(runs.zipWithNext().all { (one, next) -> one.band != next.band })
        }
        assertEquals(emptyList<Run>(), emptyList<Band>().runs())
    }

    @Test
    fun `midnight begins a new run`() {
        val runs = (List(24) { Band.BELOW } + List(10) { Band.BELOW } + Band.DANGER).runs()
        assertEquals(listOf(0 to 24, 24 to 34, 34 to 35), runs.map { it.from to it.to })
        assertEquals(listOf(false, true, true), runs.map { it.isTomorrow })
    }

    @Test
    fun `there is a picture for every minute, also at night`() {
        val positions = (0 until 24 * 60).map { Pictures.positionAt(it / 60.0) }
        assertTrue(positions.all { it >= 0 && it < Pictures.COUNT })
        // Just before midnight the last picture has become the first.
        val back = positions.zipWithNext().filter { (one, next) -> next < one }
        assertTrue("$back", back.size == 1 && back.single().let { (one, next) -> one > 51.95 && next == 0.0 })
        assertEquals(0.0, Pictures.positionAt(2.0), 0.0)
        assertEquals(27.0, Pictures.positionAt(14.0), 0.0)
        assertEquals(27.0, Pictures.positionAt(14.005), 0.0)
        assertEquals(27.5, Pictures.positionAt(14 + 1 / 6.0), 1e-9)
        assertEquals("the last hour rests on one picture", 51.0, Pictures.positionAt(23.0), 0.0)
        assertEquals(51.5, Pictures.positionAt(23.5), 1e-9)
        for (hour in listOf(0.0, 9.3, 14.0, 23.5)) {
            assertEquals("tomorrow is like today", Pictures.positionAt(hour), Pictures.positionAt(hour + 24), 1e-6)
        }
        assertEquals(
            listOf(1, 1, 2, 26),
            listOf(51 to 0, 0 to 51, 50 to 0, 0 to 26).map { (a, b) ->
                Pictures.between(a, b)
            },
        )
    }

    @Test
    fun `night comes and goes`() {
        assertEquals(listOf(1.0, 1.0, 0.0, 0.0, 0.0, 1.0), listOf(0.0, 5.0, 6.2, 12.0, 18.3, 20.0).map(::nightness))
        assertTrue(nightness(19.0) in 0.1..0.9)
    }
}
