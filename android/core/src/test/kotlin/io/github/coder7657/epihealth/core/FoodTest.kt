package io.github.coder7657.epihealth.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

class FoodTest {
    private fun entry(
        vararg amounts: Pair<Nutrient, String>,
        per: Per? = Per.HUNDRED_G,
        serving: String = "30",
        pack: String = "200",
    ) = FoodEntry(amounts.toMap(), per, serving, Measure.G, pack, Measure.G)

    private fun portions(entry: FoodEntry) = (entry.answer() as FoodAnswer.Known).portions

    private fun problem(entry: FoodEntry) = (entry.answer() as FoodAnswer.Ask).problem

    private fun BigDecimal.plain() = stripTrailingZeros().toPlainString()

    @Test
    fun `every nutrient has its amount for 100, a serving and the pack`() {
        for (nutrient in FOOD_NUTRIENTS) {
            val own = portions(entry(nutrient to "10")).first { it.nutrient == nutrient }
            assertEquals("$nutrient", "10", own.per100!!.value.plain())
            assertEquals("$nutrient", "3", own.perServing!!.value.plain())
            assertEquals("$nutrient", "20", own.perPack!!.value.plain())
        }
    }

    @Test
    fun `without sizes only what is printed is known, and zero stays zero`() {
        val own = portions(entry(Nutrient.TRANS_FAT to "0", serving = "", pack = "")).single()
        assertEquals("0", own.per100!!.value.plain())
        assertNull(own.perServing)
        assertNull(own.perPack)
    }

    @Test
    fun `what is missing or unsure is asked about`() {
        assertEquals(FoodProblem.NOTHING_TYPED, problem(entry(Nutrient.SALT to " ")))
        assertEquals(FoodProblem.NO_BASIS, problem(entry(Nutrient.SALT to "1", per = null)))
        for (text in listOf("abc", "-1", "1e3", "NaN", "1.2.3", "9999999999")) {
            assertEquals(text, FoodProblem.NOT_A_NUMBER, problem(entry(Nutrient.SALT to text)))
        }
        assertEquals(FoodProblem.UNCLEAR_NUMBER, problem(entry(Nutrient.SODIUM to "1,000")))
        assertEquals(FoodProblem.TOO_LARGE, problem(entry(Nutrient.ENERGY to "20000")))
        assertEquals(FoodProblem.MORE_THAN_FITS, problem(entry(Nutrient.PROTEIN to "101")))
        assertEquals(FoodProblem.NOT_ABOVE_ZERO, problem(entry(Nutrient.SALT to "1", serving = "0")))
        assertEquals(FoodProblem.LARGER_THAN_PACK, problem(entry(Nutrient.SALT to "1", serving = "300")))
        assertEquals(FoodProblem.NO_MEASURE, problem(entry(Nutrient.SALT to "1").copy(packIn = null)))
    }

    @Test
    fun `the part of a day's salt is rounded up, also above a whole day`() {
        fun part(entry: FoodEntry) = saltPartOfDay(portions(entry)) { it.perServing }?.plain()
        assertEquals("24", part(entry(Nutrient.SALT to "1.2", per = Per.SERVING)))
        assertEquals("24", part(entry(Nutrient.SODIUM to "480", per = Per.SERVING)))
        assertEquals("101", part(entry(Nutrient.SALT to "5.01", per = Per.SERVING)))
        assertEquals("240", part(entry(Nutrient.SALT to "12", per = Per.SERVING)))
        assertEquals("1", part(entry(Nutrient.SODIUM to "1", per = Per.SERVING)))
        assertEquals("0", part(entry(Nutrient.SALT to "0", per = Per.SERVING)))
        assertNull(part(entry(Nutrient.PROTEIN to "3")))
        assertNull(part(entry(Nutrient.SALT to "3", serving = "")))
        // Two printed numbers that differ: the larger part counts.
        assertEquals("50", part(entry(Nutrient.SALT to "1", Nutrient.SODIUM to "1000", per = Per.SERVING)))
    }

    private fun value(
        nutrient: Nutrient,
        value: Double,
        unit: LabelUnit = LabelUnit.G,
        per: Per? = Per.HUNDRED_G,
        confidence: Confidence = Confidence.SURE,
    ) = LabelValue(nutrient, value, unit, per, confidence)

    @Test
    fun `a photo fills one column only, in the page's units, and says what is unsure`() {
        val filled =
            ReadLabel(
                listOf(
                    value(Nutrient.SODIUM, 1.2, LabelUnit.G, confidence = Confidence.CHECK),
                    value(Nutrient.SALT, 500.0, LabelUnit.MG),
                    value(Nutrient.TRANS_FAT, 0.0005),
                    value(Nutrient.PROTEIN, 9.0, per = Per.SERVING),
                    value(Nutrient.CARBOHYDRATE, 60.0),
                ),
                serving = LabelSize(30.0, Measure.G, Confidence.CHECK),
            ).foodFill()
        assertEquals(Per.HUNDRED_G, filled.entry.per)
        assertEquals(
            mapOf(Nutrient.SODIUM to "1200", Nutrient.SALT to "0.5", Nutrient.TRANS_FAT to "0.0005"),
            filled.entry.amounts,
        )
        assertEquals(setOf(Nutrient.SODIUM), filled.unsure)
        assertEquals(setOf(CompareField.SERVING), filled.unsureSizes)
        assertEquals("30", filled.entry.serving)
        assertEquals(FoodEntry(), ReadLabel().foodFill().entry)
        assertNull(ReadLabel(listOf(value(Nutrient.SALT, 1.0, per = null))).foodFill().entry.per)
    }
}
