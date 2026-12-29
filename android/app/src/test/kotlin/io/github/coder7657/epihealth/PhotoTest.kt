package io.github.coder7657.epihealth

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.FilledLabel
import io.github.coder7657.epihealth.core.GreyPicture
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Label
import io.github.coder7657.epihealth.core.LabelAnswer
import io.github.coder7657.epihealth.core.LabelField
import io.github.coder7657.epihealth.core.LabelProblem
import io.github.coder7657.epihealth.core.Loaded
import io.github.coder7657.epihealth.core.Loading
import io.github.coder7657.epihealth.core.Measure
import io.github.coder7657.epihealth.core.Nutrient
import io.github.coder7657.epihealth.core.Per
import io.github.coder7657.epihealth.core.SugarKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException

private const val COLA =
    "Nutritional information per 100 ml\nEnergy 44 kcal\nTotal sugar 10.6 g\nServing size 250 ml\nNet quantity 500 ml"

/** From a photo to the numbers that the person agreed to. The letters themselves are read by a stand-in here. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val tools = DayTools()
    private val drink get() = tools.drink
    private val label = Label(SugarKind.TOTAL, "10.6", Per.HUNDRED_ML, "250", Measure.ML, "500", Measure.ML)
    private val filled = FilledLabel(label, LabelField.entries.toSet(), setOf(LabelField.PACK))

    /** Lines of text, so that it is a photo worth reading. */
    private fun page(
        width: Int = 900,
        height: Int = 1200,
    ) = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
        val canvas = Canvas(this).apply { drawColor(Color.WHITE) }
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 40f }
        for (y in 80 until height step 60) canvas.drawText("Total sugar 10.6 g per 100 ml", 40f, y.toFloat(), ink)
    }

    private fun Bitmap.saved(name: String = "label.jpg"): File =
        File(app.cacheDir, name).also { file ->
            file.outputStream().use { compress(Bitmap.CompressFormat.JPEG, 95, it) }
        }

    private fun open(file: File) = app.contentResolver.greyPicture(file.toUri())

    private suspend fun read(
        picture: GreyPicture? = open(page().saved()),
        texts: TextReader,
    ) = PhotoReader(texts).read { picture }

    @Test
    fun `a photo gives its numbers`() =
        runBlocking {
            val found = read { COLA } as PhotoResult.Found
            assertEquals("10.6", found.filled.label.sugar)
            assertEquals("500", found.filled.label.pack)
        }

    @Test
    fun `everything the photo read reaches the page of all numbers`() =
        runBlocking {
            val found = read { "$COLA\nIngredients: Water, Sugar, INS 330" } as PhotoResult.Found
            drink.startReading()
            drink.onRead(found)
            assertEquals("44", drink.food.entry.amounts[Nutrient.ENERGY])
            assertTrue(
                "${drink.food.read}",
                drink.food.read.ingredients
                    .isNotEmpty(),
            )
            drink.clear()
            assertTrue(
                drink.food.entry.amounts
                    .isEmpty(),
            )
        }

    @Test
    fun `a photo on its side is turned until it can be read`() =
        runBlocking {
            val sizes = mutableListOf<Boolean>()
            val found =
                read {
                    sizes += it.width > it.height
                    if (sizes.size == 3) COLA else "~ | ._ x"
                }
            assertTrue("$found", found is PhotoResult.Found)
            assertEquals("upright, one way, the other way", listOf(false, true, true), sizes)
        }

    @Test
    fun `a photo with only the sizes is turned on, because the numbers may be there`() =
        runBlocking {
            var times = 0
            val onlySizes = "Serving size: 200 ml\nNet quantity: 500 ml"
            val found = read { if (++times == 1) onlySizes else COLA } as PhotoResult.Found
            assertEquals("10.6", found.filled.label.sugar)
            times = 0
            val sizes = read { if (++times == 1) onlySizes else "~" }
            assertEquals("500", (sizes as PhotoResult.Found).filled.label.pack)
            assertEquals(4, times)
        }

    @Test
    fun `quarter turns lose nothing`() {
        val picture = GreyPicture(3, 2, byteArrayOf(1, 2, 3, 4, 5, 6))
        val once = picture.quarterTurns(1)
        assertEquals(2 to 3, once.width to once.height)
        assertArrayEquals("clockwise", byteArrayOf(4, 1, 5, 2, 6, 3), once.pixels)
        assertArrayEquals(picture.quarterTurns(2).pixels, once.quarterTurns(1).pixels)
        assertArrayEquals(picture.pixels, once.quarterTurns(3).pixels)
    }

    @Test
    fun `each failure says its own reason`() =
        runBlocking {
            suspend fun why(
                picture: GreyPicture?,
                texts: TextReader = TextReader { COLA },
            ) = (read(picture, texts) as PhotoResult.Failed).why
            val good = open(page().saved())
            assertEquals(PhotoFailure.NOT_OPENED, why(null))
            assertEquals(PhotoFailure.NOTHING_FOUND, why(good) { "" })
            assertEquals(PhotoFailure.NOTHING_FOUND, why(good) { "best before 12/26, call 1800 250 250" })
            assertEquals(PhotoFailure.NO_READER, why(good) { throw IOException("no room") })
            assertEquals(PhotoFailure.TOO_SMALL, why(GreyPicture(40, 40, ByteArray(1600) { 120 })))
        }

    @Test
    fun `reading ends after a while, and at once when nobody waits`() =
        runTest {
            var stopped = 0
            val endless =
                TextReader {
                    try {
                        awaitCancellation()
                    } finally {
                        stopped++
                    }
                }
            val picture = open(page().saved())
            val reader = PhotoReader(endless, StandardTestDispatcher(testScheduler))
            assertEquals(PhotoResult.Failed(PhotoFailure.NOTHING_FOUND), reader.read { picture })
            var isCancelled = false
            val job =
                launch {
                    try {
                        reader.read { picture }
                    } catch (end: CancellationException) {
                        isCancelled = true
                        throw end
                    }
                }
            delay(1_000)
            job.cancel()
            job.join()
            assertTrue(isCancelled)
            assertEquals(2, stopped)
        }

    @Test
    fun `broken, missing and huge pictures are no trouble`() {
        assertNull(open(File(app.cacheDir, "missing.jpg")))
        val text = File(app.cacheDir, "text.jpg").apply { writeText("this is no picture") }
        assertNull(open(text))
        assertNull(open(File(app.cacheDir, "empty.jpg").apply { writeBytes(ByteArray(0)) }))
        val large = open(page(4000, 5000).saved())!!
        assertTrue("${large.width}", large.height in 1_700..3_400)
        val ink = large.pixels.count { it.toInt() and 0xFF < 100 }
        assertTrue("letters are still there", ink > 1_000)
    }

    private fun show() {
        val known =
            Known(
                Loading(Loaded(AnswerReader.city(Answers.CITY), 0)),
                Loading(Loaded(AnswerReader.zones(Answers.NO_ZONES), 0)),
            )
        listOf(Page.DETAILS, Page.LABEL).forEach(tools::open)
        compose.setContent {
            EpiHealthTheme {
                EpiHealthScreen(ScreenState(known.reportAt(0), "Ahmedabad", Access.PRECISE, false), Actions(), tools)
            }
        }
    }

    private fun photo(result: PhotoResult) {
        drink.startReading()
        drink.onRead(result)
    }

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    private fun field(name: String) = compose.onNode(hasSetTextAction() and hasContentDescription(name))

    @Test
    fun `an unsure number is used only after the person agreed to it`() {
        photo(PhotoResult.Found(filled))
        show()
        field("Size of the whole pack").assertExists().fetchSemanticsNode()
        tap("These are right")
        assertEquals(LabelAnswer.Ask(LabelField.PACK, LabelProblem.NOT_CHECKED), drink.answer)
        assertEquals("no result yet", Page.LABEL, tools.page)
        compose.onNode(hasText("Size of the whole pack: please compare", substring = true)).assertExists()
        tap("Yes, it’s right")
        tap("These are right")
        assertEquals(Page.SUGAR, tools.page)
    }

    @Test
    fun `a corrected number is the person's own`() {
        photo(PhotoResult.Found(filled))
        show()
        field("Size of the whole pack").performScrollTo().performTextReplacement("330")
        compose.onAllNodesWithText("Yes, it’s right").fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        assertFalse(LabelField.PACK in drink.fromPhoto)
        assertTrue(LabelField.SUGAR in drink.fromPhoto)
        tap("These are right")
        assertEquals(34.98, (drink.answer as LabelAnswer.Sugar).grams, 1e-6)
    }

    @Test
    fun `another column asks for the number again`() {
        photo(PhotoResult.Found(filled.copy(unsure = emptySet())))
        drink.change(drink.label.copy(per = Per.SERVING))
        drink.confirm()
        assertEquals(LabelAnswer.Ask(LabelField.SUGAR, LabelProblem.NOT_CHECKED), drink.answer)
        drink.agree(setOf(LabelField.KIND, LabelField.SUGAR))
        drink.confirm()
        assertEquals(21.2, (drink.answer as LabelAnswer.Sugar).grams, 1e-6)
    }

    @Test
    fun `an unknown column is asked for, and the number only once`() {
        val found = LabelField.entries.toSet() - LabelField.PER
        photo(PhotoResult.Found(FilledLabel(label.copy(per = null), found, setOf(LabelField.KIND, LabelField.SUGAR))))
        drink.agree(setOf(LabelField.KIND, LabelField.SUGAR))
        drink.confirm()
        assertEquals(LabelAnswer.Ask(LabelField.PER, LabelProblem.MISSING), drink.answer)
        drink.change(drink.label.copy(per = Per.HUNDRED_ML))
        drink.confirm()
        assertEquals(53.0, (drink.answer as LabelAnswer.Sugar).grams, 1e-6)
    }

    @Test
    fun `a new photo never mixes with the label before`() {
        drink.change(label.copy(sugar = "3"))
        photo(PhotoResult.Failed(PhotoFailure.BLURRED))
        assertEquals("a failed photo takes nothing away", "3", drink.label.sugar)
        photo(PhotoResult.Found(FilledLabel(Label(pack = "200", packIn = Measure.ML), setOf(LabelField.PACK))))
        assertEquals(Label(pack = "200", packIn = Measure.ML), drink.label)
        drink.confirm()
        assertTrue("the sugar is asked for", drink.answer is LabelAnswer.Ask)
    }

    @Test
    fun `typing while the photo is read keeps the typed numbers`() {
        drink.startReading()
        drink.change(Label(sugar = "5"))
        drink.onRead(PhotoResult.Found(filled))
        assertEquals("5", drink.label.sugar)
        assertTrue(drink.fromPhoto.isEmpty())
        drink.startReading()
        drink.clear()
        drink.onRead(PhotoResult.Found(filled))
        assertEquals("the page was left", Label(), drink.label)
    }

    @Test
    fun `an unsure serving is asked only when it is on the page`() {
        photo(PhotoResult.Found(filled.copy(unsure = setOf(LabelField.SERVING))))
        drink.confirm()
        assertTrue("${drink.answer}", drink.answer is LabelAnswer.Sugar)
        drink.change(drink.label.copy(per = Per.SERVING))
        drink.agree(setOf(LabelField.SUGAR))
        drink.confirm()
        assertEquals(LabelAnswer.Ask(LabelField.SERVING, LabelProblem.NOT_CHECKED), drink.answer)
    }

    @Test
    fun `the page says what happens and what to do`() {
        drink.startReading()
        show()
        compose.onNodeWithText("Reading…").assertIsNotEnabled()
        val said =
            mapOf(
                PhotoFailure.NOT_OPENED to "try another one",
                PhotoFailure.TOO_SMALL to "Go closer",
                PhotoFailure.TOO_DARK to "Go into the light",
                PhotoFailure.TOO_BRIGHT to "Turn the pack away",
                PhotoFailure.BLURRED to "Hold the phone still",
                PhotoFailure.NOTHING_FOUND to "type the numbers",
                PhotoFailure.NO_READER to "type the numbers",
            )
        assertEquals(PhotoFailure.entries.toSet(), said.keys)
        for ((why, words) in said) {
            compose.runOnUiThread { photo(PhotoResult.Failed(why)) }
            compose.onNodeWithTag("photo").assertExists()
            compose
                .onNode(
                    hasText(words, substring = true) and hasAnyAncestor(hasTestTag("photo")),
                ).performScrollTo()
                .assertExists()
            compose.onNodeWithText("Take a photo").assertExists()
        }
    }
}
