package io.github.coder7657.epihealth.core

import io.github.coder7657.epihealth.core.LabelProblem.LARGER_THAN_PACK
import io.github.coder7657.epihealth.core.LabelProblem.MISSING
import io.github.coder7657.epihealth.core.LabelProblem.MORE_THAN_FITS
import io.github.coder7657.epihealth.core.LabelProblem.NOT_ABOVE_ZERO
import io.github.coder7657.epihealth.core.LabelProblem.NOT_A_NUMBER
import io.github.coder7657.epihealth.core.LabelProblem.NO_MEASURE
import io.github.coder7657.epihealth.core.LabelProblem.OTHER_MEASURE
import io.github.coder7657.epihealth.core.LabelProblem.TOO_LARGE
import io.github.coder7657.epihealth.core.LabelProblem.UNCLEAR_NUMBER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SugarTest {
    /** 10.6 g in 100 ml, and 250 ml in the pack: the sample of the design. */
    private val drink =
        Label(SugarKind.ADDED, "10.6", Per.HUNDRED_ML, pack = "250", packIn = Measure.ML)
    private val byServing =
        Label(SugarKind.TOTAL, "12", Per.SERVING, "150", Measure.ML, "600", Measure.ML)

    private fun Label.sugar() = answer() as LabelAnswer.Sugar

    private fun Label.asks(
        field: LabelField,
        problem: LabelProblem,
    ) = assertEquals(LabelAnswer.Ask(field, problem), answer())

    @Test
    fun `the whole pack from 100 ml`() {
        val sugar = drink.sugar()
        assertEquals(26.5, sugar.grams, 1e-9)
        assertEquals(6.5, sugar.cubes, 0.0)
        assertEquals(SugarKind.ADDED, sugar.kind)
        assertTrue(sugar.isWholePack)
        assertEquals(53.0, drink.copy(per = Per.HUNDRED_G, pack = "500", packIn = Measure.G).sugar().grams, 1e-9)
    }

    @Test
    fun `the whole pack from one serving`() {
        assertEquals(48.0, byServing.sugar().grams, 1e-9)
        assertEquals(SugarKind.TOTAL, byServing.sugar().kind)
    }

    @Test
    fun `without the size of the pack it is only one serving`() {
        val one = byServing.copy(pack = "", packIn = null)
        assertEquals(12.0, one.sugar().grams, 1e-9)
        assertFalse(one.sugar().isWholePack)
        assertFalse(one.copy(serving = "", servingIn = null).sugar().isWholePack)
    }

    @Test
    fun `the size of a serving is asked for only when the sugar is counted for one`() {
        drink.copy(pack = "", packIn = null, serving = "200", servingIn = Measure.ML).asks(LabelField.PACK, MISSING)
        // The page doesn't show it then, so an older entry must not stand in the way.
        for (old in listOf("abc", "0", "9999")) {
            assertEquals(26.5, drink.copy(serving = old).sugar().grams, 1e-9)
        }
        byServing.copy(serving = "abc").asks(LabelField.SERVING, NOT_A_NUMBER)
    }

    @Test
    fun `asks for everything that is missing, and never assumes it`() {
        Label().asks(LabelField.KIND, MISSING)
        drink.copy(kind = null).asks(LabelField.KIND, MISSING)
        drink.copy(sugar = " ").asks(LabelField.SUGAR, MISSING)
        drink.copy(per = null).asks(LabelField.PER, MISSING)
        drink.copy(pack = "").asks(LabelField.PACK, MISSING)
        drink.copy(packIn = null).asks(LabelField.PACK, NO_MEASURE)
        byServing.copy(serving = "").asks(LabelField.SERVING, MISSING)
        byServing.copy(servingIn = null).asks(LabelField.SERVING, NO_MEASURE)
    }

    @Test
    fun `a comma is a decimal point, but a thousand is asked about`() {
        assertEquals(26.5, drink.copy(sugar = "10,6").sugar().grams, 1e-9)
        assertEquals(0.3125, drink.copy(sugar = "0.125").sugar().grams, 1e-9)
        for (unclear in listOf("1,000", "1.000", "2,250")) {
            drink.copy(pack = unclear).asks(LabelField.PACK, UNCLEAR_NUMBER)
        }
        assertEquals(106.0, drink.copy(pack = "1000").sugar().grams, 1e-9)
    }

    @Test
    fun `digits of Hindi and Gujarati keyboards count`() {
        assertEquals(26.5, drink.copy(sugar = "१०.६").sugar().grams, 1e-9)
        assertEquals(26.5, drink.copy(pack = "૨૫૦").sugar().grams, 1e-9)
    }

    @Test
    fun `refuses what is not a plain number`() {
        for (bad in listOf(
            "-5",
            "+5",
            "abc",
            "10.6g",
            "1e3",
            "NaN",
            "Infinity",
            ".",
            "5.",
            ".5",
            "1.2.3",
            "10 6",
            "<",
            "<0",
            "<<0.5",
            "0.5<",
            "½",
            "9".repeat(400),
        )) {
            drink.copy(sugar = bad).asks(LabelField.SUGAR, NOT_A_NUMBER)
        }
    }

    @Test
    fun `less than on the label stays less than, and is never rounded down`() {
        val sugar = drink.copy(sugar = "<0.5").sugar()
        assertTrue(sugar.isBelow)
        assertEquals(1.25, sugar.grams, 1e-9)
        assertEquals("under half a cube, and not none", 0.5, sugar.cubes, 0.0)
        assertEquals(1.0, drink.copy(sugar = "< 1").sugar().cubes, 0.0)
        assertFalse(drink.copy(sugar = "0.5").sugar().isBelow)
        drink.copy(pack = "<250").asks(LabelField.PACK, NOT_A_NUMBER)
        drink.copy(sugar = "<1,000").asks(LabelField.SUGAR, UNCLEAR_NUMBER)
    }

    @Test
    fun `refuses sizes that can't be`() {
        drink.copy(pack = "0").asks(LabelField.PACK, NOT_ABOVE_ZERO)
        drink.copy(pack = "10001").asks(LabelField.PACK, TOO_LARGE)
        byServing.copy(serving = "601").asks(LabelField.SERVING, LARGER_THAN_PACK)
        assertEquals("a serving can be the whole pack", 12.0, byServing.copy(serving = "600").sugar().grams, 1e-9)
    }

    @Test
    fun `refuses more sugar than fits into the drink`() {
        drink.copy(sugar = "100.1").asks(LabelField.SUGAR, MORE_THAN_FITS)
        assertEquals(250.0, drink.copy(sugar = "100").sugar().grams, 1e-9)
        byServing.copy(sugar = "151").asks(LabelField.SUGAR, MORE_THAN_FITS)
    }

    @Test
    fun `never mixes grams and millilitres`() {
        drink.copy(packIn = Measure.G).asks(LabelField.PACK, OTHER_MEASURE)
        byServing.copy(servingIn = Measure.G).asks(LabelField.PACK, OTHER_MEASURE)
    }

    @Test
    fun `no sugar is zero cubes, and a little is not none`() {
        val none = drink.copy(sugar = "0").sugar()
        assertEquals(0.0, none.grams, 0.0)
        assertEquals(0.0, none.cubes, 0.0)
        val little = drink.copy(sugar = "0.3").sugar()
        assertEquals(0.0, little.cubes, 0.0)
        assertTrue(little.grams > 0)
        assertEquals(0.5, drink.copy(sugar = "0.4").sugar().cubes, 0.0)
    }
}
