package io.github.coder7657.epihealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DialClicksTest {
    private var time = 1_000L
    private var isOn = true
    private var sounds = 0
    private var taps = 0
    private val clicks = DialClicks({ isOn }, { time }) { sounds++ }

    private fun click(after: Long = 0) {
        time += after
        clicks.click { taps++ }
    }

    @Test
    fun `a sound and a tap together`() {
        repeat(5) { click(after = 200) }
        assertEquals(5 to 5, sounds to taps)
    }

    @Test
    fun `a fast turn doesn't rattle`() {
        repeat(100) { click(after = 10) }
        assertTrue("$sounds in a second", sounds in 8..12)
        assertEquals(sounds, taps)
    }

    @Test
    fun `switched off there is neither, and switched on it works at once`() {
        isOn = false
        repeat(3) { click(after = 200) }
        assertEquals(0 to 0, sounds to taps)
        isOn = true
        click()
        assertEquals(1 to 1, sounds to taps)
    }
}
