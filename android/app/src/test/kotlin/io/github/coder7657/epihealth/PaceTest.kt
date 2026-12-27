package io.github.coder7657.epihealth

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
    fun `the time while the dial rests doesn't count`() {
        repeat(50) {
            frames(1, 60_000)
            pace.rest()
        }
        assertFalse(pace.isSlow)
    }
}
