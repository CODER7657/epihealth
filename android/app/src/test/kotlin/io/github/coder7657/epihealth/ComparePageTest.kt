package io.github.coder7657.epihealth

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.CompareResult
import io.github.coder7657.epihealth.core.Comparison
import io.github.coder7657.epihealth.core.Confidence
import io.github.coder7657.epihealth.core.FilledLabel
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Label
import io.github.coder7657.epihealth.core.LabelField
import io.github.coder7657.epihealth.core.LabelSize
import io.github.coder7657.epihealth.core.LabelUnit
import io.github.coder7657.epihealth.core.LabelValue
import io.github.coder7657.epihealth.core.Loaded
import io.github.coder7657.epihealth.core.Loading
import io.github.coder7657.epihealth.core.Measure
import io.github.coder7657.epihealth.core.Nutrient
import io.github.coder7657.epihealth.core.Per
import io.github.coder7657.epihealth.core.ReadLabel
import io.github.coder7657.epihealth.core.SugarKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun value(
    nutrient: Nutrient,
    amount: Double,
    per: Per? = Per.HUNDRED_G,
    unit: LabelUnit = LabelUnit.G,
    confidence: Confidence = Confidence.SURE,
) = LabelValue(nutrient, amount, unit, per, confidence)

private fun found(vararg values: LabelValue) =
    PhotoResult.Found(FilledLabel(found = setOf(LabelField.SUGAR)), ReadLabel(values.toList()))

