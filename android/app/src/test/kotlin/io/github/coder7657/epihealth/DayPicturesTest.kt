package io.github.coder7657.epihealth

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.Pictures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35])
class DayPicturesTest {
    private val test = TestScope()
    private val asked = mutableListOf<String>()
    private val made = mutableListOf<Bitmap>()

    private fun pictures(
        isSmall: Boolean = false,
        read: (String) -> Bitmap? = { Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888) },
    ) = DayPictures(test, isSmall, StandardTestDispatcher(test.testScheduler)) { name, _ ->
        asked += name
        read(name)?.also { made += it }
    }

    private fun DayPictures.inMemory() = (0 until Pictures.COUNT).filter { world(it) != null }

    @Test
    fun `the nearest picture comes first, then the small ones, then its neighbours`() {
        val pictures = pictures()
        pictures.aim(27.2)
        test.runCurrent()
        assertEquals(listOf("w27", "fog", "person", "kite", "w28", "w26", "w29"), asked.take(7))
    }

    @Test
    fun `looks ahead in the direction of turning, and stays inside the day`() {
        val pictures = pictures()
        pictures.aim(27.0, isBackwards = true)
        test.runCurrent()
        assertTrue(asked.indexOf("w26") < asked.indexOf("w28"))
        listOf(0.0, 51.0, -9.0, 99.0).forEach { pictures.aim(it) }
        test.runCurrent()
        assertNotNull(pictures.world(51))
        assertEquals(asked.size, asked.toSet().size)
    }

    @Test
    fun `around midnight the last picture and the first are neighbours`() {
        val pictures = pictures()
        pictures.aim(51.4)
        test.runCurrent()
        assertEquals(listOf("w51", "fog", "person", "kite", "w00", "w50"), asked.take(6))
        assertNotNull(pictures.world(0))
    }

    @Test
    fun `a whole day of turning keeps only a few, and gives the others back`() {
        for (isSmall in listOf(false, true)) {
            made.clear()
            val pictures = pictures(isSmall)
            val most = if (isSmall) 4 else 9
            (0..51).plus(51 downTo 0).forEach {
                pictures.aim(it.toDouble())
                test.runCurrent()
                assertTrue(pictures.inMemory().size <= most)
                assertNotNull(pictures.world(it))
            }
            assertEquals(pictures.inMemory().size + 3, made.count { !it.isRecycled })
        }
    }

    @Test
    fun `a missing or damaged picture is asked for once, and the nearest one takes its place`() {
        val bad = mapOf("w27" to IOException("gone"), "w28" to IllegalArgumentException("damaged"), "person" to null)
        val pictures =
            pictures {
                if (it in bad) bad[it]?.let { error -> throw error }
                if (it in bad) null else Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            }
        repeat(3) {
            pictures.aim(27.0)
            test.runCurrent()
        }
        assertEquals(1, asked.count { it == "w27" })
        assertNull(pictures.world(27))
        assertNotNull(pictures.nearest(27))
        assertNull(pictures.person)
        assertNotNull(pictures.kite)
    }

    @Test
    fun `without any picture, or without memory, it just stays empty`() {
        val pictures = pictures { throw OutOfMemoryError() }
        pictures.aim(27.0)
        test.runCurrent()
        assertNull(pictures.nearest(27))
        assertEquals("it goes on with the others", 10, asked.size)
    }

    @Test
    fun `a picture that had no room is tried again after the next return, and a damaged one is not`() {
        var hasRoom = false
        val pictures =
            pictures {
                if (it == "w28") throw IOException("damaged")
                if (!hasRoom) throw OutOfMemoryError()
                Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            }
        pictures.aim(27.0)
        test.runCurrent()
        hasRoom = true
        pictures.aim(27.0)
        test.runCurrent()
        assertNull("not again and again while it is open", pictures.world(27))
        pictures.sleep()
        pictures.wake()
        test.runCurrent()
        assertNotNull(pictures.world(27))
        assertNotNull(pictures.person)
        assertEquals(1, asked.count { it == "w28" })
    }

    @Test
    fun `gives its memory back and wakes up again`() {
        val pictures = pictures()
        pictures.wake() // nothing was wanted yet
        pictures.aim(27.0)
        test.runCurrent()
        pictures.shrink()
        test.runCurrent()
        assertEquals(listOf(27), pictures.inMemory())
        pictures.wake()
        test.runCurrent()
        assertEquals("and stays small", listOf(27), pictures.inMemory())
        pictures.sleep()
        assertTrue(made.all { it.isRecycled })
        assertNull(pictures.kite)
        pictures.wake()
        test.runCurrent()
        assertNotNull(pictures.world(27))
        assertNotNull(pictures.kite)
    }

    @Test
    fun `every picture is in the app, and small enough`() {
        val names =
            (0 until Pictures.COUNT).map(DayPictures::nameOf) + listOf("fog", "person", "kite") +
                (0..6).map { "cube$it" }
        val files = File("src/main/assets/day").listFiles().orEmpty()
        assertEquals(names.map { "$it.webp" }.toSet(), files.map { it.name }.toSet())
        assertTrue(files.sumOf { it.length() } < 6_000_000)
        val read = DayPictures.reader(ApplicationProvider.getApplicationContext<android.app.Application>().assets)
        assertNotNull(read("w00", false))
        assertFalse(runCatching { read("w99", false) }.isSuccess)
    }

    @Test
    fun `a return while a picture fails for lack of memory doesn't lose it`() {
        val main = TestCoroutineScheduler()
        val background = TestCoroutineScheduler()
        var hasRoom = false
        val pictures =
            DayPictures(
                CoroutineScope(StandardTestDispatcher(main)),
                false,
                StandardTestDispatcher(background),
            ) { _, _ ->
                if (!hasRoom) throw OutOfMemoryError()
                Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            }

        fun run() =
            repeat(30) {
                main.runCurrent()
                background.runCurrent()
            }
        pictures.aim(27.0)
        main.runCurrent()
        background.runCurrent() // it has failed there, and the main thread doesn't know yet
        pictures.wake()
        run()
        assertNull(pictures.world(27))
        hasRoom = true
        pictures.sleep()
        pictures.wake()
        run()
        assertNotNull(pictures.world(27))
    }
}
