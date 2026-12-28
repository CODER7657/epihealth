package io.github.coder7657.epihealth

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val TEN_PAST_TWO = 14 + 1 / 6.0

class DialStateTest {
    private val clock = BroadcastFrameClock()
    private var time = 0L
    private var clicks = 0
    private val dial = dialAt(14.0)

    private fun dialAt(now: Double) =
        DialState().apply {
            follow(now, 23)
            onHour = { clicks++ }
        }

    private class Speed(
        override val scaleFactor: Float,
    ) : MotionDurationScale

    private fun scope(speed: Float = 1f) = CoroutineScope(Dispatchers.Unconfined + clock + Job() + Speed(speed))

    private val scope = scope()

    @After
    fun stop() = scope.cancel()

    private fun frames(
        count: Int,
        onFrame: () -> Unit = {},
    ) = repeat(count) {
        time += 16_000_000
        clock.sendFrame(time)
        onFrame()
    }

    @Test
    fun `wherever the finger lets go, it rests on a full hour or on now`() {
        for (now in listOf(0.0, 9 + 1 / 12.0, 14.0, TEN_PAST_TWO, 14 + 11 / 12.0, 22.5)) {
            for (start in listOf(0.0, 3.0, 24.0)) {
                for (way in listOf(-7.3, -1.02, -0.4, -0.01, 0.01, 0.4, 0.6, 1.02, 5.5)) {
                    for (speed in listOf(-20.0, -14.0, -3.0, -0.5, -0.1, 0.0, 0.1, 0.5, 3.0, 14.0, 20.0)) {
                        val dial = dialAt(now)
                        dial.turn(start)
                        dial.turn(way)
                        dial.release(scope, speed)
                        frames(200) { assertTrue(dial.hour in now..23.0) }
                        val said = "now $now, $start, $way, $speed: ${dial.hour}"
                        assertFalse(said, dial.isMoving)
                        val chosen = dial.chosen
                        if (chosen == null) {
                            assertEquals(said, now, dial.hour, 0.0)
                        } else {
                            assertTrue(said, chosen % 1 == 0.0 && chosen > now && chosen <= 23)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `it settles to the nearest hour, shortly and without going past it`() {
        for ((way, rest) in mapOf(2.4 to 16.0, 2.6 to 17.0)) {
            val dial = dialAt(14.0)
            dial.turn(way)
            val before = dial.hour
            dial.release(scope, 0.0)
            assertTrue(dial.isMoving)
            var last = before
            frames(30) {
                assertTrue("$last ${dial.hour}", (dial.hour - last) * (rest - before) >= -1e-6)
                assertTrue("past it: ${dial.hour}", (rest - dial.hour) * (rest - before) >= -1e-6)
                last = dial.hour
            }
            assertEquals("after half a second", rest, dial.hour, 0.0)
            assertFalse(dial.isMoving)
        }
    }

    @Test
    fun `it snaps firmly into the hour`() {
        dial.turn(1.4)
        assertTrue("${dial.hour}", dial.hour in 15.2..15.4)
        dial.release(scope, 0.0)
        frames(10)
        assertEquals("nearly there after 0.16 seconds", 15.0, dial.hour, 0.02)
    }

    @Test
    fun `a small push hardly moves it, and it falls back without a click`() {
        repeat(30) { dial.turn(0.01) }
        assertTrue("the hour holds it: ${dial.hour}", dial.hour in 14.05..14.15)
        dial.release(scope, 0.0)
        frames(60)
        assertNull(dial.chosen)
        assertEquals(0, clicks)
    }

    @Test
    fun `now lies between two hours and is a place to rest`() {
        val dial = dialAt(TEN_PAST_TWO)
        dial.turn(0.3)
        dial.release(scope, 0.0)
        frames(60)
        assertNull(dial.chosen)
        assertEquals(TEN_PAST_TWO, dial.hour, 0.0)
        dial.turn(0.5)
        dial.release(scope, 0.0)
        frames(60)
        assertEquals(15.0, dial.hour, 0.0)
    }

    @Test
    fun `never before now, never after the last hour, and nonsense changes nothing`() {
        dial.turn(-30.0)
        assertEquals(14.0, dial.hour, 0.0)
        dial.release(scope, -9.0)
        frames(200)
        assertNull("back at now, the time goes on", dial.chosen)
        dial.turn(100.0)
        assertEquals(23.0, dial.hour, 0.0)
        listOf(Double.NaN, Double.POSITIVE_INFINITY).forEach {
            dial.turn(it)
            dial.release(scope, it)
        }
        frames(60)
        assertEquals(23.0, dial.hour, 0.0)
        assertFalse(dial.isMoving)
    }

    @Test
    fun `runs on after a fast turn, smoothly, and rests on an hour`() {
        dial.turn(1.0)
        dial.release(scope, 8.0)
        var last = dial.hour
        frames(150) {
            assertTrue("$last ${dial.hour}", dial.hour >= last - 1e-6 && dial.hour - last < 0.2)
            last = dial.hour
        }
        assertFalse(dial.isMoving)
        assertEquals(17.0, dial.hour, 0.0)
    }

    /** What the first person who tried it saw: from 2 pm, one strong swipe over the whole phone ends at 10 pm. */
    @Test
    fun `one swipe over the phone goes 8 hours`() {
        dial.turn(4.95)
        dial.release(scope, 14.0)
        frames(200)
        assertEquals(22.0, dial.hour, 0.0)
    }

    @Test
    fun `at the end it rests, however fast it was`() {
        dial.turn(100.0)
        dial.release(scope, 14.0)
        frames(60)
        assertFalse(dial.isMoving)
        assertEquals(23.0, dial.hour, 0.0)
    }

    @Test
    fun `a finger stops it on its way, and the ring doesn't jump`() {
        dial.turn(1.0)
        dial.release(scope, 8.0)
        frames(5)
        val before = dial.hour
        dial.grab()
        assertFalse(dial.isMoving)
        dial.turn(0.0)
        assertTrue("$before ${dial.hour}", kotlin.math.abs(dial.hour - before) < 0.5)
        dial.release(scope, 0.0)
        frames(60)
        assertEquals(0.0, dial.hour % 1, 0.0)
    }

    @Test
    fun `back to now, also when the time went on, and without a click`() {
        dial.goTo(5)
        clicks = 0
        dial.backToNow(scope)
        frames(3)
        assertTrue(dial.hour in 14.0..19.0)
        dial.follow(14.25, 23)
        frames(300)
        assertNull(dial.chosen)
        assertEquals(14.25, dial.hour, 0.0)
        assertEquals(0, clicks)
    }

    @Test
    fun `without animations it goes straight to the hour`() {
        val still = scope(0f)
        dial.turn(1.3)
        dial.release(still, 10.0)
        frames(2)
        assertEquals(15.0, dial.hour, 0.0)
        assertFalse(dial.isMoving)
        assertEquals("one click for one hour", 1, clicks)
        dial.backToNow(still)
        frames(2)
        assertNull(dial.chosen)
        still.cancel()
    }

    @Test
    fun `the phone is turned in the middle, and it stands on an hour without a click`() {
        val closing = scope()
        dial.turn(1.0)
        dial.release(closing, 8.0)
        frames(5)
        val before = clicks
        closing.cancel()
        assertFalse(dial.isMoving)
        assertEquals(0.0, dial.hour % 1, 0.0)
        assertEquals(before, clicks)
        dial.turn(0.4)
        dial.release(closing, 0.0) // the page is gone already
        assertFalse(dial.isMoving)
        assertEquals(0.0, dial.hour % 1, 0.0)
        assertEquals(before, clicks)
    }

    @Test
    fun `a time that has passed becomes now, and a new day starts at now`() {
        dial.set(15.0)
        dial.follow(14.5, 23)
        assertEquals(15.0, dial.hour, 0.0)
        dial.follow(15.0, 23)
        assertNull("the button is about now again", dial.chosen)
        dial.set(16.0)
        dial.follow(16.5, 23)
        assertNull(dial.chosen)
        assertEquals(16.5, dial.hour, 0.0)
        dial.set(23.0)
        dial.follow(0.0, 23)
        assertNull(dial.chosen)
    }

    @Test
    fun `at midnight the dial stays on the same moment, also under a finger`() {
        val dial = DialState().apply { follow(23 + 11 / 12.0, 47) }
        dial.goTo(10)
        assertEquals("9 am tomorrow", 33.0, dial.hour, 0.0)
        dial.follow(0.0, 24)
        assertEquals("is 9 am today", 9.0, dial.hour, 0.0)
        dial.follow(23.9, 47)
        dial.turn(8.4)
        val before = dial.hour
        dial.onHour = { clicks++ }
        dial.follow(0.0, 24)
        assertEquals(before - 24, dial.hour, 1e-6)
        assertTrue(dial.isMoving)
        dial.release(scope, 0.0)
        frames(60)
        assertEquals(8.0, dial.hour, 0.0)
        assertEquals("8 has clicked before midnight already", 0, clicks)
    }

    @Test
    fun `tomorrow goes away while the dial runs there, and it clicks for no hour that is gone`() {
        val dial = DialState().apply { follow(14.0, 38) }
        dial.turn(8.8)
        dial.onHour = { clicks++ }
        dial.release(scope, 14.0)
        frames(3)
        assertTrue(dial.isMoving)
        dial.follow(14.0, 23)
        frames(120)
        assertEquals(23.0, dial.hour, 0.0)
        assertEquals(1, clicks)
    }

    @Test
    fun `a full circle, one hour at a time`() {
        val dial =
            DialState().apply {
                follow(TEN_PAST_TWO, 38)
                onHour = { clicks++ }
            }
        repeat(30) { dial.goTo(dial.stop + 1) }
        assertEquals("2 pm tomorrow", 38.0, dial.hour, 0.0)
        assertEquals(24, clicks)
        dial.follow(TEN_PAST_TWO, 23)
        assertEquals("an answer without tomorrow", 23.0, dial.hour, 0.0)
    }

    @Test
    fun `a finger that rests on a time that passes keeps the dial`() {
        dial.turn(1.0)
        dial.follow(15.5, 23)
        assertEquals(15.5, dial.hour, 0.0)
        dial.turn(1.0)
        assertTrue(dial.hour in 16.4..16.6)
    }

    @Test
    fun `a key or a screen reader goes from hour to hour, with one click each`() {
        val dial = dialAt(TEN_PAST_TWO)
        for (hour in 15..23) {
            dial.goTo(dial.stop + 1)
            assertEquals(hour.toDouble(), dial.hour, 0.0)
        }
        assertEquals(9, clicks)
        dial.goTo(dial.stop + 1)
        assertEquals("the end", 23.0, dial.hour, 0.0)
        assertEquals(9, clicks)
        repeat(20) { dial.goTo(dial.stop - 1) }
        assertNull(dial.chosen)
        assertEquals("eight hours back, and now is no hour", 17, clicks)
    }

    @Test
    fun `one click for each hour that passes, both ways`() {
        repeat(300) { dial.turn(0.01) }
        assertEquals("15, 16, 17", 3, clicks)
        repeat(300) { dial.turn(-0.01) }
        assertEquals("16, 15, 14", 6, clicks)
    }

    @Test
    fun `it clicks when the hour stands at the mark, not when it leaves`() {
        val at = mutableListOf<Double>()
        dial.onHour = { at += dial.hour }
        repeat(400) { dial.turn(0.005) }
        repeat(400) { dial.turn(-0.005) }
        val hours = listOf(15.0, 16.0, 15.0, 14.0)
        assertEquals(hours.size, at.size)
        for ((hour, clicked) in hours.zip(at)) assertEquals(hour, clicked, 0.04)
    }

    @Test
    fun `a finger that trembles on an hour doesn't rattle`() {
        dial.turn(1.0)
        assertEquals(1, clicks)
        repeat(50) {
            dial.turn(-0.12)
            dial.turn(0.12)
        }
        assertEquals(1, clicks)
        dial.release(scope, 0.0)
        frames(60)
        dial.turn(0.05)
        dial.turn(-0.1)
        assertEquals("also after it let go", 1, clicks)
    }

    @Test
    fun `it settles into an hour with one click`() {
        dial.turn(0.7)
        assertEquals(0, clicks)
        dial.release(scope, 0.0)
        frames(60)
        assertEquals(15.0, dial.hour, 0.0)
        assertEquals(1, clicks)
    }

    @Test
    fun `no click for the start, new data, a reset or time that goes by`() {
        dial.follow(14.5, 23)
        dial.follow(15.5, 23)
        dial.goTo(3)
        clicks = 0
        dial.follow(17.5, 23)
        dial.follow(18.5, 20)
        dial.reset()
        dial.follow(9.0, 23)
        assertEquals(0, clicks)
    }
}
