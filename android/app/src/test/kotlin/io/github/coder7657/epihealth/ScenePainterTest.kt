package io.github.coder7657.epihealth

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.Band
import io.github.coder7657.epihealth.core.Overlay
import io.github.coder7657.epihealth.core.Ring
import io.github.coder7657.epihealth.core.runs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Looks at real pixels. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScenePainterTest {
    private companion object {
        val TOMORROW =
            mapOf(
                Band.DANGER to listOf("Tomorrow: Danger", "Danger"),
                Band.BELOW to listOf("Tomorrow: Cooler"),
            )
        const val INK = 0xFF1F1615.toInt()
    }

    private val words = RingWords(mapOf(Band.DANGER to "Danger", Band.CAUTION to "Take care"), "am", "pm", TOMORROW)
    private val painter = ScenePainter(RingPainter(words, null))
    private val target = Bitmap.createBitmap(780, 1560, Bitmap.Config.ARGB_8888)
    private val hot =
        List(24) {
            when (it) {
                in 12..16 -> Band.DANGER
                in 17..18 -> Band.CAUTION
                19 -> Band.UNKNOWN
                else -> Band.BELOW
            }
        }

    private fun pictures(read: (String) -> Bitmap?) =
        DayPictures(CoroutineScope(Dispatchers.Unconfined), false, Dispatchers.Unconfined) { name, _ -> read(name) }

    private val reader = DayPictures.reader(ApplicationProvider.getApplicationContext<Application>().assets)

    /** A hardware picture can't be drawn on a picture in memory. */
    private fun real(name: String) = reader(name, true)?.copy(Bitmap.Config.ARGB_8888, false)

    private val real = pictures(::real)

    private fun draw(
        hour: Double,
        overlay: Overlay = Overlay.NONE,
        pictures: DayPictures? = null,
        bands: List<Band>? = hot,
        wiped: Path? = null,
        change: Moment.() -> Unit = {},
    ) {
        target.eraseColor(Color.TRANSPARENT)
        val moment =
            Moment().apply {
                this.hour = hour
                now = 10.0
                x = Spot.OUTSIDE.x
                y = Spot.OUTSIDE.y
                height = Spot.OUTSIDE.height
                fog = if (overlay == Overlay.FOG) 1f else 0f
                change()
            }
        val scene = Scene(bands?.runs(), overlay, Spot.OUTSIDE, isHeatDay = true)
        painter.draw(Canvas(target), scene, moment, pictures, wiped)
    }

    /** The whole scene stands on the page a little smaller than its pictures. */
    private fun pixel(
        x: Double,
        y: Double,
    ) = target.getPixel(
        (ScenePainter.LEFT_OF_WORLD + ScenePainter.PART * x).toInt(),
        (ScenePainter.TOP_OF_WORLD + ScenePainter.PART * y).toInt(),
    )

    /** Just beside the letters. */
    private fun bandColourAt(hoursAhead: Double): Int {
        val angle = hoursAhead * Ring.HOUR
        return pixel(Ring.x(angle, 0.28), Ring.y(angle, 0.28))
    }

    /** Between two hours, where nothing is written. */
    private fun plainRing() = pixel(Ring.x(Ring.HOUR / 2, 0.8), Ring.y(Ring.HOUR / 2, 0.8))

    @Test
    fun `the colour under the pointer is the colour of that hour`() {
        for (step in 10 * 12 until 24 * 12) {
            val hour = step / 12.0 + 1 / 24.0
            draw(hour)
            val expected =
                when (hot[hour.toInt()]) {
                    Band.DANGER -> 0xFFA3283B
                    Band.CAUTION -> 0xFFE3A32B
                    Band.BELOW -> 0xFF9BA392
                    else -> continue
                }
            assertEquals("$hour", expected.toInt(), bandColourAt(0.0))
        }
    }

    @Test
    fun `tomorrow has its own bands, a line at midnight, and its name`() {
        val bands = List(24) { Band.BELOW } + List(12) { Band.BELOW } + List(3) { Band.DANGER }
        for ((hour, colour) in mapOf(30.5 to 0xFF9BA392, 37.5 to 0xFFA3283B)) {
            draw(hour, bands = bands)
            assertEquals("$hour", colour.toInt(), bandColourAt(0.0))
        }

        fun ink() =
            (0 until target.height).sumOf { y -> (0 until target.width).count { target.getPixel(it, y) == INK } }
        draw(24.0, bands = bands)
        assertEquals("the line", INK, pixel(Ring.x(0.0, 0.27), Ring.y(0.0, 0.27)))
        draw(30.0, bands = bands)
        val named = ink()
        draw(30.0, bands = List(39) { Band.CAUTION }) // no name for it here
        assertTrue("$named ${ink()}", named > ink() + 100)
        draw(38.5, bands = bands)
        assertEquals("behind the end the ring is empty", plainRing(), pixel(Ring.x(1.0, 0.15), Ring.y(1.0, 0.15)))
    }

    @Test
    fun `an unknown hour is striped, and the past keeps its colour`() {
        draw(19.5)
        val colours = (-40..40).map { bandColourAt(it / 100.0) }.toSet()
        assertEquals(true, colours.size > 1 && 0xFFB4B1AA.toInt() in colours)
        draw(10.0)
        assertEquals(0xFF9BA392.toInt(), bandColourAt(-0.6))
    }

    @Test
    fun `every hour, overlay and picture can be drawn, and leaves the canvas as it was`() {
        for (hour in listOf(0.0, 4.9, 5.1, 12.0, 18.9, 21.9, 23.9)) {
            real.aim((hour - 5) * 3)
            Overlay.entries.forEach { draw(hour, it, real) }
        }
        draw(12.0, Overlay.FOG, real, bands = null)
        val fogged = pixel(390.0, 900.0)
        draw(
            12.0,
            Overlay.FOG,
            real,
            bands = null,
            wiped = Path().apply { moveTo(300f, 900f).also { lineTo(480f, 900f) } },
        )
        assertNotEquals("wiping shows the world behind the fog", fogged, pixel(390.0, 900.0))
        draw(12.0, Overlay.NONE, real)
        val clear = pixel(390.0, 900.0)
        draw(12.0, Overlay.SMOKE, real)
        assertNotEquals("smoke lies over the world", clear, pixel(390.0, 900.0))
        real.sleep()
        draw(12.0, Overlay.SMOKE, real)
        assertEquals("without pictures there is a plain ring", 0xFFE6D7B8.toInt(), plainRing())
    }

    @Test
    fun `a world that must be fogged is never shown without its fog`() {
        val noFog = pictures { if ("fog" in it) null else real(it) }
        noFog.aim(21.0)
        draw(12.0, Overlay.FOG, noFog, bands = null)
        assertEquals("a plain ring instead", 0xFFE6D7B8.toInt(), plainRing())
        draw(12.0, Overlay.NONE, noFog)
        assertNotEquals("the pictures are there", 0xFFE6D7B8.toInt(), plainRing())
    }

    @Test
    fun `the kite of the opening rises in front of the fog, and the fog lifts`() {
        real.aim(21.0)

        fun reds(
            overlay: Overlay = Overlay.FOG,
            change: Moment.() -> Unit,
        ): List<Int> {
            draw(12.0, overlay, real, bands = null, change = change)

            fun isKite(pixel: Int) = Color.red(pixel) > 90 && Color.green(pixel) < 30
            val rows = (800 until 1000).filter { y -> (200 until 500).any { isKite(target.getPixel(it, y)) } }
            return listOf(rows.size, rows.firstOrNull() ?: 0)
        }
        val none = reds {}[0]
        val low =
            reds {
                kite = 1f
                rise = 0.3f
            }
        val high = reds { kite = 1f }
        assertTrue("$none $low $high", low[0] > none + 10 && high[0] > none + 10 && high[1] < low[1] - 30)
        val lifting = reds(Overlay.NONE) { fog = 0.1f }
        assertTrue("a day with a kite keeps it while the fog lifts: $none $lifting", lifting[0] > none + 10)
        draw(12.0, Overlay.FOG, real, bands = null)
        val fogged = pixel(390.0, 900.0)
        draw(12.0, Overlay.NONE, real) { fog = 0.5f }
        val half = pixel(390.0, 900.0)
        draw(12.0, Overlay.NONE, real)
        assertEquals(3, setOf(fogged, half, pixel(390.0, 900.0)).size)
    }

    @Test
    fun `before the first answer the ring has hours but no colours`() {
        draw(14.0, bands = emptyList())
        assertEquals(0xFFE6D7B8.toInt(), bandColourAt(0.5))
        val dark = (-20..20).minOf { Color.red(pixel(Ring.x(0.0, 0.79) + it, Ring.y(0.0, 0.79) + 4)) }
        assertTrue("$dark", dark < 60)
    }

    @Test
    fun `the number of an hour lies at its place, and is pale when it is past`() {
        fun darkest(): Int {
            val x = Ring.x(0.0, 0.79)
            val y = Ring.y(0.0, 0.79)
            return (-20..20).minOf { dx -> (0..12).minOf { Color.red(pixel(x + dx, y + it)) } }
        }
        draw(14.0)
        assertEquals("ink", true, darkest() < 60)
        draw(9.0)
        assertEquals("pale", true, darkest() in 120..210)
        draw(14.5)
        assertEquals("nothing between two hours", true, darkest() > 210)
    }

    @Test
    fun `nothing is drawn beside the pictures, also without them`() {
        val wide = Bitmap.createBitmap(1180, 1560, Bitmap.Config.ARGB_8888)
        val scene = Scene(hot.runs(), Overlay.NONE, Spot.OUTSIDE, isHeatDay = true)
        painter.draw(Canvas(wide).apply { translate(200f, 0f) }, scene, Moment().apply { hour = 14.0 }, null, null)
        for (y in 0 until 1560) {
            assertEquals(0, wide.getPixel(190, y))
            assertEquals(0, wide.getPixel(990, y))
        }
    }

    @Test
    fun `a broken picture throws, which the screen catches`() {
        val broken = pictures { Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { recycle() } }
        broken.aim(21.0)
        assertThrows(RuntimeException::class.java) { draw(12.0, pictures = broken) }
    }
}
