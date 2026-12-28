package io.github.coder7657.epihealth

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.CoroutineContext

private const val FRAME_MS = 16

class OpeningTest {
    private val clock = BroadcastFrameClock()
    private val scope = CoroutineScope(Dispatchers.Unconfined + clock + Job())
    private var time = 0
    private var clicks = 0
    private var hasPicture = true
    private var now: Double? = 14 + 1 / 6.0

    @After
    fun stop() = scope.cancel()

    private fun play(opening: Opening = Opening().apply { prepare() }): Opening {
        scope.launch { opening.play({ hasPicture }, { now }) { clicks++ } }
        clock.sendFrame(0)
        return opening
    }

    private fun frame() {
        time += FRAME_MS
        clock.sendFrame(time * 1_000_000L)
    }

    /** How long it runs, in milliseconds. */
    private fun Opening.untilOver(onFrame: () -> Unit = {}): Int {
        while (isRunning && time < 5_000) {
            onFrame()
            frame()
        }
        return time
    }

    @Test
    fun `the glass comes, the kite rises, and the ring turns once and clicks into now`() {
        val opening = play()
        assertEquals(0f, opening.dome, 0f)
        var last = 24.0
        var clickedAt = 0.0
        val length =
            opening.untilOver {
                val left = opening.turn(now!!)
                if (time > 350) assertTrue("$time: never back", left <= last + 1e-9 && left >= 0)
                last = left
                if (clicks == 1 && clickedAt == 0.0) clickedAt = left + 1e-9
            }
        assertTrue("$length", length in 1_200..1_216)
        assertEquals(1, clicks)
        assertTrue("the click comes when the ring is there: $clickedAt", clickedAt > 0 && clickedAt < 0.03)
        assertEquals(1f, opening.dome, 0f)
        assertEquals(1f, opening.rise, 0f)
        assertEquals(0.0, opening.turn(now!!), 0.0)
        assertTrue("the glass stays until there is an answer", opening.isShown)
        assertEquals(1f, opening.kite, 0f)
        repeat(25) { frame() }
        assertEquals("the kite of the opening is gone", 0f, opening.kite, 0f)
        play(opening)
        repeat(100) { frame() }
        assertEquals("only once", 1, clicks)
        assertFalse(opening.isRunning)
    }

    @Test
    fun `without a fresh start nothing plays`() {
        val opening = play(Opening())
        repeat(100) { frame() }
        assertFalse(opening.isRunning || opening.isShown)
        assertEquals(listOf(1f, 1f, 0f), opening.run { listOf(dome, rise, kite) })
        assertEquals(0, clicks)
    }

    @Test
    fun `it is never longer than a second and a half, whenever the time comes`() {
        for (comes in listOf(0, 100, 400, 760, 820, 1_100, null)) {
            time = 0
            clicks = 0
            now = null
            val opening = play()
            val length = opening.untilOver { if (comes != null && time >= comes) now = 9.0 }
            assertTrue("$comes: $length", length in 1_200..1_516)
            val isInTime = comes != null && comes <= 760
            assertEquals("$comes: a click only after a turn", if (isInTime) 1 else 0, clicks)
        }
    }

    @Test
    fun `the glass comes in with its picture, however late that is, and it is never longer`() {
        for (comes in listOf(0, 200, 500, 700, 1_000, null)) {
            time = 0
            clicks = 0
            hasPicture = false
            val opening = play()
            var before = 0f
            val length =
                opening.untilOver {
                    if (time <= (comes ?: 1_050)) assertEquals("$comes: not without it", 0f, opening.dome, 0f)
                    assertTrue("$comes $time: it comes slowly", opening.dome - before < 0.1f)
                    before = opening.dome
                    if (comes != null && time >= comes) hasPicture = true
                }
            assertTrue("$comes: $length", length in 1_200..1_516)
            if (comes != null) assertTrue("$comes: it was there at the end", before > 0.9f)
            val isInTime = comes != null && comes <= 500
            assertEquals("$comes: a click only after a turn that was seen", if (isInTime) 1 else 0, clicks)
        }
    }

    @Test
    fun `a slow frame doesn't show the glass before its picture`() {
        // As on a phone: a frame is drawn before anything that waited for it goes on.
        val later = ArrayDeque<Runnable>()
        val phone =
            object : CoroutineDispatcher() {
                override fun dispatch(
                    context: CoroutineContext,
                    block: Runnable,
                ) {
                    later += block
                }
            }
        val goOn = { while (later.isNotEmpty()) later.removeFirst().run() }
        hasPicture = false
        val opening = Opening().apply { prepare() }
        scope.launch(phone) { opening.play({ hasPicture }, { now }) { clicks++ } }
        goOn()
        for (ms in listOf(0L, 16L, 250L, 500L)) {
            clock.sendFrame(ms * 1_000_000)
            assertEquals("$ms", 0f, opening.dome, 0f)
            goOn()
        }
        hasPicture = true
        clock.sendFrame(700_000_000)
        assertEquals("it begins from nothing", 0f, opening.dome, 0f)
        goOn()
        clock.sendFrame(900_000_000)
        assertTrue(opening.dome > 0.2f)
    }

    @Test
    fun `a tap ends it at once, without a click`() {
        val opening = play()
        repeat(30) { frame() }
        assertTrue(opening.dome < 1 || opening.rise < 1)
        opening.skip()
        assertEquals(listOf(1f, 1f, 0f), opening.run { listOf(dome, rise, kite) })
        assertEquals(0.0, opening.turn(14.0), 0.0)
        repeat(100) { frame() }
        assertEquals(0, clicks)
        assertEquals(0f, opening.kite, 0f)
        assertTrue(opening.isShown)
    }

    @Test
    fun `the phone is turned in between, and it is over`() {
        val opening = play()
        repeat(30) { frame() }
        scope.cancel()
        assertFalse(opening.isRunning)
        assertEquals(0f, opening.kite, 0f)
        assertEquals(0, clicks)
    }
}
