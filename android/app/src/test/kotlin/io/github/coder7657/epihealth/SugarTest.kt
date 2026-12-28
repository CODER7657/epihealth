package io.github.coder7657.epihealth

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Label
import io.github.coder7657.epihealth.core.Loaded
import io.github.coder7657.epihealth.core.Loading
import io.github.coder7657.epihealth.core.Measure
import io.github.coder7657.epihealth.core.Overlay
import io.github.coder7657.epihealth.core.Per
import io.github.coder7657.epihealth.core.SugarKind
import io.github.coder7657.epihealth.core.Whereabouts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SugarTest {
    @get:Rule
    val compose = createComposeRule()

    private val tools = DayTools()
    private val sample =
        Label(SugarKind.ADDED, "10.6", Per.HUNDRED_ML, pack = "250", packIn = Measure.ML)

    private fun state(conditions: String? = Answers.CONDITIONS): ScreenState {
        val answer = conditions?.let { Loaded(AnswerReader.conditions(it, Area(230, 726)), 0L) }
        val known =
            Known(
                Loading(Loaded(AnswerReader.city(Answers.CITY), 0)),
                Loading(Loaded(AnswerReader.zones(Answers.NO_ZONES), 0)),
                if (answer == null) Loading(failed = true) else Loading(answer),
                where = Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, 0)!!),
            )
        return ScreenState(
            known.copy(conditionsArea = known.weatherPlace()).reportAt(0),
            "Ahmedabad",
            Access.PRECISE,
            false,
        )
    }

    private fun show(state: ScreenState = state()) =
        compose.setContent { EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) } }

    private fun showResult(
        label: Label,
        state: ScreenState = state(),
    ) {
        tools.drink.change(label)
        tools.drink.confirm()
        listOf(Page.DETAILS, Page.LABEL, Page.SUGAR).forEach(tools::open)
        show(state)
    }

    private fun words() =
        compose
            .onNodeWithTag("status")
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .single()

    private fun type(
        name: String,
        text: String,
    ) = compose
        .onNode(
            hasSetTextAction() and hasContentDescription(name),
        ).performScrollTo()
        .performTextReplacement(text)

    private fun confirm() = compose.onNodeWithText("These are right").performScrollTo().performClick()

    private fun question(text: String) =
        compose.onNode(hasText(text, substring = true)).performScrollTo().assertExists()

    @Test
    fun `from the first page to the cubes and back, by typing`() {
        show()
        compose.onNodeWithText("What to do").performClick()
        compose.onNodeWithText("Check a food label").performScrollTo().performClick()
        confirm()
        question("is it added or total sugar?")
        assertEquals(Page.LABEL, tools.page)
        compose
            .onNodeWithText(
                "Added sugar",
            ).performScrollTo()
            .assertIsNotSelected()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
            .assertIsSelected()
        compose.onAllNodesWithText("is it added or total sugar?", substring = true).assertCountEquals(0)
        type("Sugar", "10.6")
        compose.onNodeWithText("100 ml").performScrollTo().performClick()
        type("Size of the whole pack", "250")
        confirm()
        question("Size of the whole pack: is it ml or g?")
        compose.runOnIdle { tools.drink.change(tools.drink.label.copy(packIn = Measure.ML)) }
        assertEquals("only what was typed", sample, tools.drink.label)
        confirm()
        assertEquals(Page.SUGAR, tools.page)
        assertTrue(
            words(),
            words().startsWith(
                "This drink. 6½ cubes of sugar. 26.5 g of added sugar in the whole pack. One cube is 4 g.",
            ),
        )
        compose.onNodeWithText("Back to my day").performClick()
        assertEquals(Page.MAIN, tools.page)
        assertEquals("the next drink starts empty", Label(), tools.drink.label)
    }

    @Test
    fun `a changed number must be checked again`() {
        tools.drink.change(sample)
        tools.drink.confirm()
        tools.drink.change(sample.copy(sugar = "11"))
        assertNull(tools.drink.answer)
    }

    @Test
    fun `back goes to the numbers, which are still there`() {
        showResult(sample)
        compose.runOnIdle { tools.back() }
        compose.onNodeWithTag("label").assertExists()
        compose.onNode(hasText("10.6")).assertExists()
    }

    @Test
    fun `one serving is never called the drink, and total sugar never added`() {
        showResult(Label(SugarKind.TOTAL, "12", Per.SERVING))
        assertEquals(
            "One serving. 3 cubes of sugar. 12 g of sugar in total. You checked this number. Type the size of the pack to see all of it.",
            words(),
        )
    }

    @Test
    fun `the sum for a pack is never called what was typed`() {
        showResult(sample)
        for (kind in SugarKind.entries) {
            compose.runOnIdle {
                tools.drink.change(sample.copy(kind = kind))
                tools.drink.confirm()
            }
            compose.waitForIdle()
            assertTrue(words(), "26.5 g of" in words() && "typed" !in words() && "One cube is 4 g." in words())
        }
    }

    @Test
    fun `none, a little, a half and one are said right`() {
        showResult(sample.copy(sugar = "0"))
        val expected =
            mapOf(
                "0" to "0 cubes of added sugar. 0 g",
                "0.1" to "Under ½ a cube of sugar. 0.3 g",
                "0.8" to "½ a cube of sugar. 2 g",
                "1.6" to "1 cube of sugar. 4 g",
                "14" to "9 cubes of sugar. 35 g",
            )
        for ((typed, said) in expected) {
            compose.runOnIdle {
                tools.drink.change(sample.copy(sugar = typed))
                tools.drink.confirm()
            }
            compose.waitForIdle()
            assertTrue(words(), said in words())
        }
    }

    @Test
    fun `above seven cubes the page says that the picture shows only seven`() {
        val note = "The picture shows 7 of them."
        showResult(sample.copy(sugar = "11.2"))
        assertTrue(words(), "7 cubes" in words() && note !in words())
        for ((typed, cubes) in listOf("11.8" to "7½ cubes", "14" to "9 cubes", "100" to "62½ cubes")) {
            compose.runOnIdle {
                tools.drink.change(sample.copy(sugar = typed))
                tools.drink.confirm()
            }
            compose.waitForIdle()
            assertTrue(words(), cubes in words() && note in words())
        }
        compose.runOnIdle { tools.choices.choosePicture(false) }
        compose.waitForIdle()
        assertTrue("without a picture: ${words()}", note !in words())
    }

    @Test
    fun `the size of a serving is asked for only when the sugar is counted for one`() {
        tools.open(Page.LABEL)
        show()
        val serving = hasSetTextAction() and hasContentDescription("Size of one serving")
        compose.onAllNodes(serving).assertCountEquals(0)
        for ((per, fields) in listOf("One serving" to 1, "100 ml" to 0, "One serving" to 1, "100 g" to 0)) {
            compose.onNodeWithText(per).performScrollTo().performClick()
            compose.onAllNodes(serving).assertCountEquals(fields)
        }
    }

    @Test
    fun `the official words about drinks stand there in the heat, with their source`() {
        showResult(sample)
        compose
            .onNodeWithText(
                "Avoid alcohol, tea, coffee and carbonated soft drinks or drinks with large amount of sugar- as " +
                    "these actually, lead to loss of more body fluid or may cause stomach cramps",
            ).assertExists()
        compose.onNodeWithText("Health Ministry, India").assertExists()
    }

    @Test
    fun `without a heat warning, or when it can't be checked, nothing is said about heat`() {
        showResult(sample, state(Answers.CALM))
        compose.onAllNodesWithText("Avoid alcohol", substring = true).assertCountEquals(0)
        assertTrue(words(), "limit" !in words() && "healthy" !in words())
    }

    @Test
    fun `an unknown day says nothing about heat either`() {
        showResult(sample, state(null))
        compose.onAllNodesWithText("Avoid alcohol", substring = true).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp", fontScale = 2f)
    fun `with very large text every word and button can be reached`() {
        showResult(sample)
        compose.onNodeWithText("Back to my day").performScrollTo().assertHeightIsAtLeast(56.dp)
        compose.runOnIdle { tools.back() }
        for (name in listOf("Total sugar", "One serving", "These are right")) {
            compose.onNodeWithText(name).performScrollTo().assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun `the page can be read on its colour`() {
        assertTrue(contrast(SUGAR_PAINT.back, SUGAR_PAINT.text) >= 5.3f)
        assertTrue(contrast(SUGAR_PAINT.glow, SUGAR_PAINT.text) >= 4.5f)
    }

    /** Which of the seven cubes are drawn, by a colour for each. */
    private fun drawn(
        cubes: Double,
        fall: Float = 1f,
        isBroken: Boolean = false,
    ): List<Int> {
        val pictures =
            DayPictures(CoroutineScope(Dispatchers.Unconfined), false, Dispatchers.Unconfined) { name, _ ->
                val index = name.removePrefix("cube").toIntOrNull().takeIf { name.startsWith("cube") }
                when {
                    index != null && isBroken -> {
                        null
                    }

                    index != null -> {
                        Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply {
                            eraseColor(
                                Color.rgb(
                                    200,
                                    20 * index,
                                    7,
                                ),
                            )
                        }
                    }

                    name.startsWith("w") -> {
                        Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
                    }

                    else -> {
                        null
                    }
                }
            }
        pictures.addCubes()
        pictures.aim(12.0)
        val target = Bitmap.createBitmap(780, 1560, Bitmap.Config.ARGB_8888)
        val moment =
            Moment().apply {
                hour = 9.5
                this.cubes = cubes
                this.fall = fall
            }
        val scene = Scene(null, Overlay.NONE, Spot.CUBES, isHeatDay = false)
        ScenePainter(
            RingPainter(RingWords(emptyMap(), "am", "pm"), null),
        ).draw(Canvas(target), scene, moment, pictures, null)
        val pixels = IntArray(780 * 1560).also { target.getPixels(it, 0, 780, 0, 0, 780, 1560) }.toSet()
        return (0..6).filter { Color.rgb(200, 20 * it, 7) in pixels }
    }

    @Test
    fun `the picture shows as many cubes as the words say, up to seven`() {
        assertEquals(emptyList<Int>(), drawn(0.0))
        assertEquals(listOf(6), drawn(0.5))
        assertEquals(listOf(0, 1), drawn(2.0))
        assertEquals(listOf(0, 1, 6), drawn(2.5))
        assertEquals((0..5).toList(), drawn(6.0))
        for (many in listOf(6.5, 7.0, 7.5, 60.0)) assertEquals((0..6).toList(), drawn(many))
        assertEquals("before they fall", emptyList<Int>(), drawn(6.5, fall = 0f))
        assertEquals("a missing picture is left out", emptyList<Int>(), drawn(6.5, isBroken = true))
    }

    @Test
    fun `the seven pictures are in the app`() {
        val read = DayPictures.reader(ApplicationProvider.getApplicationContext<Application>().assets)
        for (index in 0..6) assertTrue("cube$index", read("cube$index", false)!!.width in 60..200)
    }

    @Test
    fun `words only when the picture is off`() {
        tools.choices.choosePicture(false)
        showResult(sample)
        compose.onAllNodesWithTag("cubes").assertCountEquals(0)
        compose.onNodeWithText("Back to my day").assertExists()
    }
}
