package io.github.coder7657.epihealth

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.util.Log
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.coder7657.epihealth.core.Per
import io.github.coder7657.epihealth.core.SugarKind
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** With the real reader, which only runs on a phone or an emulator. */
@RunWith(AndroidJUnit4::class)
class RealReaderTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val reader = PhotoReader(Tesseract(app))

    private fun label(): File {
        val rows =
            listOf(
                "Energy" to "44 kcal",
                "Carbohydrate" to "10.9 g",
                "Total Sugars" to "10.6 g",
                "Sodium" to "12 mg",
            )
        val picture = Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 46f }
        Canvas(picture).apply {
            drawColor(Color.WHITE)
            drawText("NUTRITIONAL INFORMATION", 60f, 120f, ink)
            drawText("Per 100 ml", 760f, 210f, ink)
            rows.forEachIndexed { row, (name, amount) ->
                drawText(name, 60f, 290f + row * 70, ink)
                drawText(amount, 760f, 290f + row * 70, ink)
            }
            drawText("Net quantity: 500 ml", 60f, 660f, ink)
        }
        return File(app.cacheDir, "drawn.png").apply {
            outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private suspend fun read(file: File) = reader.read { app.contentResolver.greyPicture(file.toUri()) }

    @Test(timeout = 60_000)
    fun aDrawnLabelIsRead() {
        val found = runBlocking { read(label()) } as PhotoResult.Found
        val label = found.filled.label
        assertEquals(listOf(SugarKind.TOTAL, "10.6", Per.HUNDRED_ML), listOf(label.kind, label.sugar, label.per))
        assertEquals("500", label.pack)
    }

    @Test(timeout = 60_000)
    fun readingCanBeStoppedAndStartedAgain() =
        runBlocking {
            val file = label()
            repeat(3) {
                val job = launch { read(file) }
                delay(300)
                val start = SystemClock.elapsedRealtime()
                job.cancelAndJoin()
                val wait = SystemClock.elapsedRealtime() - start
                assertTrue("$wait ms", wait < 3_000)
            }
            assertTrue(read(file) is PhotoResult.Found)
        }

    /** To measure many photos: -e photos <a folder that the app can read>. The results are in the log. */
    @Test
    fun aFolderOfPhotos() {
        val folder = InstrumentationRegistry.getArguments().getString("photos")
        assumeTrue(folder != null)
        val texts = Tesseract(app)
        val logged =
            PhotoReader({ picture ->
                texts.read(picture).also { text -> text.lines().forEach { Log.i("PHOTOS", "  $it") } }
            })
        for (file in File(folder!!)
            .listFiles()
            .orEmpty()
            .filter { it.extension == "jpg" }
            .sorted()) {
            val start = SystemClock.elapsedRealtime()
            val result = runBlocking { logged.read { app.contentResolver.greyPicture(file.toUri()) } }
            Log.i("PHOTOS", "${file.nameWithoutExtension}|${SystemClock.elapsedRealtime() - start}|$result")
        }
    }
}
