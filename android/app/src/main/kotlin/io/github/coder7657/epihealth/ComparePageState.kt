package io.github.coder7657.epihealth

import io.github.coder7657.epihealth.core.CompareField
import io.github.coder7657.epihealth.core.CompareIssue
import io.github.coder7657.epihealth.core.CompareProblem
import io.github.coder7657.epihealth.core.CompareResult
import io.github.coder7657.epihealth.core.ConfirmedAmount
import io.github.coder7657.epihealth.core.ConfirmedLabel
import io.github.coder7657.epihealth.core.ConfirmedSize
import io.github.coder7657.epihealth.core.LabelUnit
import io.github.coder7657.epihealth.core.Measure
import io.github.coder7657.epihealth.core.Nutrient
import io.github.coder7657.epihealth.core.NutrientComparison
import io.github.coder7657.epihealth.core.Per
import io.github.coder7657.epihealth.core.ProductSide
import io.github.coder7657.epihealth.core.calculatePortions
import io.github.coder7657.epihealth.core.compareProducts

data class CompareProduct(val label: ConfirmedLabel? = null, val name: String = "")

/** In-memory handoff. Use withLabel for each available product, then open Page.COMPARE. */
data class ComparePageState(val first: CompareProduct = CompareProduct(), val second: CompareProduct = CompareProduct()) {
    fun product(side: ProductSide): CompareProduct = if (side == ProductSide.A) first else second

    fun withLabel(side: ProductSide, label: ConfirmedLabel, name: String = product(side).name): ComparePageState =
        withProduct(side, CompareProduct(label.copy(amounts = label.amounts.toMap()), cleanProductName(name)))

    fun withName(side: ProductSide, name: String): ComparePageState =
        withProduct(side, product(side).copy(name = cleanProductName(name)))

    private fun withProduct(side: ProductSide, product: CompareProduct): ComparePageState =
        if (side == ProductSide.A) copy(first = product) else copy(second = product)

    fun results(): CompareResult<List<NutrientComparison>>? {
        val a = first.label ?: return null
        val b = second.label ?: return null
        return compareProducts(a, b, includeSalt = true).let { result ->
            when (result) {
                is CompareResult.Invalid -> result
                is CompareResult.Valid -> CompareResult.Valid(result.value.sortedBy { compareNutrients.indexOf(it.nutrient) })
            }
        }
    }
}

internal val compareNutrients = listOf(
    Nutrient.TOTAL_SUGAR, Nutrient.ADDED_SUGAR, Nutrient.SATURATED_FAT, Nutrient.TRANS_FAT, Nutrient.SODIUM,
    Nutrient.TOTAL_FAT, Nutrient.ENERGY, Nutrient.PROTEIN, Nutrient.CARBOHYDRATE, Nutrient.SALT,
)

private val bidiControls = setOf('\u061c', '\u200e', '\u200f', '\u202a', '\u202b', '\u202c', '\u202d', '\u202e',
    '\u2066', '\u2067', '\u2068', '\u2069')

internal fun cleanProductName(value: String): String =
    value.take(80).map { if (it.isISOControl() || it in bidiControls || it == '\u2028' || it == '\u2029') ' ' else it }
        .joinToString("")

internal const val COMPARE_NUMBER_LIMIT = 40

internal fun Nutrient.entryUnit(): LabelUnit = when (this) {
    Nutrient.ENERGY -> LabelUnit.KCAL
    Nutrient.SODIUM -> LabelUnit.MG
    else -> LabelUnit.G
}

private val servingDecimal = Regex("""-?[0-9]+(?:[.,][0-9]+)?""")

internal fun confirmManualLabel(
    entries: Map<Nutrient, String>,
    per: Per,
    servingSize: String = "",
    servingMeasure: Measure? = null,
): CompareResult<ConfirmedLabel> {
    val serving = if (per == Per.SERVING) {
        val digits = servingSize.trim().map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")
        val value = digits.takeIf { it.length <= COMPARE_NUMBER_LIMIT && servingDecimal.matches(it) }
            ?.replace(',', '.')?.toDoubleOrNull()
        if (value == null || servingMeasure == null) {
            return CompareResult.Invalid(CompareIssue(CompareField.SERVING, CompareProblem.NOT_A_NUMBER))
        }
        ConfirmedSize(value, servingMeasure)
    } else {
        null
    }
    val amounts = buildMap {
        for ((nutrient, text) in entries) {
            if (text.isBlank()) continue
            if (text.length > COMPARE_NUMBER_LIMIT) {
                return CompareResult.Invalid(CompareIssue(CompareField.AMOUNT, CompareProblem.NOT_A_NUMBER, nutrient))
            }
            put(nutrient, ConfirmedAmount(text, nutrient.entryUnit(), per))
        }
    }
    val label = ConfirmedLabel(amounts, serving)
    return when (val check = calculatePortions(label)) {
        is CompareResult.Invalid -> check
        is CompareResult.Valid -> CompareResult.Valid(label)
    }
}
