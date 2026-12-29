package io.github.coder7657.epihealth.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class LabelFillTest {
    private fun sugar(
        value: Double,
        per: Per?,
        nutrient: Nutrient = Nutrient.TOTAL_SUGAR,
        unit: LabelUnit = LabelUnit.G,
        confidence: Confidence = Confidence.SURE,
        perPack: Boolean = false,
        position: Int = 0,
    ) = LabelValue(nutrient, value, unit, per, confidence, perPack, position)

    private fun size(
        value: Double,
        measure: Measure = Measure.ML,
        confidence: Confidence = Confidence.SURE,
    ) = LabelSize(value, measure, confidence)

    private fun ReadLabel.grams() = (fill().label.answer() as LabelAnswer.Sugar).grams

    @Test
    fun `a whole label gives the sugar of the pack`() {
        val read = ReadLabel(listOf(sugar(10.6, Per.HUNDRED_ML), sugar(26.5, Per.SERVING)), size(250.0), size(500.0))
        assertEquals(
            Label(SugarKind.TOTAL, "10.6", Per.HUNDRED_ML, "250", Measure.ML, "500", Measure.ML),
            read.fill().label,
        )
        assertEquals(53.0, read.grams(), 1e-9)
        assertEquals(LabelField.entries.toSet(), read.fill().found)
        assertTrue(read.fill().unsure.isEmpty())
    }

    @Test
    fun `nothing read leaves everything empty`() {
        assertEquals(FilledLabel(), ReadLabel().fill())
        val other = ReadLabel(listOf(sugar(3.0, Per.HUNDRED_G, Nutrient.TOTAL_FAT)))
        assertEquals("fat is no sugar", FilledLabel(), other.fill())
    }

    @Test
    fun `no added sugar never hides the sugar that is there`() {
        val juice = listOf(sugar(0.0, Per.HUNDRED_ML, Nutrient.ADDED_SUGAR), sugar(11.0, Per.HUNDRED_ML))
        assertEquals("11", ReadLabel(juice).fill().label.sugar)
        assertEquals(SugarKind.ADDED, ReadLabel(juice.take(1)).fill().label.kind)
    }

    @Test
    fun `the column is taken that needs the least more`() {
        val both = listOf(sugar(10.0, Per.HUNDRED_ML), sugar(20.0, Per.SERVING))
        assertEquals("the pack is known", Per.HUNDRED_ML, ReadLabel(both, pack = size(300.0)).fill().label.per)
        assertEquals("only a serving", Per.SERVING, ReadLabel(both).fill().label.per)
        val grams = ReadLabel(both, pack = size(300.0, Measure.G))
        assertEquals("grams are not millilitres", Per.SERVING, grams.fill().label.per)
    }

    @Test
    fun `a column for the whole pack is not one serving`() {
        val whole = listOf(sugar(35.0, Per.SERVING, perPack = true, confidence = Confidence.CHECK))
        val read = ReadLabel(whole, serving = size(100.0), pack = size(330.0))
        assertEquals(35.0, read.grams(), 1e-9)
        assertTrue(LabelField.SUGAR in read.fill().unsure)
        assertEquals(Per.PACK, read.fill().label.per)
        assertEquals("the serving stays what it was", "100", read.fill().label.serving)
        val sum = ReadLabel(whole).fill().label.answer() as LabelAnswer.Sugar
        assertTrue("its size isn't needed", sum.isWholePack && sum.grams == 35.0)
    }

    @Test
    fun `an unknown column is asked for`() {
        fun unplaced(
            value: Double,
            position: Int,
        ) = sugar(value, null, confidence = Confidence.CHECK, position = position)
        val read = ReadLabel(listOf(unplaced(26.5, 1), unplaced(10.6, 0)), pack = size(500.0))
        val filled = read.fill()
        assertEquals("the first column", "10.6", filled.label.sugar)
        assertEquals(setOf(LabelField.KIND, LabelField.SUGAR), filled.unsure)
        assertEquals(LabelAnswer.Ask(LabelField.PER, LabelProblem.MISSING), filled.label.answer())
        val placed = read.copy(values = read.values + sugar(27.0, Per.SERVING, position = 2))
        assertEquals("a known column is better", "27", placed.fill().label.sugar)
    }

    @Test
    fun `an unsure number stays unsure, and only that one`() {
        val read = ReadLabel(listOf(sugar(10.6, Per.HUNDRED_ML)), pack = size(250.0, confidence = Confidence.CHECK))
        assertEquals(setOf(LabelField.PACK), read.fill().unsure)
        val unsure = ReadLabel(listOf(sugar(10.6, Per.HUNDRED_ML, confidence = Confidence.CHECK)))
        assertEquals(setOf(LabelField.KIND, LabelField.SUGAR, LabelField.PER), unsure.fill().unsure)
    }

    @Test
    fun `a little never becomes none`() {
        val little =
            ReadLabel(listOf(LabelValue(Nutrient.TOTAL_SUGAR, 0.0004, LabelUnit.G, Per.HUNDRED_G, Confidence.CHECK)))
        assertEquals("0.0004", little.fill().label.sugar)
        assertEquals("0.0004", numberText(BigDecimal("0.0004"), 2, isBelow = false))
        assertEquals("0.0000004", numberText(BigDecimal("0.0000004"), 5, isBelow = false))
        assertEquals("0", numberText(BigDecimal("0.000"), 2, isBelow = false))
    }

    @Test
    fun `every number stands there as a person would type it`() {
        fun typed(
            value: Double,
            unit: LabelUnit = LabelUnit.G,
        ) = ReadLabel(listOf(sugar(value, Per.HUNDRED_G, unit = unit))).fill().label.sugar
        assertEquals("0", typed(0.0))
        assertEquals("10.6", typed(10.6))
        assertEquals("100", typed(100.0))
        assertEquals("1.23", typed(1.234))
        assertEquals("a little is not none", "0.004", typed(4.0, LabelUnit.MG))
        assertEquals("0.5", typed(500.0, LabelUnit.MG))
        assertEquals("1000", ReadLabel(pack = size(1000.0)).fill().label.pack)
        assertEquals("energy is no weight", "", typed(40.0, LabelUnit.KCAL))
    }
}
