package io.github.coder7657.epihealth.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class LabelPhotoTest {
    @Test
    fun `straight lines are ready to read`() {
        val picture = label()
        assertNull(picture.problem())
        assertEquals(0.0, picture.tilt(), 0.7)
    }

    @Test
    fun `tilted lines can be straightened`() {
        for (angle in listOf(-12.0, -5.0, 3.0, 9.0, -15.0, 15.0)) {
            val tilted = label().turned(-angle)
            assertEquals("tilt of $angle degrees", angle, tilted.tilt(), 0.7)
            assertEquals("corrected tilt of $angle degrees", 0.0, tilted.turned(tilted.tilt()).tilt(), 0.7)
            assertTrue(tilted.width > 384 && tilted.height > 256)
            assertEquals(255, tilted.grey(0, 0))
        }
    }

    @Test
    fun `uneven light becomes white paper while retaining dark strokes`() {
        val shadow = label(paper = { x, y -> 70 + x / 4 + y / 4 }, ink = { x, y -> 5 + x / 16 + y / 16 })
        assertNull(shadow.problem())
        val even = shadow.evenLight()
        assertTrue(even.grey(28, 48) > 240)
        assertTrue(even.grey(350, 48) > 240)
        assertTrue(abs(even.grey(28, 48) - even.grey(350, 48)) < 10)
        assertTrue(even.grey(31, 31) < 180)
        assertTrue(even.grey(331, 31) < 100)
    }

    @Test
    fun `light ink on a dark label becomes dark ink on white`() {
        val picture = label(paper = { _, _ -> 33 }, ink = { _, _ -> 225 })
        assertNull(picture.problem())
        val even = picture.evenLight()
        assertEquals(255, even.grey(28, 48))
        assertTrue(even.grey(31, 31) < 40)
    }

    @Test
    fun `small patches of clipped exposure are acceptable`() {
        val picture = label()
        picture.pixels.fill(0, 0, 384 * 2)
        picture.pixels.fill(255.toByte(), 384 * 2, 384 * 4)
        assertNull(picture.problem())
    }

    @Test
    fun `dark and washed out photos have distinct problems`() {
        assertEquals(PhotoProblem.TOO_DARK, label(paper = { _, _ -> 42 }, ink = { _, _ -> 4 }).problem())
        assertEquals(PhotoProblem.TOO_BRIGHT, label(paper = { _, _ -> 250 }, ink = { _, _ -> 225 }).problem())
    }

    @Test
    fun `box blur makes sharp text unreadable`() {
        val sharp = label()
        assertNull(sharp.problem())
        assertEquals(PhotoProblem.BLURRED, sharp.boxBlur(4).problem())
    }

    @Test
    fun `noise and a flat exposure have no readable lines`() {
        val random = Random(37)
        val noise = GreyPicture(384, 256, random.nextBytes(384 * 256))
        val flat = GreyPicture(384, 256, ByteArray(384 * 256) { 128.toByte() })
        for (picture in listOf(noise, flat)) {
            assertEquals(PhotoProblem.BLURRED, picture.problem())
            assertEquals(0.0, picture.tilt(), 0.0)
        }
        assertEquals(255, flat.evenLight().grey(20, 20))
        assertEquals(PhotoProblem.TOO_DARK, GreyPicture(64, 64, ByteArray(4096)).problem())
        assertEquals(PhotoProblem.TOO_BRIGHT, GreyPicture(64, 64, ByteArray(4096) { -1 }).problem())
    }

    @Test
    fun `small and very thin photos are safe to process`() {
        for ((width, height) in listOf(1 to 1, 2400 to 1, 1 to 2400, 63 to 120)) {
            val picture = GreyPicture(width, height, ByteArray(width * height))
            assertEquals(PhotoProblem.TOO_SMALL, picture.problem())
            assertEquals(0.0, picture.tilt(), 0.0)
            assertEquals(255, picture.evenLight().grey(0, 0))
            val turned = picture.turned(90.0)
            assertEquals(height, turned.width)
            assertEquals(width, turned.height)
            assertTrue(turned.pixels.all { it == 0.toByte() })
        }
    }

    @Test
    fun `phone sized photo can go through every step`() {
        val size = 2400
        val picture =
            GreyPicture(
                size,
                size,
                ByteArray(size * size) { index ->
                    val x = index % size
                    val y = index / size
                    val stroke = x in 100..2300 && y in 100..2300 && (y + x / 10) % 92 < 20 && x % 33 < 16
                    (if (stroke) 35 else 170 + x / 32).toByte()
                },
            )
        assertNull(picture.problem())
        val even = picture.evenLight()
        val tilt = even.tilt()
        assertEquals(-5.7, tilt, 0.7)
        val turned = even.turned(tilt)
        assertTrue(turned.width > size && turned.height > size)
    }

    @Test
    fun `wrong pixel counts and invalid dimensions are rejected`() {
        assertThrows(IllegalArgumentException::class.java) { GreyPicture(2, 2, ByteArray(3)) }
        assertThrows(IllegalArgumentException::class.java) { GreyPicture(2, 2, ByteArray(5)) }
        assertThrows(IllegalArgumentException::class.java) { GreyPicture(0, 1, ByteArray(0)) }
        assertThrows(IllegalArgumentException::class.java) { GreyPicture(65536, 65536, ByteArray(0)) }
    }

    private fun label(
        paper: (Int, Int) -> Int = { _, _ -> 235 },
        ink: (Int, Int) -> Int = { _, _ -> 32 },
    ): GreyPicture {
        val width = 384
        val height = 256
        return GreyPicture(
            width,
            height,
            ByteArray(width * height) { index ->
                val x = index % width
                val y = index / width
                val line = (y - 30) / 25
                val stroke =
                    y in 30..211 && (y - 30) % 25 < 7 &&
                        x in 30 until 354 - line * 6 && (x - 30) % 12 < 6
                (if (stroke) ink(x, y) else paper(x, y)).toByte()
            },
        )
    }

    private fun GreyPicture.boxBlur(radius: Int): GreyPicture =
        GreyPicture(
            width,
            height,
            ByteArray(pixels.size) { index ->
                val x = index % width
                val y = index / width
                var total = 0
                for (dy in -radius..radius) {
                    for (dx in -radius..radius) {
                        total += grey((x + dx).coerceIn(0, width - 1), (y + dy).coerceIn(0, height - 1))
                    }
                }
                val side = 2 * radius + 1
                (total / (side * side)).toByte()
            },
        )

    private fun GreyPicture.grey(
        x: Int,
        y: Int,
    ): Int = pixels[y * width + x].toInt() and 255
}
