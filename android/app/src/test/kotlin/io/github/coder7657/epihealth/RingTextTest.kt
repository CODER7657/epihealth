package io.github.coder7657.epihealth

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.Band
import io.github.coder7657.epihealth.core.Ring
import io.github.coder7657.epihealth.core.Run
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.PI
import kotlin.math.abs

private const val IN_VIEW = 0.95
private const val DEPTH = 0.15

/** The words on the rim are printed there. They turn with the numbers and never slide along the ring. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RingTextTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val font: Typeface? = ResourcesCompat.getFont(app, R.font.archivo)
    private val target = Bitmap.createBitmap(780, 1560, Bitmap.Config.ARGB_8888)

    private fun painter(isHeatDay: Boolean): RingPainter {
        val bands =
            mapOf(
                Band.DANGER to app.getString(R.string.severity_danger),
                Band.CAUTION to app.getString(R.string.severity_caution),
                Band.BELOW to app.getString(if (isHeatDay) R.string.heat_cooler else R.string.no_warning),
                Band.UNKNOWN to app.getString(R.string.not_known),
            )
        val tomorrow = bands.mapValues { listOf(app.getString(R.string.ring_tomorrow, it.value), it.value) }
        return RingPainter(RingWords(bands, "am", "pm", tomorrow), font)
    }

    private class Letter(
        val picture: Bitmap,
        /** Where it stands on the ring, in hours after midnight. */
        val at: Double,
        val size: Double,
        val alpha: Int,
    )

    /** The letters of the words that are really drawn when the dial stands at this [hour]. */
    private fun letters(
        painter: RingPainter,
        runs: List<Run>,
        hour: Double,
        isPaperText: Boolean = false,
    ): List<Letter> {
        val found = mutableListOf<Letter>()
        val metrics =
            Paint().apply {
                typeface = font
                fontVariationSettings = "'wght' 700"
                textSize = 118f
            }
        val top = -metrics.fontMetrics.top + 2
        val height = kotlin.math.ceil(top + metrics.fontMetrics.bottom).toInt() + 2
        val canvas =
            object : Canvas(target) {
                override fun drawBitmap(
                    bitmap: Bitmap,
                    matrix: Matrix,
                    paint: Paint?,
                ) {
                    if (bitmap.height != height) return // a number
                    val point = floatArrayOf(bitmap.width / 2f, top - 118 * 0.375f)
                    matrix.mapPoints(point)
                    val angle = angleAt(point[0].toDouble())
                    val values = FloatArray(9).also(matrix::getValues)
                    val scale = (Ring.x(angle + 0.01, DEPTH) - Ring.x(angle, DEPTH)) / (0.01 * 8192 / (2 * PI))
                    found += Letter(bitmap, hour + angle / Ring.HOUR, values[Matrix.MSCALE_X] / scale, paint!!.alpha)
                }
            }
        painter.draw(canvas, runs, hour, 0.0, isPaperText)
        return found
    }

    private fun angleAt(
        x: Double,
        depth: Double = DEPTH,
    ): Double {
        var low = -1.5
        var high = 1.5
        repeat(40) {
            val middle = (low + high) / 2
            if (Ring.x(middle, depth) < x) low = middle else high = middle
        }
        return (low + high) / 2
    }

    private fun Letter.isSeenAt(hour: Double) = abs(at - hour) * Ring.HOUR < 0.9

    /** What can be seen from both places must be the same letters, in the same places and sizes. */
    @Test
    fun `every word stays where it is on the ring while the dial turns`() {
        val painter = painter(isHeatDay = false)
        for (band in Band.entries) {
            for (length in 1..24) {
                for (from in listOf(maxOf(0, 12 - length / 2), 24)) {
                    val runs = listOf(Run(band, from, from + length))
                    val hours = generateSequence(from - 2.0) { it + 0.43 }.takeWhile { it < from + length + 2 }.toList()
                    val seen = hours.map { letters(painter, runs, it) }
                    for (index in 1 until hours.size) {
                        val before =
                            seen[index - 1].filter {
                                it.isSeenAt(
                                    hours[index],
                                ) && it.isSeenAt(hours[index - 1])
                            }
                        val after = seen[index].filter { it.isSeenAt(hours[index]) && it.isSeenAt(hours[index - 1]) }
                        val about = "$band, $length hours from $from, at ${hours[index]}"
                        assertEquals(about, before.size, after.size)
                        for ((one, other) in before.zip(after)) {
                            assertTrue(about, one.picture === other.picture)
                            assertEquals(about, one.at, other.at, 0.01)
                            assertEquals("$about: size", one.size, other.size, 0.01)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `it goes out at the edge like the numbers, in dark and in light`() {
        val runs = listOf(Run(Band.BELOW, 0, 24))
        for (isPaperText in listOf(false, true)) {
            val all = letters(painter(isHeatDay = false), runs, 12.0, isPaperText)
            val inside = all.filter { abs(it.at - 12) * Ring.HOUR < 1.2 }
            val edge = all.filter { abs(it.at - 12) * Ring.HOUR > 1.26 }
            assertTrue(inside.isNotEmpty() && inside.all { it.alpha == 255 })
            assertTrue("${edge.map { it.alpha }}", edge.isNotEmpty() && edge.all { it.alpha < 255 })
        }
    }

    @Test
    fun `no stripe of not known runs through its word`() {
        for (length in 1..24) {
            val run = Run(Band.UNKNOWN, 24, 24 + length)
            val painter = painter(isHeatDay = false)
            val text = painter.textsOn(listOf(run)).singleOrNull()
            var count = 0
            for (hour in 24..24 + length) {
                val canvas =
                    object : Canvas(target) {
                        override fun drawLine(
                            startX: Float,
                            startY: Float,
                            stopX: Float,
                            stopY: Float,
                            paint: Paint,
                        ) {
                            if (paint.strokeWidth != 3f) return
                            val start = angleAt(startX.toDouble(), 0.0)
                            val end = angleAt(stopX.toDouble(), 0.3)
                            // The ring turns away there, and the place can't be measured.
                            if (abs(start) > 1.2 || abs(end) > 1.2) return
                            count++
                            val from = hour * Ring.HOUR + start
                            val to = hour * Ring.HOUR + end
                            val about = "$length hours at $hour: $from to $to"
                            text?.starts?.forEach { assertTrue(about, to < it || from > it + text.length) }
                        }
                    }
                painter.draw(canvas, listOf(run), hour.toDouble(), 0.0, isPaperText = false)
            }
            // Beside the word, or alone where no word fits.
            if (text == null || length >= 6) assertTrue("$length hours: no stripes", count > 0)
        }
    }

    private fun RingText.isReadAt(hour: Double) =
        starts.any { it >= hour * Ring.HOUR - IN_VIEW - 1e-9 && it + length <= hour * Ring.HOUR + IN_VIEW + 1e-9 }

    @Test
    fun `at every stop of a run its word can be read, wherever it is long enough for one`() {
        for (isHeatDay in listOf(false, true)) {
            val painter = painter(isHeatDay)
            for (band in Band.entries) {
                for (length in 1..24) {
                    for (from in listOf(0, 24)) {
                        val about = "$band, $length hours from $from, $isHeatDay"
                        val text = painter.textsOn(listOf(Run(band, from, from + length))).singleOrNull()
                        if (length >= 2) assertNotNull(about, text)
                        for (quarter in 0..length * 4) {
                            assertTrue("$about at $quarter", text == null || text.isReadAt(from + quarter / 4.0))
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `repeats are even and apart, and no word touches a border`() {
        for (isHeatDay in listOf(false, true)) {
            val painter = painter(isHeatDay)
            for (band in Band.entries) {
                for (length in 1..24) {
                    for (from in listOf(0, 24)) {
                        val text = painter.textsOn(listOf(Run(band, from, from + length))).singleOrNull() ?: continue
                        val about = "$band, $length hours from $from: ${text.word}"
                        val (start, end) = from * Ring.HOUR to (from + length) * Ring.HOUR
                        assertTrue(about, text.starts.first() >= start + 0.02)
                        assertTrue(about, text.starts.last() + text.length <= end - 0.02)
                        val ways = text.starts.zipWithNext { one, next -> next - one }
                        ways.forEach { assertEquals("$about: even", ways[0], it, 1e-9) }
                        ways.forEach { assertTrue("$about: ${it - text.length}", it - text.length >= Ring.HOUR) }
                        assertTrue("$about: a calm rim, ${text.starts.size}", text.starts.size <= 1 + length / 4)
                    }
                }
            }
        }
    }

    @Test
    fun `a word that is too long is smaller, then shorter, and then left out`() {
        fun text(
            hours: Int,
            vararg words: String,
        ) = Run(Band.DANGER, 0, hours).text(words.toList(), listOf(1f, 0.5f)) { it.length * Ring.HOUR }
        assertEquals(1f, text(4, "abc")!!.size)
        assertEquals(0.5f, text(2, "abc")!!.size)
        assertEquals("ab", text(2, "abcdef", "ab")!!.word)
        assertNull(text(1, "abcdef", "abcd"))
        assertNull(Run(Band.DANGER, 0, 24).text(emptyList(), listOf(1f)) { 1.0 })
        assertNull("longer than what can be seen", text(24, "abcdefghijklmnopqrst"))
    }
}
