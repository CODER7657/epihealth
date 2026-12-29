package io.github.coder7657.epihealth.core

import io.github.coder7657.epihealth.core.Comparison.CANNOT_COMPARE
import io.github.coder7657.epihealth.core.Comparison.HIGHER
import io.github.coder7657.epihealth.core.Comparison.LOWER
import io.github.coder7657.epihealth.core.Comparison.NOT_ON_LABEL
import io.github.coder7657.epihealth.core.Comparison.SAME
import io.github.coder7657.epihealth.core.Nutrient.ADDED_SUGAR
import io.github.coder7657.epihealth.core.Nutrient.PROTEIN
import io.github.coder7657.epihealth.core.Nutrient.SALT
import io.github.coder7657.epihealth.core.Nutrient.SODIUM
import io.github.coder7657.epihealth.core.Nutrient.TOTAL_SUGAR
import io.github.coder7657.epihealth.core.Per.HUNDRED_G
import io.github.coder7657.epihealth.core.Per.HUNDRED_ML
import io.github.coder7657.epihealth.core.Per.SERVING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.math.MathContext
import kotlin.random.Random

class CompareTest {
    private fun size(
        value: Double,
        measure: Measure = Measure.G,
    ): ConfirmedSize = ConfirmedSize(value, measure)

    private fun label(
        value: String,
        per: Per = HUNDRED_G,
        serving: ConfirmedSize? = null,
        pack: ConfirmedSize? = null,
        nutrient: Nutrient = PROTEIN,
        unit: LabelUnit = LabelUnit.G,
    ): ConfirmedLabel = ConfirmedLabel(mapOf(nutrient to ConfirmedAmount(value, unit, per)), serving, pack)

    private fun <T> CompareResult<T>.valid(): T = (this as CompareResult.Valid<T>).value

    private fun portion(
        label: ConfirmedLabel,
        nutrient: Nutrient = PROTEIN,
    ): NutrientPortions = calculatePortions(label).valid().single { it.nutrient == nutrient }

    private fun compare(
        a: ConfirmedLabel,
        b: ConfirmedLabel,
        nutrient: Nutrient = PROTEIN,
    ): NutrientComparison = compareProducts(a, b).valid().single { it.nutrient == nutrient }

    private fun assertValue(
        expected: String,
        actual: BigDecimal?,
    ) {
        assertEquals("Expected $expected, got $actual", 0, BigDecimal(expected).compareTo(checkNotNull(actual)))
    }

    @Test
    fun `an amount for the whole pack is never taken for 100 g`() {
        val known = portion(label("30", Per.PACK, serving = size(50.0), pack = size(200.0)))
        assertValue("15", known.per100?.value)
        assertValue("7.5", known.perServing?.value)
        assertValue("30", known.perPack?.value)
        assertTrue(checkNotNull(known.per100).calculated)
        assertFalse(checkNotNull(known.perPack).calculated)
        val unknown = portion(label("30", Per.PACK))
        assertNull(unknown.per100)
        assertValue("30", unknown.perPack?.value)
        assertEquals(CANNOT_COMPARE, compare(label("30", Per.PACK), label("20")).per100.outcome)
    }

    @Test
    fun `hundred grams and hundred millilitres scale only to matching sizes`() {
        val food = portion(label("12.00", serving = size(25.0), pack = size(250.0)))
        assertEquals(PortionAmount(BigDecimal("12.00"), LabelUnit.G, Measure.G, false), food.per100)
        assertValue("3", food.perServing?.value)
        assertValue("30", food.perPack?.value)
        assertTrue(checkNotNull(food.perServing).calculated)
        assertTrue(checkNotNull(food.perPack).calculated)

        val drink = label("10.6", HUNDRED_ML, size(125.0, Measure.ML), size(250.0, Measure.ML))
        assertValue("13.25", portion(drink).perServing?.value)
        assertValue("26.5", portion(drink).perPack?.value)
        assertEquals(Measure.ML, portion(drink).per100?.measure)
        assertNull(portion(drink.copy(serving = size(125.0))).perServing)
        assertNull(portion(drink.copy(pack = size(250.0))).perPack)
    }

    @Test
    fun `one serving can scale to a hundred or a pack only with its size`() {
        val food = label("2.0", SERVING, size(8.0), size(40.0))
        val scaled = portion(food)
        assertValue("25", scaled.per100?.value)
        assertValue("10", scaled.perPack?.value)
        assertFalse(checkNotNull(scaled.perServing).calculated)
        val unknown = portion(food.copy(serving = null))
        assertValue("2", unknown.perServing?.value)
        assertNull(unknown.perServing?.measure)
        assertNull(unknown.per100)
        assertNull(unknown.perPack)
        assertNull(portion(food.copy(pack = null)).perPack)
        assertNull(portion(food.copy(pack = size(40.0, Measure.ML))).perPack)
        val hundredOnly = portion(label("2"))
        assertNull(hundredOnly.perServing)
        assertNull(hundredOnly.perPack)
    }

