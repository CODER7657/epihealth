package io.github.coder7657.epihealth

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaceTest {
    private val pace = Pace()
    private var time = 1L

    private fun frames(
        count: Int,
        millis: Long,
    ) = repeat(count) {
        time += millis * 1_000_000
        pace.add(time)
    }

    @Test
    fun `a smooth phone keeps its pictures, also with a hiccup`() {
        frames(600, 16)
        frames(1, 700)
        frames(600, 16)
        frames(300, 33)
        assertFalse(pace.isSlow)
    }

    @Test
    fun `slow for two seconds is too slow, and it stays so`() {
        frames(20, 90)
        assertFalse(pace.isSlow)
        frames(4, 90)
        assertTrue(pace.isSlow)
        frames(600, 16)
        assertTrue(pace.isSlow)
    }

    @Test
    fun `a break of some seconds in the middle of a turn doesn't count`() {
        for (seconds in listOf(2L, 5L, 3_600L)) {
            frames(5, 16)
            frames(1, seconds * 1_000)
            frames(5, 16)
            assertFalse("$seconds", pace.isSlow)
        }
    }

    @Test
    fun `a dial that goes away between two frames leaves nothing to count`() {
        val clock = BroadcastFrameClock()
        repeat(20) {
            val turning = CoroutineScope(Dispatchers.Unconfined + clock).launch { pace.measure() }
            time += 500_000_000
            clock.sendFrame(time)
            turning.cancel()
        }
        assertFalse(pace.isSlow)
    }

    @Test
    fun `it measures the frames of a turn`() {
        val clock = BroadcastFrameClock()
        repeat(50) {
            CoroutineScope(Dispatchers.Unconfined + clock).launch { pace.measure() }
            repeat(2) {
                time += 90_000_000
                clock.sendFrame(time)
            }
        }
        assertTrue(pace.isSlow)
    }

    @Test
    fun `the time while the dial rests doesn't count`() {
        repeat(50) {
            frames(1, 60_000)
            pace.rest()
        }
        assertFalse(pace.isSlow)
    }
}