@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComparePageTest {
    @get:Rule
    val compose = createComposeRule()

    private val tools = DayTools()
    private val comparing get() = tools.comparing
    private var turned by mutableStateOf(0)

    private fun enter(
        sugar: String,
        per: Per = Per.HUNDRED_G,
        size: String = "",
        measure: Measure? = null,
    ) {
        comparing.change(ProductDraft(per, measure, size, mapOf(Nutrient.TOTAL_SUGAR to sugar)))
        comparing.confirm()
    }

    private fun sugar() =
        (comparing.products.results() as CompareResult.Valid)
            .value
            .first { it.nutrient == Nutrient.TOTAL_SUGAR }
            .per100.outcome

    private fun show(fontScale: Float = 1f) {
        val known =
            Known(
                Loading(Loaded(AnswerReader.city(Answers.CITY), 0)),
                Loading(Loaded(AnswerReader.zones(Answers.NO_ZONES), 0)),
            )
        listOf(Page.DETAILS, Page.COMPARE).forEach(tools::open)
        compose.setContent {
            key(turned) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    EpiHealthTheme {
                        EpiHealthScreen(
                            ScreenState(known.reportAt(0), "Ahmedabad", Access.PRECISE, false),
                            Actions(),
                            tools,
                        )
                    }
                }
            }
        }
    }

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    private fun field(name: String) = compose.onNode(hasSetTextAction() and hasContentDescription(name))

    private fun see(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    @Test
    fun `typed numbers give the result, and swapped products swap the words`() {
        show()
        tap("100 g")
        field("Total sugar (g)").performScrollTo().performTextReplacement("5")
        tap("Confirm first product")
        tap("100 g")
        field("Total sugar (g)").performScrollTo().performTextReplacement("12.5")
        tap("Confirm second product")
        assertEquals(1, see("First product has less"))
        assertEquals(0, see("Second product has less"))
        assertEquals(1, see("First product, 5 g per 100 g"))
        assertEquals("neither has them", 0, see("not on the label"))
        tap("Change first product")
        field("Total sugar (g)").performScrollTo().performTextReplacement("20")
        tap("Confirm first product")
        assertEquals(1, see("Second product has less"))
        assertEquals(0, see("First product has less"))
    }

    @Test
    fun `what only one label has is shown, and what neither has is left out`() {
        show()
        tap("100 g")
        field("Total sugar (g)").performScrollTo().performTextReplacement("5")
        tap("Confirm first product")
        tap("100 g")
        field("Salt (g)").performScrollTo().performTextReplacement("0")
        tap("Confirm second product")
        assertEquals(1, see("Second product, not on the label"))
        assertEquals("salt, and the sodium in it", 2, see("First product, not on the label"))
        assertEquals("none is an amount too", 1, see("Second product, 0 g per 100 g"))
        for (name in listOf("Added sugar", "Trans fat", "Energy")) assertEquals(name, 0, see(name))
    }

    @Test
    fun `g against ml and a pack without a size cannot be compared`() {
        enter("5")
        enter("5", Per.HUNDRED_ML)
        assertEquals(Comparison.CANNOT_COMPARE, sugar())
        show()
        assertEquals(1, see("one is in g, one in ml"))
        compose.runOnIdle {
            comparing.replace(io.github.coder7657.epihealth.core.ProductSide.B)
            enter("5", Per.PACK)
        }
        compose.waitForIdle()
        assertEquals(Comparison.CANNOT_COMPARE, sugar())
        assertEquals(1, see("the serving or pack size is needed"))
    }

    @Test
    fun `a pack with a size is compared per 100 and says calculated`() {
        enter("10")
        enter("30", Per.PACK, "200", Measure.G)
        assertEquals(Comparison.LOWER, sugar())
        show()
        assertEquals(1, see("15 g per 100 g (calculated)"))
    }

    @Test
    fun `equal by the printed rounding is the same`() {
        enter("10")
        enter("10.4")
        assertEquals(Comparison.SAME, sugar())
    }

    @Test
    fun `missing and doubtful input is refused with words`() {
        comparing.confirm()
        assertEquals(DraftProblem.NoBasis, comparing.problem)
        comparing.change(ProductDraft(Per.HUNDRED_G))
        comparing.confirm()
        assertEquals(DraftProblem.NoNumber, comparing.problem)
        for (bad in listOf("1,000", "abc", "-1", "101", "9".repeat(50))) {
            enter(bad)
            assertTrue(bad, comparing.problem is DraftProblem.Wrong)
            assertNull(bad, comparing.products.first.label)
        }
        enter("2", Per.SERVING, "30")
        assertEquals(DraftProblem.NoMeasure, comparing.problem)
        enter("0,125")
        assertNotNull(comparing.products.first.label)
    }

    @Test
    fun `a photo fills one column and unsure numbers need a yes`() {
        show()
        compose.runOnIdle {
            comparing.startReading()
            comparing.onRead(
                found(
                    value(Nutrient.TOTAL_SUGAR, 8.0, confidence = Confidence.CHECK),
                    value(Nutrient.SODIUM, 0.2),
                    value(Nutrient.TOTAL_SUGAR, 24.0, Per.SERVING),
                ),
            )
        }
        assertEquals(mapOf(Nutrient.TOTAL_SUGAR to "8", Nutrient.SODIUM to "200"), comparing.draft.entries)
        tap("Confirm first product")
        assertEquals(DraftProblem.NotChecked, comparing.problem)
        tap("Yes, it’s right")
        tap("Confirm first product")
        assertNotNull(comparing.products.first.label)
    }

    @Test
    fun `a failed or late photo changes nothing`() {
        comparing.change(ProductDraft(Per.HUNDRED_G, entries = mapOf(Nutrient.PROTEIN to "3")))
        val typed = comparing.draft
        comparing.startReading()
        comparing.onRead(PhotoResult.Failed(PhotoFailure.BLURRED))
        assertEquals(typed, comparing.draft)
        comparing.startReading()
        comparing.change(typed.copy(entries = mapOf(Nutrient.PROTEIN to "4")))
        comparing.onRead(found(value(Nutrient.PROTEIN, 9.0)))
        assertEquals("4", comparing.draft.entries[Nutrient.PROTEIN])
    }

    @Test
    fun `turning the phone and going back lose nothing`() {
        enter("5")
        show()
        tap("100 ml")
        field("Protein (g)").performScrollTo().performTextReplacement("3")
        compose.runOnIdle { turned++ }
        compose.onNode(hasText("Second product")).assertExists()
        assertEquals(1, see("3"))
        compose.runOnIdle { tools.back() }
        compose.runOnIdle { tools.open(Page.COMPARE) }
        assertEquals("3", comparing.draft.entries[Nutrient.PROTEIN])
        assertEquals(Per.HUNDRED_ML, comparing.draft.per)
        assertNotNull(comparing.products.first.label)
    }

    @Test
    fun `keeping the old product undoes the changes`() {
        enter("5")
        enter("6")
        show()
        tap("Change second product")
        tap("Empty all boxes")
        assertTrue(comparing.draft.isEmpty)
        tap("Keep this product")
        tap("Change second product")
        assertEquals("6", comparing.draft.entries[Nutrient.TOTAL_SUGAR])
    }

    @Test
    fun `25 g and 25 ml are two products`() {
        val solid = ProductDraft(Per.SERVING, Measure.G, "25", mapOf(Nutrient.PROTEIN to "3"))
        comparing.start(solid)
        comparing.start(solid)
        assertNull(comparing.offered)
        comparing.start(solid.copy(measure = Measure.ML))
        assertEquals(Measure.ML, comparing.offered?.measure)
    }

    @Test
    fun `the confirmed label starts the comparison and never replaces one unasked`() {
        val drink = tools.drink
        drink.change(Label(SugarKind.ADDED, "7", Per.HUNDRED_ML, pack = "250", packIn = Measure.ML))
        comparing.start(draftOfLabel(drink))
        assertEquals(mapOf(Nutrient.ADDED_SUGAR to "7"), comparing.draft.entries)
        comparing.confirm()
        comparing.start(draftOfLabel(drink))
        assertNull("the same label asks nothing", comparing.offered)
        drink.change(drink.label.copy(sugar = "9"))
        comparing.start(draftOfLabel(drink))
        show()
        tap("Keep the old comparison")
        assertNotNull(comparing.products.first.label)
        compose.runOnIdle { comparing.start(draftOfLabel(drink)) }
        tap("Start a new comparison")
        assertNull(comparing.products.first.label)
        assertEquals("9", comparing.draft.entries[Nutrient.ADDED_SUGAR])
    }

    @Test
    fun `the label page's photo brings the other numbers of the same column`() {
        val label = Label(SugarKind.TOTAL, "8", Per.HUNDRED_G)
        tools.drink.startReading()
        tools.drink.onRead(
            PhotoResult.Found(
                FilledLabel(label, setOf(LabelField.SUGAR, LabelField.KIND, LabelField.PER)),
                ReadLabel(
                    listOf(value(Nutrient.TRANS_FAT, 1.5), value(Nutrient.PROTEIN, 4.0, Per.SERVING)),
                    LabelSize(30.0, Measure.G, Confidence.SURE),
                ),
            ),
        )
        assertEquals(
            mapOf(Nutrient.TRANS_FAT to "1.5", Nutrient.TOTAL_SUGAR to "8"),
            draftOfLabel(tools.drink).entries,
        )
    }

    @Test
    fun `the label page and More lead here, and the camera button asks for a photo`() {
        var taken = 0
        tools.drink.change(Label(SugarKind.TOTAL, "7", Per.HUNDRED_ML, pack = "250", packIn = Measure.ML))
        tools.drink.confirm()
        listOf(Page.DETAILS, Page.LABEL, Page.SUGAR).forEach(tools::open)
        val known =
            Known(
                Loading(Loaded(AnswerReader.city(Answers.CITY), 0)),
                Loading(Loaded(AnswerReader.zones(Answers.NO_ZONES), 0)),
            )
        compose.setContent {
            EpiHealthTheme {
                val state = ScreenState(known.reportAt(0), "Ahmedabad", Access.PRECISE, false)
                EpiHealthScreen(state, Actions(takePhoto = { taken++ }), tools)
            }
        }
        tap("Compare with another product")
        assertEquals(Page.COMPARE, tools.page)
        assertEquals(mapOf(Nutrient.TOTAL_SUGAR to "7"), comparing.draft.entries)
        tap("Take a photo")
        assertEquals(1, taken)
        compose.runOnIdle {
            tools.back()
            tools.back()
            tools.back()
        }
        tap("Compare two products")
        assertEquals(Page.COMPARE, tools.page)
    }

    @Test
    fun `a new column empties the size, and a photo without numbers keeps the typed ones`() {
        comparing.change(ProductDraft(Per.SERVING))
        comparing.change(comparing.draft.copy(size = "30", measure = Measure.G))
        comparing.change(comparing.draft.copy(per = Per.PACK))
        assertEquals("", comparing.draft.size)
        assertNull(comparing.draft.measure)
        val typed = comparing.draft
        comparing.startReading()
        comparing.onRead(found())
        assertEquals(typed, comparing.draft)
        assertEquals(PhotoStep.Done(PhotoResult.Failed(PhotoFailure.NOTHING_FOUND)), comparing.photo)
    }

    @Test
    fun `large text keeps every control usable and the screen reader has words`() {
        show(fontScale = 2f)
        compose.onNodeWithText("Confirm first product").performScrollTo().assertHeightIsAtLeast(48.dp)
        field("Saturated fat (g)").performScrollTo().assertHeightIsAtLeast(48.dp)
        tap("Confirm first product")
        compose
            .onNode(
                hasText("Choose", substring = true) and SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion),
            ).assertExists()
    }
}