    @Test
    fun `tiny and large packs keep their amounts`() {
        assertValue("4.9E-325", portion(label("10", pack = size(Double.MIN_VALUE))).perPack?.value)
        assertValue("0.0000001", portion(label("10", pack = size(0.000001))).perPack?.value)
        assertValue("10000", portion(label("100", pack = size(10_000.0))).perPack?.value)
        assertValue("10000", portion(label("0.000001", SERVING, size(0.000001), size(10_000.0))).perPack?.value)
    }

    @Test
    fun `sodium and salt preserve printed amounts and label equivalents as calculated`() {
        val salt = label("0.30", nutrient = SALT, pack = size(200.0))
        assertFalse(checkNotNull(portion(salt, SALT).per100).calculated)
        val sodiumEquivalent = portion(salt, SODIUM)
        assertEquals(LabelUnit.MG, sodiumEquivalent.per100?.unit)
        assertTrue(checkNotNull(sodiumEquivalent.per100).calculated)
        assertValue("120", sodiumEquivalent.per100.value)
        assertValue("240", sodiumEquivalent.perPack?.value)

        val sodium = label("121", nutrient = SODIUM, unit = LabelUnit.MG)
        val saltEquivalent = portion(sodium, SALT)
        assertTrue(checkNotNull(saltEquivalent.per100).calculated)
        assertEquals(LabelUnit.G, saltEquivalent.per100.unit)
        assertValue("0.3025", saltEquivalent.per100.value)
        val both = salt.copy(amounts = salt.amounts + sodium.amounts)
        assertValue("0.30", portion(both, SALT).per100?.value)
        assertValue("121", portion(both, SODIUM).per100?.value)
        assertFalse(checkNotNull(portion(both, SODIUM).per100).calculated)
        assertEquals(SAME, compare(salt, sodium, SODIUM).per100.outcome)
        assertTrue(checkNotNull(compare(salt, sodium, SODIUM).per100.a).calculated)
        assertValue("120", portion(label("300", nutrient = SALT, unit = LabelUnit.MG), SODIUM).per100?.value)
        assertValue("0.30", portion(label("0.12", nutrient = SODIUM), SALT).per100?.value)
    }

    @Test
    fun `the fixed rows keep sugar kinds and absent or zero amounts separate`() {
        val added = label("0", nutrient = ADDED_SUGAR)
        val total = label("5", nutrient = TOTAL_SUGAR)
        val rows = compareProducts(added, total).valid()
        assertEquals(
            listOf(
                ADDED_SUGAR,
                TOTAL_SUGAR,
                Nutrient.SATURATED_FAT,
                Nutrient.TRANS_FAT,
                Nutrient.TOTAL_FAT,
                SODIUM,
                Nutrient.ENERGY,
                PROTEIN,
                Nutrient.CARBOHYDRATE,
            ),
            rows.map { it.nutrient },
        )
        assertTrue(rows.all { it.per100.outcome == NOT_ON_LABEL })
        val addedRow = rows[0].per100
        assertTrue(addedRow.hasA)
        assertFalse(addedRow.hasB)
        assertValue("0", addedRow.a?.value)
        assertNull(addedRow.b)
        assertNull(addedRow.difference)
        assertFalse(rows[1].per100.hasA)
        assertTrue(rows[1].per100.hasB)
        assertFalse(rows.last().per100.hasA)
        assertFalse(rows.last().per100.hasB)
    }

    @Test
    fun `grams and millilitres are incomparable and missing serving size is distinct from missing nutrient`() {
        val mixed = compare(label("5"), label("7", HUNDRED_ML)).per100
        assertEquals(CANNOT_COMPARE, mixed.outcome)
        assertValue("5", mixed.a?.value)
        assertValue("7", mixed.b?.value)
        assertNull(mixed.difference)
        val unknown = compare(label("5", SERVING), label("7")).per100
        assertEquals(CANNOT_COMPARE, unknown.outcome)
        assertTrue(unknown.hasA)
        assertNull(unknown.a)
        val mixedRows =
            label("2", SERVING, size(25.0, Measure.ML)).let {
                it.copy(amounts = it.amounts + (TOTAL_SUGAR to ConfirmedAmount("5", LabelUnit.G, HUNDRED_G)))
            }
        assertEquals(Measure.ML, portion(mixedRows).per100?.measure)
        assertEquals(Measure.G, portion(mixedRows, TOTAL_SUGAR).per100?.measure)
        assertNull(portion(mixedRows, TOTAL_SUGAR).perServing)
    }

