package io.github.coder7657.epihealth

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.MotionDurationScale
import io.github.coder7657.epihealth.core.LAST_HOUR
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
import kotlin.math.round

class DialStateTest {
    private val clock = BroadcastFrameClock()
    private var time = 0L
    private val dial = DialState().apply { follow(14.0) }

    private class Speed(
        override val scaleFactor: Float,
    ) : MotionDurationScale

    private fun scope(speed: Float = 1f) = CoroutineScope(Dispatchers.Unconfined + clock + Job() + Speed(speed))

    private val scope = scope()

    @After
    fun stop() = scope.cancel()

    private fun frames(count: Int) =
        repeat(count) {
            time += 16_000_000
            clock.sendFrame(time)
        }

    @Test
    fun `stops at a full 5 minutes when the finger goes`() {
        dial.turn(2.519)
        assertTrue(dial.isMoving)
        dial.release(scope, 0.0)
        assertEquals(16.5, dial.hour, 1e-9)
        assertFalse(dial.isMoving)
    }

    @Test
    fun `never before now, never tomorrow, and nonsense changes nothing`() {
        dial.turn(-30.0)
        assertEquals(14.0, dial.hour, 0.0)
        dial.release(scope, -9.0)
        frames(200)
        assertNull("back at now, the time goes on", dial.chosen)
        dial.turn(100.0)
        assertEquals(LAST_HOUR, dial.hour, 0.0)
        listOf(Double.NaN, Double.POSITIVE_INFINITY).forEach {
            dial.turn(it)
            dial.set(it)
            dial.release(scope, it)
        }
        assertEquals(LAST_HOUR, dial.hour, 1e-9)
        assertFalse(dial.isMoving)
    }

    @Test
    fun `runs on after a fast turn, and rests`() {
        dial.turn(1.0)
        dial.release(scope, 8.0)
        frames(10)
        assertTrue(dial.isMoving)
        assertTrue(dial.hour > 15.2)
        frames(400)
        assertFalse(dial.isMoving)
        assertTrue(dial.hour in 16.0..18.0)
        assertEquals(round(dial.hour * 12), dial.hour * 12, 1e-6)
    }

    @Test
    fun `at the end of the day it rests at once, however fast it was`() {
        dial.turn(100.0)
        dial.release(scope, 14.0)
        frames(5)
        assertFalse(dial.isMoving)
    }

    @Test
    fun `a finger stops it on its way`() {
        dial.turn(1.0)
        dial.release(scope, 8.0)
        frames(5)
        dial.grab()
        val hour = dial.hour
        frames(50)
        assertEquals(hour, dial.hour, 0.0)
        assertFalse(dial.isMoving)
    }

    @Test
    fun `back to now, also when the time went on`() {
        dial.turn(5.0)
        dial.release(scope, 0.0)
        dial.backToNow(scope)
        frames(3)
        assertTrue(dial.hour in 14.0..19.0)
        dial.follow(14.25)
        frames(300)
        assertNull(dial.chosen)
        assertEquals(14.25, dial.hour, 0.0)
    }

    @Test
    fun `without animations it goes at once`() {
        val still = scope(0f)
        dial.turn(1.0)
        dial.release(still, 10.0)
        frames(1)
        assertEquals(15.0, dial.hour, 1e-9)
        dial.backToNow(still)
        frames(2)
        assertNull(dial.chosen)
        still.cancel()
    }

    @Test
    fun `turned away or closed in the middle, it still stands at a full step`() {
        val closing = scope()
        dial.turn(1.0)
        dial.release(closing, 8.0)
        frames(5)
        closing.cancel()
        assertFalse(dial.isMoving)
        assertEquals(round(dial.hour * 12), dial.hour * 12, 1e-6)
    }

    @Test
    fun `a time that has passed becomes now, and a new day starts at now`() {
        dial.set(15.0)
        dial.follow(14.5)
        assertEquals(15.0, dial.hour, 0.0)
        dial.follow(15.0)
        assertNull("the button is about now again", dial.chosen)
        dial.set(15.5)
        dial.follow(16.0)
        assertNull(dial.chosen)
        assertEquals(16.0, dial.hour, 0.0)
        dial.set(LAST_HOUR)
        dial.follow(0.0)
        assertNull(dial.chosen)
    }

    @Test
    fun `a finger that rests on a time that passes keeps the dial`() {
        dial.turn(1.0)
        dial.follow(15.5)
        assertEquals(15.5, dial.hour, 0.0)
        dial.turn(1.0)
        assertEquals(16.5, dial.hour, 1e-9)
    }

    @Test
    fun `a key or a screen reader always moves it by a step`() {
        dial.set(14.001)
        assertEquals(14 + 1 / 12.0, dial.hour, 1e-9)
        dial.set(14.08)
        assertNull(dial.chosen)
        dial.set(99.0)
        assertEquals(LAST_HOUR, dial.hour, 1e-9)
        dial.follow(LAST_HOUR)
        dial.set(LAST_HOUR + 1)
        assertNull(dial.chosen)
    }
}
