package io.github.coder7657.epihealth

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.Confidence
import io.github.coder7657.epihealth.core.FilledLabel
import io.github.coder7657.epihealth.core.GreyPicture
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.LabelUnit
import io.github.coder7657.epihealth.core.LabelValue
import io.github.coder7657.epihealth.core.Loaded
import io.github.coder7657.epihealth.core.Loading
import io.github.coder7657.epihealth.core.Nutrient
import io.github.coder7657.epihealth.core.Per
import io.github.coder7657.epihealth.core.ReadLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A photo with numbers, but without sugar or size. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComparePhotoNumbersTest {
    @get:Rule
    val compose = createComposeRule()

    private val tools = DayTools()

    private val protein = LabelValue(Nutrient.PROTEIN, 3.0, LabelUnit.G, Per.HUNDRED_G, Confidence.SURE)
    private val sodium = LabelValue(Nutrient.SODIUM, 40.0, LabelUnit.MG, Per.SERVING, Confidence.SURE)
    private val found = PhotoResult.Found(FilledLabel(), ReadLabel(listOf(protein, sodium)))

    private fun show(page: Page) {
        val known =
            Known(
                Loading(Loaded(AnswerReader.city(Answers.CITY), 0)),
                Loading(Loaded(AnswerReader.zones(Answers.NO_ZONES), 0)),
            )
        listOf(Page.DETAILS, page).forEach(tools::open)
        compose.setContent {
            EpiHealthTheme {
                val state = ScreenState(known.reportAt(0), "Ahmedabad", Access.PRECISE, false)
                EpiHealthScreen(state, Actions(), tools)
            }
        }
    }

    private fun see(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    @Test
    fun `the reader keeps them instead of saying nothing was found`() =
        runBlocking {
            // Sharp black and white squares, so the picture itself is good.
            val grey = ByteArray(1200 * 1200) { if ((it / 1200 / 8 + it % 1200 / 8) % 2 == 0) 30 else 220.toByte() }
            val reader = PhotoReader({ "Nutrition information per 100 g\nProtein 3 g" }, Dispatchers.Unconfined)
            val result = reader.read { GreyPicture(1200, 1200, grey) }
            assertTrue("$result", result is PhotoResult.Found && result.read.values.isNotEmpty())
        }

    @Test
    fun `the label page shows every one, and takes them to the comparison`() {
        tools.drink.startReading()
        tools.drink.onRead(found)
        show(Page.LABEL)
        assertEquals(1, see("Protein: 3 g"))
        assertEquals(1, see("Sodium: 40 mg"))
        compose.onNodeWithText("Compare with another product").performScrollTo().performClick()
        assertEquals("3", tools.comparing.draft.entries[Nutrient.PROTEIN])
    }

    @Test
    fun `the compare page fills one column and names the rest`() {
        tools.comparing.startReading()
        tools.comparing.onRead(found)
        show(Page.COMPARE)
        assertEquals("3", tools.comparing.draft.entries[Nutrient.PROTEIN])
        assertEquals(1, see("Sodium: 40 mg"))
        assertEquals(0, see("Protein: 3 g"))
    }
}
