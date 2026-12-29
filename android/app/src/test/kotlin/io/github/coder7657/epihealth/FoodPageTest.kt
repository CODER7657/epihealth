package io.github.coder7657.epihealth

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.CompareField
import io.github.coder7657.epihealth.core.Confidence
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Label
import io.github.coder7657.epihealth.core.LabelField
import io.github.coder7657.epihealth.core.LabelSize
import io.github.coder7657.epihealth.core.LabelUnit
import io.github.coder7657.epihealth.core.LabelValue
import io.github.coder7657.epihealth.core.Measure
import io.github.coder7657.epihealth.core.Nutrient
import io.github.coder7657.epihealth.core.Per
import io.github.coder7657.epihealth.core.ReadLabel
import io.github.coder7657.epihealth.core.SugarKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp")
class FoodPageTest {
    @get:Rule
    val compose = createComposeRule()

    private val tools = DayTools()
    private val food = tools.drink.food

    private fun show(
        fontScale: Float = 1f,
        page: Page = Page.FOOD,
    ) {
        tools.open(page)
        val state = ScreenState(Known().reportAt(0), null, Access.NONE, false)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) }
            }
        }
    }

    private fun value(
        nutrient: Nutrient,
        value: Double,
        unit: LabelUnit = LabelUnit.G,
        confidence: Confidence = Confidence.SURE,
    ) = LabelValue(nutrient, value, unit, Per.HUNDRED_G, confidence)

    private val everything =
        ReadLabel(
            listOf(
                value(Nutrient.TOTAL_SUGAR, 20.0),
                value(Nutrient.ADDED_SUGAR, 0.0),
                value(Nutrient.SALT, 30.0),
                value(Nutrient.SATURATED_FAT, 4.0),
                value(Nutrient.TRANS_FAT, 0.0),
                value(Nutrient.TOTAL_FAT, 9.0),
                value(Nutrient.ENERGY, 450.0, LabelUnit.KCAL),
                value(Nutrient.PROTEIN, 7.0),
            ),
            serving = LabelSize(50.0, Measure.G, Confidence.SURE),
            pack = LabelSize(100.0, Measure.G, Confidence.SURE),
            ingredients = listOf("Wheat flour", "Sugar"),
            additives = listOf("INS 330"),
        )

    private fun confirm() = compose.onNodeWithText("These numbers are right").performScrollTo().performClick()

    private fun sees(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()

    private fun never(text: String) = compose.onAllNodesWithText(text, substring = true).assertCountEquals(0)

    @Test
    fun `nothing about the food shows before the numbers are confirmed`() {
        food.fill(everything)
        show()
        never("For adults")
        never(Lines.L04.words)
        sees("We have no checked official text for additives yet.")
        sees("INS 330")
        sees("Wheat flour")
    }

    @Test
    fun `every nutrient has its amounts and its official lines, in large letters too`() {
        food.fill(everything)
        show(fontScale = 2f)
        confirm()
        sees("Per 100 g: 20 g")
        sees("One serving: 10 g (calculated)")
        sees("Whole pack: 20 g (calculated)")
        sees("One serving: 0 g (calculated)")
        sees("Per 100 g: 450 kcal")
        sees("We have no checked official daily figure for energy.")
        sees("one serving has 300% of the day’s limit of 5 g salt (2000 mg sodium)")
        sees("the whole pack has 600%")
        sees("That is more than the limit for a whole day.")
        for (line in listOf("01", "02", "03", "04", "05", "07", "08", "09", "10", "11", "14", "15", "16")) {
            sees(Lines.all.single { it.id == "L$line" }.words)
        }
        for (verdict in listOf("healthy", "safe")) {
            compose.onAllNodesWithText("This is $verdict", substring = true).assertCountEquals(0)
        }
    }

    @Test
    fun `an unsure number must be agreed to, and a change takes the results away`() {
        food.fill(
            ReadLabel(
                listOf(value(Nutrient.SALT, 1.0, confidence = Confidence.CHECK)),
                pack = LabelSize(40.0, Measure.G, Confidence.CHECK),
            ),
        )
        show()
        confirm()
        sees("Salt: please compare it with the pack")
        never("For adults")
        food.agree(Nutrient.SALT)
        food.agree(CompareField.PACK)
        confirm()
        sees("the whole pack has 8%")
        sees("One serving: Not known")
        compose
            .onNode(
                hasSetTextAction() and hasContentDescription("Salt"),
            ).performScrollTo()
            .performTextReplacement("")
        never("For adults")
        confirm()
        sees("Type at least one number from the label.")
        compose.onNodeWithText("Clear all numbers").performScrollTo().performClick()
        assertEquals(ReadLabel(), food.read)
    }

    @Test
    fun `typed numbers of the drink page come along, but never unsure ones or another column`() {
        food.take(Label(SugarKind.ADDED, "5", Per.HUNDRED_ML, pack = "500", packIn = Measure.ML), emptySet())
        assertEquals(mapOf(Nutrient.ADDED_SUGAR to "5"), food.entry.amounts)
        assertEquals("500", food.entry.pack)
        food.take(Label(SugarKind.TOTAL, "9", Per.SERVING), emptySet())
        assertNull(food.entry.amounts[Nutrient.TOTAL_SUGAR])
        food.clear()
        food.take(Label(SugarKind.TOTAL, "9", Per.SERVING), setOf(LabelField.SUGAR))
        assertEquals(emptyMap<Nutrient, String>(), food.entry.amounts)
    }

    @Test
    fun `the drink's page leads here, and a new drink starts empty`() {
        show(page = Page.LABEL)
        compose.onNodeWithText("All numbers on the label").performScrollTo().performClick()
        compose.onNode(hasText("The numbers are for")).assertExists()
        food.fill(everything)
        tools.drink.clear()
        assertEquals(emptyMap<Nutrient, String>(), food.entry.amounts)
        compose.onAllNodesWithTag("results").assertCountEquals(0)
    }
}
