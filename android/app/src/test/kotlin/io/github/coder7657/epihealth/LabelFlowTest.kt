package io.github.coder7657.epihealth

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.CompareField
import io.github.coder7657.epihealth.core.CompareResult
import io.github.coder7657.epihealth.core.Comparison
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Label
import io.github.coder7657.epihealth.core.LabelAnswer
import io.github.coder7657.epihealth.core.LabelField
import io.github.coder7657.epihealth.core.LabelReader
import io.github.coder7657.epihealth.core.Measure
import io.github.coder7657.epihealth.core.Nutrient
import io.github.coder7657.epihealth.core.Per
import io.github.coder7657.epihealth.core.ReadLabel
import io.github.coder7657.epihealth.core.SugarKind
import io.github.coder7657.epihealth.core.fill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** From the text of a photo through the label page, the page of all numbers and the comparison. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class LabelFlowTest {
    @get:Rule
    val compose = createComposeRule()

    private val tools = DayTools()
    private val drink = tools.drink
    private val food = drink.food
    private val comparing = tools.comparing

    private val biscuit =
        """
        Nutritional information
        Serving size: 50 g
        Per 100 g   Per serving
        Sodium (mg) 400.5 200.3
        Total Sugars (g) 24.6 12.3
        Net quantity: 100 g
        Ingredients: Wheat flour, Sugar, INS 330
        """.trimIndent()

    private fun found(text: String) = LabelReader.read(text).let { PhotoResult.Found(it.fill(), it) }

    private fun photo(text: String = biscuit) {
        drink.startReading()
        drink.onRead(found(text))
        drink.agree(LabelField.entries.toSet())
    }

    private fun comparePhoto(text: String) {
        comparing.startReading()
        comparing.onRead(found(text))
        comparing.draft.unsure.forEach(comparing::agree)
    }

    private fun show(page: Page) {
        listOf(Page.DETAILS, page).forEach(tools::open)
        val state = ScreenState(Known().reportAt(0), null, Access.NONE, false)
        compose.setContent { EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) } }
    }

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    private fun type(
        field: String,
        text: String,
    ) = compose
        .onNode(hasSetTextAction() and hasContentDescription(field))
        .performScrollTo()
        .performTextReplacement(text)

    private fun see(text: String) = compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size

    private fun outcome() =
        (comparing.products.results() as CompareResult.Valid)
            .value
            .first { it.nutrient == Nutrient.TOTAL_SUGAR }
            .per100.outcome

    @Test
    fun `typing over the sugar of a photo keeps nothing of it unless it is the same product`() {
        photo()
        show(Page.LABEL)
        type("Sugar", "5")
        assertEquals(mapOf(Nutrient.TOTAL_SUGAR to "5"), draftOfLabel(drink).entries)
        tap("All numbers on the label")
        assertEquals(0, see("INS 330"))
        tap("These numbers are right")
        assertEquals(0, see("Per 100 g: 400.5 mg"))
        tap("No, another product")
        assertEquals(ReadLabel(), food.read)
        assertEquals(emptyMap<Nutrient, String>(), food.entry.amounts)
        assertEquals(Label(sugar = "5"), drink.label)
        assertEquals(0, see("Yes, the same product"))
    }

    @Test
    fun `a corrected sugar of the same product keeps the other numbers`() {
        photo()
        show(Page.LABEL)
        type("Sugar", "25.6")
        tap("Yes, the same product")
        assertEquals("400.5", draftOfLabel(drink).entries[Nutrient.SODIUM])
        assertEquals("25.6", draftOfLabel(drink).entries[Nutrient.TOTAL_SUGAR])
        tap("All numbers on the label")
        assertEquals("25.6", food.entry.amounts[Nutrient.TOTAL_SUGAR])
        assertEquals("400.5", food.entry.amounts[Nutrient.SODIUM])
        assertEquals("under the ingredients and under the additives", 2, see("INS 330"))
    }

    @Test
    fun `after the numbers were confirmed another sugar asks again, also without a photo`() {
        drink.change(Label(SugarKind.TOTAL, "9", Per.HUNDRED_G, pack = "200", packIn = Measure.G))
        food.take(drink.label, drink.unsure)
        food.change(food.entry.copy(amounts = food.entry.amounts + (Nutrient.SODIUM to "300")))
        drink.confirm()
        show(Page.LABEL)
        type("Sugar", "3")
        tap("No, another product")
        assertEquals("3", drink.label.sugar)
        assertEquals(mapOf(Nutrient.TOTAL_SUGAR to "3"), draftOfLabel(drink).entries)
        assertEquals("also what was typed for the old one", Label(sugar = "3"), drink.label)
        tap("All numbers on the label")
        assertEquals(emptyMap<Nutrient, String>(), food.entry.amounts)
    }

    @Test
    fun `another product on the page of all numbers keeps only what was typed`() {
        photo()
        show(Page.FOOD)
        type("Sodium", "10")
        tap("No, another product")
        assertEquals(mapOf(Nutrient.SODIUM to "10"), food.entry.amounts)
        assertEquals(ReadLabel(), food.read)
        assertEquals(Label(), drink.label)
    }

    @Test
    fun `a new photo without sugar takes the typed numbers of the old product away`() {
        drink.change(Label(SugarKind.TOTAL, "9", Per.HUNDRED_G, pack = "200", packIn = Measure.G))
        photo("Per 100 g\nProtein 3.5 g")
        assertEquals(Label(), drink.label)
        assertEquals(listOf(Nutrient.PROTEIN), drink.read.values.map { it.nutrient })
    }

    @Test
    fun `the label page has one tap for the next product`() {
        photo()
        show(Page.LABEL)
        tap("Empty all boxes")
        assertEquals(Label(), drink.label)
        assertEquals(ReadLabel(), food.read)
        assertEquals(0, see("Empty all boxes"))
    }

    @Test
    fun `emptied boxes of the comparison leave no number of the photo behind`() {
        comparePhoto(biscuit)
        show(Page.COMPARE)
        assertEquals(1, see("Numbers read from the photo"))
        tap("Empty all boxes")
        assertEquals(0, see("Numbers read from the photo"))
        assertTrue(comparing.draft.isEmpty)
    }

    @Test
    fun `typing over a photo's number in the comparison asks before the rest counts`() {
        comparePhoto(biscuit)
        show(Page.COMPARE)
        type("Total sugar (g)", "5")
        tap("Confirm first product")
        assertEquals(null, comparing.products.first.label)
        tap("No, another product")
        assertEquals(mapOf(Nutrient.TOTAL_SUGAR to "5"), comparing.draft.entries)
        assertEquals(0, see("Numbers read from the photo"))
    }

    @Test
    fun `the other kind of sugar brings its own number from the photo`() {
        photo("Per 100 g\nCarbohydrate 20.5 g\nTotal Sugars 8.0 g\nAdded Sugars 2.0 g\nNet quantity: 100 g")
        val both = mapOf(Nutrient.TOTAL_SUGAR to "8", Nutrient.ADDED_SUGAR to "2", Nutrient.CARBOHYDRATE to "20.5")
        drink.change(drink.label.copy(kind = SugarKind.ADDED))
        assertEquals("2", drink.label.sugar)
        assertTrue("nobody agreed to this one yet", LabelField.SUGAR in drink.unsure)
        assertEquals(null, food.doubt)
        assertEquals(both, draftOfLabel(drink).entries)
        drink.agree(LabelField.entries.toSet())
        food.take(drink.label, drink.unsure)
        assertEquals(both - Nutrient.CARBOHYDRATE, food.entry.amounts)
        assertFalse("agreed to on the label page", Nutrient.ADDED_SUGAR in food.unsure)
        drink.change(drink.label.copy(kind = SugarKind.TOTAL))
        assertEquals("8", drink.label.sugar)
    }

    @Test
    fun `without a number of that kind the box is empty, and a typed one stays`() {
        photo()
        drink.change(drink.label.copy(kind = SugarKind.ADDED))
        assertEquals("", drink.label.sugar)
        drink.confirm()
        assertTrue("${drink.answer}", drink.answer is LabelAnswer.Ask)
        drink.change(drink.label.copy(kind = SugarKind.TOTAL))
        assertEquals("24.6", drink.label.sugar)
        drink.change(Label(SugarKind.TOTAL, "7", Per.HUNDRED_G))
        drink.change(drink.label.copy(kind = SugarKind.ADDED))
        assertEquals("7", drink.label.sugar)
    }

    @Test
    fun `after a failed photo the numbers of the one before are asked about again`() {
        photo()
        food.agree(Nutrient.SODIUM)
        drink.confirm()
        drink.startReading()
        drink.onRead(PhotoResult.Failed(PhotoFailure.BLURRED))
        assertEquals("nothing is taken away", "24.6", drink.label.sugar)
        assertEquals(null, drink.answer)
        drink.confirm()
        assertTrue("${drink.answer}", drink.answer is LabelAnswer.Ask)
        assertEquals(setOf(Nutrient.TOTAL_SUGAR, Nutrient.SODIUM), food.unsure)
        assertEquals(setOf(CompareField.SERVING, CompareField.PACK), food.unsureSizes)
        show(Page.LABEL)
        assertEquals(1, see("from the photo before"))
        tap("All numbers on the label")
        assertEquals(1, see("from the photo before"))
    }

    @Test
    fun `a failed photo leaves typed numbers as they are`() {
        drink.change(Label(SugarKind.TOTAL, "9", Per.HUNDRED_G, pack = "200", packIn = Measure.G))
        drink.startReading()
        drink.onRead(PhotoResult.Failed(PhotoFailure.BLURRED))
        show(Page.LABEL)
        assertEquals(0, see("from the photo before"))
        drink.confirm()
        assertTrue("${drink.answer}", drink.answer is LabelAnswer.Sugar)
    }

    @Test
    fun `the comparison asks again too after a failed photo`() {
        comparePhoto(biscuit)
        comparing.change(comparing.draft.copy(entries = comparing.draft.entries + (Nutrient.PROTEIN to "3")))
        for (result in listOf(PhotoResult.Failed(PhotoFailure.TOO_DARK), found("Net quantity: 500 ml"))) {
            comparing.draft.unsure.forEach(comparing::agree)
            comparing.startReading()
            comparing.onRead(result)
            assertEquals("$result", setOf<Nutrient?>(Nutrient.TOTAL_SUGAR, Nutrient.SODIUM), comparing.draft.unsure)
        }
        show(Page.COMPARE)
        assertEquals(1, see("from the photo before"))
        tap("Confirm first product")
        assertEquals(DraftProblem.NotChecked, comparing.problem)
    }

    @Test
    fun `a yes to one column says nothing about the same number in another one`() {
        photo("Per 100 g\nTotal Sugars 4.6 g")
        drink.change(drink.label.copy(per = Per.SERVING))
        drink.agree(LabelField.entries.toSet())
        food.take(drink.label, drink.unsure)
        assertEquals(Per.HUNDRED_G, food.entry.per)
        assertEquals(setOf(Nutrient.TOTAL_SUGAR), food.unsure)
    }

    @Test
    fun `a little sugar is not said to be none`() {
        drink.change(Label(SugarKind.TOTAL, "0.03", Per.HUNDRED_G, pack = "100", packIn = Measure.G))
        drink.confirm()
        show(Page.SUGAR)
        val little = "Less than 0.1 g of sugar in total in the whole pack"
        compose.onNode(hasContentDescription(little, substring = true)).assertExists()
    }

    @Test
    fun `another kind of sugar takes the old kind's number away`() {
        photo()
        drink.change(drink.label.copy(kind = SugarKind.ADDED))
        drink.change(drink.label.copy(sugar = "24.6"))
        assertEquals(
            mapOf(Nutrient.ADDED_SUGAR to "24.6", Nutrient.SODIUM to "400.5"),
            draftOfLabel(drink).entries,
        )
        food.take(drink.label, drink.unsure)
        assertEquals(
            mapOf(Nutrient.ADDED_SUGAR to "24.6", Nutrient.SODIUM to "400.5"),
            food.entry.amounts,
        )
    }

    @Test
    fun `a number corrected on the page of all numbers is the one that is compared`() {
        photo()
        food.take(drink.label, drink.unsure)
        food.change(food.entry.copy(amounts = food.entry.amounts + (Nutrient.SODIUM to "450")))
        show(Page.FOOD)
        tap("Yes, the same product")
        assertEquals("450", draftOfLabel(drink).entries[Nutrient.SODIUM])
    }

    @Test
    fun `a photo with only the size says so and shows it`() {
        val typed = ProductDraft(Per.HUNDRED_G, entries = mapOf(Nutrient.PROTEIN to "3"))
        comparing.change(typed)
        comparing.startReading()
        comparing.onRead(found("Net quantity: 500 ml\nServing size: 200 ml"))
        assertEquals(typed, comparing.draft)
        show(Page.COMPARE)
        assertEquals(0, see("We found no numbers"))
        assertEquals(1, see("We found only the size"))
        assertEquals(1, see("Size of the whole pack: 500 ml"))
        assertEquals(1, see("Size of one serving: 200 ml"))
    }

    @Test
    fun `a thousand with a comma is refused, and the words say what to type`() {
        show(Page.COMPARE)
        tap("100 g")
        type("Sodium (mg)", "1,000")
        tap("Confirm first product")
        assertEquals(null, comparing.products.first.label)
        assertEquals(1, see("For a thousand, type 1000."))
        assertEquals(1, see("For one, type 1."))
        assertEquals(0, see("separators"))
    }

    @Test
    fun `less than stays less than, from the photo to the comparison`() {
        for (printed in listOf("<0.5 g", "< 0.5 g", "less than 0.5 g", "Less than 0.5g")) {
            photo("Per 100 g\nTotal Sugars $printed\nNet quantity: 200 g")
            assertEquals(printed, "<0.5", drink.label.sugar)
            assertEquals(printed, "<0.5", food.entry.amounts[Nutrient.TOTAL_SUGAR])
        }
        comparePhoto("Per 100 g\nTotal Sugars <0.5 g")
        assertEquals("<0.5", comparing.draft.entries[Nutrient.TOTAL_SUGAR])
        show(Page.COMPARE)
        tap("Confirm first product")
        for ((other, isLess) in listOf("0.3" to false, "0" to false, "0.5" to false, "0.6" to true, "12" to true)) {
            compose.runOnIdle {
                comparing.replace(io.github.coder7657.epihealth.core.ProductSide.B)
                comparing.change(ProductDraft(Per.HUNDRED_G, entries = mapOf(Nutrient.TOTAL_SUGAR to other)))
                comparing.confirm()
            }
            compose.waitForIdle()
            if (isLess) assertEquals(other, Comparison.LOWER, outcome()) else assertNotLess(other)
            assertEquals(other, if (isLess) 1 else 0, see("First product has less"))
            assertEquals(other, 0, see("Second product has less"))
            assertEquals(other, 0, see("the same"))
            assertEquals(other, 1, see("First product, less than 0.5 g per 100 g"))
        }
    }

    private fun assertNotLess(other: String) {
        for (wrong in listOf(Comparison.LOWER, Comparison.HIGHER, Comparison.SAME)) {
            assertNotEquals(other, wrong, outcome())
        }
        assertEquals(other, 1, see("We can’t tell which has less"))
    }

    @Test
    fun `less than is shown with the cubes and with all numbers`() {
        photo("Per 100 g\nTotal Sugars <0.5 g\nSodium <40 mg\nNet quantity: 200 g")
        show(Page.LABEL)
        tap("All numbers on the label")
        food.agree(Nutrient.TOTAL_SUGAR)
        food.agree(Nutrient.SODIUM)
        food.agree(CompareField.PACK)
        tap("These numbers are right")
        assertEquals(1, see("Per 100 g: less than 0.5 g"))
        assertEquals(1, see("Whole pack: less than 1 g (calculated)"))
        assertEquals(1, see("the whole pack has less than 4% of the day"))
        compose.runOnIdle { tools.back() }
        tap("These are right")
        assertEquals(Page.SUGAR, tools.page)
        compose
            .onNode(hasContentDescription("Less than 1 g of sugar in total in the whole pack", substring = true))
            .assertExists()
    }
}