    @Test
    fun `serving comparisons require equal confirmed sizes and measures`() {
        val a = label("3.0", HUNDRED_ML, size(50.0, Measure.ML))
        val b = label("2.0", SERVING, size(50.0, Measure.ML))
        val comparison = compare(a, b)
        assertEquals(LOWER, comparison.per100.outcome)
        assertValue("-1", comparison.per100.difference)
        assertEquals(LOWER, comparison.perServing?.outcome)
        assertValue("-0.5", comparison.perServing?.difference)
        for (serving in listOf(null, size(50.0), size(50.00001, Measure.ML))) {
            assertNull(compare(a, b.copy(serving = serving)).perServing)
        }
        assertNull(compare(label("3", SERVING), label("2", SERVING)).perServing)
        val unavailable = compare(a.copy(amounts = label("3").amounts), b).perServing
        assertEquals(CANNOT_COMPARE, unavailable?.outcome)
    }

    @Test
    fun `rounding uses printed precision after scaling and unit conversion`() {
        assertEquals(SAME, compare(label("10"), label("10.50")).per100.outcome)
        assertEquals(LOWER, compare(label("10"), label("10.51")).per100.outcome)
        assertEquals(LOWER, compare(label("10.0"), label("10.1")).per100.outcome)
        assertEquals(SAME, compare(label("10.0"), label("10.05")).per100.outcome)
        assertEquals(LOWER, compare(label("10.00"), label("10.05")).per100.outcome)
        assertEquals(SAME, compare(label("0"), label("0.49")).per100.outcome)
        assertEquals(LOWER, compare(label("0"), label("0.51")).per100.outcome)
        assertEquals(SAME, compare(label("10.0"), label("1.26", SERVING, size(12.5))).per100.outcome)
        assertEquals(LOWER, compare(label("10.0"), label("3.03", SERVING, size(30.0))).per100.outcome)

        val a = label("0.0100", nutrient = SODIUM)
        val b = label("10.05", nutrient = SODIUM, unit = LabelUnit.MG)
        val row = compare(a, b, SODIUM).per100
        assertEquals(SAME, row.outcome)
        assertEquals(LabelUnit.G, row.a?.unit)
        assertEquals(LabelUnit.MG, row.b?.unit)
        assertEquals(LabelUnit.MG, row.differenceUnit)
        assertValue("-0.05", row.difference)
    }

    @Test
    fun `a limit is less only when that is certain`() {
        fun below(
            value: String,
            per: Per = HUNDRED_G,
            serving: ConfirmedSize? = null,
            nutrient: Nutrient = PROTEIN,
            unit: LabelUnit = LabelUnit.G,
        ) = ConfirmedLabel(mapOf(nutrient to ConfirmedAmount(value, unit, per, isBelow = true)), serving)
        val limit = below("0.5")
        for ((other, outcome) in listOf(
            "0" to Comparison.CANNOT_TELL,
            "0.5" to Comparison.CANNOT_TELL,
            // Printed 0.55 can stand for 0.545, and printed 1 for 0.5.
            "0.55" to Comparison.LOWER,
            "1" to Comparison.CANNOT_TELL,
            "1.0" to Comparison.LOWER,
        )) {
            assertEquals(other, outcome, compare(limit, label(other)).per100.outcome)
            val turned = if (outcome == Comparison.LOWER) Comparison.HIGHER else outcome
            assertEquals(other, turned, compare(label(other), limit).per100.outcome)
            assertEquals(null, compare(limit, label(other)).per100.difference)
        }
        assertEquals("two limits", Comparison.CANNOT_TELL, compare(limit, below("9")).per100.outcome)
        val serving = portion(below("0.5", SERVING, size(50.0))).per100!!
        assertValue("1", serving.value)
        assertEquals(true, serving.isBelow)
        val sodium =
            compareProducts(below("0.1", nutrient = Nutrient.SALT), label("30", nutrient = SODIUM, unit = LabelUnit.MG))
        val row = sodium.valid().single { it.nutrient == SODIUM }
        assertEquals("less than 40 mg against 30 mg", Comparison.CANNOT_TELL, row.per100.outcome)
        val nothing = calculatePortions(below("0")) as CompareResult.Invalid
        assertEquals(CompareProblem.NOT_A_NUMBER, nothing.issue.problem)
    }

    @Test
    fun `invalid values give field and problem without amounts`() {
        fun issue(input: ConfirmedLabel): CompareIssue = (calculatePortions(input) as CompareResult.Invalid).issue

        for (value in listOf("NaN", "Infinity", "-Infinity", "", "<0.5")) {
            assertEquals(CompareIssue(CompareField.AMOUNT, CompareProblem.NOT_A_NUMBER, PROTEIN), issue(label(value)))
        }
        assertEquals(CompareProblem.NEGATIVE, issue(label("-0.01")).problem)
        assertEquals(CompareProblem.MORE_THAN_FITS, issue(label("100.01", HUNDRED_ML)).problem)
        assertEquals(CompareProblem.MORE_THAN_FITS, issue(label("5.01", SERVING, size(5.0))).problem)
        assertEquals(CompareProblem.MORE_THAN_FITS, issue(label("10001", SERVING)).problem)
        assertEquals(CompareProblem.MORE_THAN_FITS, issue(label("100001", unit = LabelUnit.MG)).problem)
        assertEquals(CompareProblem.WRONG_UNIT, issue(label("10", unit = LabelUnit.KCAL)).problem)
        assertEquals(CompareProblem.WRONG_UNIT, issue(label("10", nutrient = Nutrient.ENERGY)).problem)
        val energy = label("900", nutrient = Nutrient.ENERGY, unit = LabelUnit.KCAL)
        assertValue("900", portion(energy, Nutrient.ENERGY).per100?.value)
        assertEquals(
            CompareProblem.MORE_THAN_FITS,
            issue(label("900.01", nutrient = Nutrient.ENERGY, unit = LabelUnit.KCAL)).problem,
        )

        val zeroServing = label("5", serving = size(0.0))
        assertEquals(CompareIssue(CompareField.SERVING, CompareProblem.NOT_ABOVE_ZERO), issue(zeroServing))
        assertEquals(CompareProblem.NOT_ABOVE_ZERO, issue(label("5", pack = size(-1.0))).problem)
        assertEquals(CompareProblem.NOT_A_NUMBER, issue(label("5", serving = size(Double.NaN))).problem)
        assertEquals(CompareProblem.NOT_A_NUMBER, issue(label("5", pack = size(Double.POSITIVE_INFINITY))).problem)
        assertEquals(CompareProblem.TOO_LARGE, issue(label("5", pack = size(10_001.0))).problem)
        assertEquals(CompareProblem.LARGER_THAN_PACK, issue(label("5", serving = size(6.0), pack = size(5.0))).problem)
        assertEquals(
            CompareResult.Invalid(issue(zeroServing).copy(side = ProductSide.B)),
            compareProducts(label("5"), zeroServing),
        )
        assertEquals(
            CompareResult.Invalid(issue(zeroServing).copy(side = ProductSide.A)),
            compareProducts(zeroServing, label("5")),
        )
        assertValue("10.6", portion(label("१०,६")).per100?.value)
    }

    @Test
    fun `seeded comparisons agree with exact cross products and mirror when swapped`() {
        val random = Random(7657)
        repeat(1_000) {
            val sizeA = random.nextInt(10, 100)
            val sizeB = random.nextInt(10, 100)
            val valueA = BigDecimal.valueOf(random.nextLong(0, 1000), random.nextInt(2, 5))
            val valueB = BigDecimal.valueOf(random.nextLong(0, 1000), random.nextInt(2, 5))
            val a = label(valueA.toPlainString(), SERVING, size(sizeA.toDouble()))
            val b = label(valueB.toPlainString(), SERVING, size(sizeB.toDouble()))

            val left = valueA * sizeB.toBigDecimal()
            val right = valueB * sizeA.toBigDecimal()
            val lowerA = (valueA - valueA.ulp().multiply(BigDecimal("0.5"))) * sizeB.toBigDecimal()
            val upperA = (valueA + valueA.ulp().multiply(BigDecimal("0.5"))) * sizeB.toBigDecimal()
            val lowerB = (valueB - valueB.ulp().multiply(BigDecimal("0.5"))) * sizeA.toBigDecimal()
            val upperB = (valueB + valueB.ulp().multiply(BigDecimal("0.5"))) * sizeA.toBigDecimal()
            val expected =
                when {
                    lowerA < upperB && lowerB < upperA -> SAME
                    left < right -> LOWER
                    else -> HIGHER
                }

            val ab = compare(a, b).per100
            val ba = compare(b, a).per100
            assertEquals(expected, ab.outcome)
            val mirror =
                when (expected) {
                    LOWER -> HIGHER
                    HIGHER -> LOWER
                    else -> expected
                }
            assertEquals(mirror, ba.outcome)
            assertEquals(ab.a, ba.b)
            assertEquals(ab.b, ba.a)
            assertEquals(ab.difference?.negate(), ba.difference)
            val expectedDifference =
                ((left - right) * BigDecimal("100"))
                    .divide((sizeA * sizeB).toBigDecimal(), MathContext.DECIMAL128)
            val difference = checkNotNull(ab.difference)
            assertEquals(0, expectedDifference.compareTo(difference.round(MathContext.DECIMAL128)))
        }
    }
}
