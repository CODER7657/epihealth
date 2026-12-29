package io.github.coder7657.epihealth.core

import java.math.BigDecimal
import java.math.MathContext

/** A confirmed decimal amount. Keep trailing zeroes so its printed precision is available. */
data class ConfirmedAmount(
    val value: String,
    val unit: LabelUnit,
    val per: Per,
    /** The label says only that there is less than [value]. */
    val isBelow: Boolean = false,
)

data class ConfirmedSize(
    val value: Double,
    val measure: Measure,
)

data class ConfirmedLabel(
    val amounts: Map<Nutrient, ConfirmedAmount>,
    val serving: ConfirmedSize? = null,
    val pack: ConfirmedSize? = null,
)

/** Repeating decimal results are displayed to 34 significant digits. */
data class PortionAmount(
    val value: BigDecimal,
    val unit: LabelUnit,
    /** Null for a printed serving amount when the serving size is unknown. */
    val measure: Measure?,
    val calculated: Boolean,
    /** There is less than [value], and nobody knows how much. */
    val isBelow: Boolean = false,
)

data class NutrientPortions(
    val nutrient: Nutrient,
    val per100: PortionAmount?,
    val perServing: PortionAmount?,
    val perPack: PortionAmount?,
)

enum class CompareField { AMOUNT, SERVING, PACK }

enum class CompareProblem {
    NOT_A_NUMBER,

    /** "1,000" is a thousand for one person and one for another. */
    UNCLEAR_NUMBER,
    NEGATIVE,
    NOT_ABOVE_ZERO,
    TOO_LARGE,
    LARGER_THAN_PACK,
    WRONG_UNIT,
    MORE_THAN_FITS,
}

enum class ProductSide { A, B }

data class CompareIssue(
    val field: CompareField,
    val problem: CompareProblem,
    val nutrient: Nutrient? = null,
    val side: ProductSide? = null,
)

sealed interface CompareResult<out T> {
    data class Valid<T>(
        val value: T,
    ) : CompareResult<T>

    data class Invalid(
        val issue: CompareIssue,
    ) : CompareResult<Nothing>
}

enum class Comparison {
    LOWER,
    HIGHER,
    SAME,
    CANNOT_COMPARE,
    NOT_ON_LABEL,

    /** Of one there is only "less than" something, and the other one could be more or less. */
    CANNOT_TELL,
}

data class AmountComparison(
    val outcome: Comparison,
    val a: PortionAmount?,
    val b: PortionAmount?,
    /** The nominal A minus B, even when the printed precision gives SAME. Null when one of them is only a limit. */
    val difference: BigDecimal? = null,
    val differenceUnit: LabelUnit? = null,
    /** Availability includes a calculated sodium equivalent and is independent of the basis. */
    val hasA: Boolean,
    val hasB: Boolean,
)

data class NutrientComparison(
    val nutrient: Nutrient,
    val per100: AmountComparison,
    /** Null unless both products have the same confirmed serving size and measure. */
    val perServing: AmountComparison?,
)

private val comparisonOrder =
    listOf(
        Nutrient.ADDED_SUGAR,
        Nutrient.TOTAL_SUGAR,
        Nutrient.SATURATED_FAT,
        Nutrient.TRANS_FAT,
        Nutrient.TOTAL_FAT,
        Nutrient.SODIUM,
        Nutrient.ENERGY,
        Nutrient.PROTEIN,
        Nutrient.CARBOHYDRATE,
    )
private val portionOrder = comparisonOrder + Nutrient.SALT
private val largestSize = BigDecimal("10000")
private val hundred = BigDecimal("100")
private val half = BigDecimal("0.5")
private val decimal = Regex("""-?[0-9]+(?:[.,][0-9]+)?""")

/** Returns available amounts in comparison order, with salt last. */
fun calculatePortions(label: ConfirmedLabel): CompareResult<List<NutrientPortions>> {
    validate(label)?.let { return CompareResult.Invalid(it) }
    val portions = portionsOf(label)
    return CompareResult.Valid(
        portionOrder.mapNotNull { nutrient ->
            portions[nutrient]?.let {
                NutrientPortions(nutrient, it.per100?.display(), it.perServing?.display(), it.perPack?.display())
            }
        },
    )
}

/**
 * Compares the same nutrient on matching bases. Salt contributes through its sodium equivalent;
 * include it as a separate row when the caller needs every nutrient.
 */
fun compareProducts(
    a: ConfirmedLabel,
    b: ConfirmedLabel,
    includeSalt: Boolean = false,
): CompareResult<List<NutrientComparison>> {
    validate(a)?.let { return CompareResult.Invalid(it.copy(side = ProductSide.A)) }
    validate(b)?.let { return CompareResult.Invalid(it.copy(side = ProductSide.B)) }
    val left = portionsOf(a)
    val right = portionsOf(b)
    val sameServing = a.serving != null && a.serving == b.serving
    return CompareResult.Valid(
        (if (includeSalt) portionOrder else comparisonOrder).map { nutrient ->
            val first = left[nutrient]
            val second = right[nutrient]
            val unit =
                when (nutrient) {
                    Nutrient.SODIUM -> LabelUnit.MG
                    Nutrient.ENERGY -> LabelUnit.KCAL
                    else -> LabelUnit.G
                }
            NutrientComparison(
                nutrient,
                compare(first, second, first?.per100, second?.per100, unit),
                if (sameServing) compare(first, second, first?.perServing, second?.perServing, unit) else null,
            )
        },
    )
}

private fun validate(label: ConfirmedLabel): CompareIssue? {
    for ((field, size) in listOf(CompareField.SERVING to label.serving, CompareField.PACK to label.pack)) {
        if (size == null) continue
        val problem =
            when {
                !size.value.isFinite() -> CompareProblem.NOT_A_NUMBER
                size.value <= 0 -> CompareProblem.NOT_ABOVE_ZERO
                size.decimal() > largestSize -> CompareProblem.TOO_LARGE
                else -> continue
            }
        return CompareIssue(field, problem)
    }
    val serving = label.serving
    val pack = label.pack
    if (serving != null && pack != null && serving.measure == pack.measure && serving.value > pack.value) {
        return CompareIssue(CompareField.SERVING, CompareProblem.LARGER_THAN_PACK)
    }
    for (nutrient in portionOrder) {
        val amount = label.amounts[nutrient] ?: continue
        val value = amount.decimal()
        val size = label.sizeOf(amount.per)?.decimal() ?: largestSize
        // Follow Sugar's size ceiling for grams, including for labels based on millilitres.
        val limit =
            when (amount.unit) {
                LabelUnit.G -> size
                LabelUnit.MG -> size.movePointRight(3)
                LabelUnit.KCAL -> size * BigDecimal("9")
            }
        val problem =
            when {
                value == null -> CompareProblem.NOT_A_NUMBER
                value.signum() < 0 -> CompareProblem.NEGATIVE
                amount.isBelow && value.signum() == 0 -> CompareProblem.NOT_A_NUMBER
                (nutrient == Nutrient.ENERGY) != (amount.unit == LabelUnit.KCAL) -> CompareProblem.WRONG_UNIT
                value > limit -> CompareProblem.MORE_THAN_FITS
                else -> continue
            }
        return CompareIssue(CompareField.AMOUNT, problem, nutrient)
    }
    return null
}

private fun ConfirmedAmount.decimal(): BigDecimal? {
    val plain = value.trim().map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")
    return if (decimal.matches(plain)) plain.replace(',', '.').toBigDecimalOrNull() else null
}

private fun ConfirmedSize.decimal(): BigDecimal = BigDecimal.valueOf(value)

private data class Portions(
    val per100: Portion?,
    val perServing: Portion?,
    val perPack: Portion?,
) {
    fun equivalent(
        unit: LabelUnit,
        factor: BigDecimal,
    ): Portions =
        Portions(
            per100?.equivalent(unit, factor),
            perServing?.equivalent(unit, factor),
            perPack?.equivalent(unit, factor),
        )
}

/** Keep a common divisor for the midpoint and rounding allowance until comparison is complete. */
private data class Portion(
    val numerator: BigDecimal,
    val halfStep: BigDecimal,
    val divisor: BigDecimal,
    val unit: LabelUnit,
    val measure: Measure?,
    val calculated: Boolean,
    val isBelow: Boolean,
) {
    fun display(): PortionAmount = PortionAmount(quotient(numerator, divisor), unit, measure, calculated, isBelow)

    /** The smallest amount that can stand behind the printed one, over the [divisor]. */
    val least: BigDecimal get() = if (isBelow) BigDecimal.ZERO else numerator - halfStep

    fun equivalent(
        unit: LabelUnit,
        factor: BigDecimal,
    ): Portion = copy(numerator = numerator * factor, halfStep = halfStep * factor, unit = unit, calculated = true)
}

/** What an amount is printed for. Null when that size isn't known. */
private fun ConfirmedLabel.sizeOf(per: Per): ConfirmedSize? =
    when (per) {
        Per.HUNDRED_ML, Per.HUNDRED_G -> ConfirmedSize(100.0, checkNotNull(per.hundredOf))
        Per.SERVING -> serving
        Per.PACK -> pack
    }

private fun portionsOf(label: ConfirmedLabel): Map<Nutrient, Portions> {
    val portions =
        label.amounts.mapValuesTo(mutableMapOf()) { (_, amount) ->
            val value = checkNotNull(amount.decimal())
            val own = label.sizeOf(amount.per)
            val measure = own?.measure
            val printed =
                Portion(
                    value,
                    value.ulp() * half,
                    BigDecimal.ONE,
                    amount.unit,
                    measure,
                    calculated = false,
                    amount.isBelow,
                )
            val base = own?.decimal()

            fun scale(
                size: BigDecimal?,
                targetMeasure: Measure?,
            ): Portion? {
                if (base == null || size == null || measure != targetMeasure) return null
                return printed.copy(
                    numerator = printed.numerator * size,
                    halfStep = printed.halfStep * size,
                    divisor = base,
                    calculated = true,
                )
            }
            Portions(
                if (amount.per.hundredOf != null) printed else scale(hundred, measure),
                if (amount.per == Per.SERVING) printed else scale(label.serving?.decimal(), label.serving?.measure),
                if (amount.per == Per.PACK) printed else scale(label.pack?.decimal(), label.pack?.measure),
            )
        }
    if (Nutrient.SODIUM !in portions) {
        val salt = portions[Nutrient.SALT]
        if (salt != null) {
            val unit = label.amounts.getValue(Nutrient.SALT).unit
            val factor = if (unit == LabelUnit.G) BigDecimal("400") else BigDecimal("0.4")
            portions[Nutrient.SODIUM] = salt.equivalent(LabelUnit.MG, factor)
        }
    } else if (Nutrient.SALT !in portions) {
        val sodium = portions.getValue(Nutrient.SODIUM)
        val unit = label.amounts.getValue(Nutrient.SODIUM).unit
        val factor = if (unit == LabelUnit.MG) BigDecimal("0.0025") else BigDecimal("2.5")
        portions[Nutrient.SALT] = sodium.equivalent(LabelUnit.G, factor)
    }
    return portions
}

private fun compare(
    first: Portions?,
    second: Portions?,
    a: Portion?,
    b: Portion?,
    unit: LabelUnit,
): AmountComparison {
    val shownA = a?.display()
    val shownB = b?.display()
    if (first == null || second == null) {
        return AmountComparison(Comparison.NOT_ON_LABEL, shownA, shownB, hasA = first != null, hasB = second != null)
    }
    if (a == null || b == null || a.measure != b.measure) {
        return AmountComparison(Comparison.CANNOT_COMPARE, shownA, shownB, hasA = true, hasB = true)
    }
    val left = a.inUnit(unit)
    val right = b.inUnit(unit)
    if (left.isBelow || right.isBelow) {
        val outcome =
            when {
                left.isBelow && left.numerator * right.divisor < right.least * left.divisor -> Comparison.LOWER
                right.isBelow && right.numerator * left.divisor < left.least * right.divisor -> Comparison.HIGHER
                else -> Comparison.CANNOT_TELL
            }
        return AmountComparison(outcome, shownA, shownB, hasA = true, hasB = true)
    }
    val difference = left.numerator * right.divisor - right.numerator * left.divisor
    val tolerance = left.halfStep * right.divisor + right.halfStep * left.divisor
    // Half-open rounding intervals must overlap. A shared endpoint alone is insufficient.
    val outcome =
        when {
            difference.abs() < tolerance -> Comparison.SAME
            difference.signum() < 0 -> Comparison.LOWER
            else -> Comparison.HIGHER
        }
    return AmountComparison(
        outcome,
        shownA,
        shownB,
        quotient(difference, left.divisor * right.divisor),
        unit,
        hasA = true,
        hasB = true,
    )
}

private fun Portion.inUnit(target: LabelUnit): Portion =
    when {
        unit == target -> this
        target == LabelUnit.MG -> equivalent(target, BigDecimal("1000"))
        else -> equivalent(target, BigDecimal("0.001"))
    }

private fun quotient(
    numerator: BigDecimal,
    divisor: BigDecimal,
): BigDecimal =
    try {
        numerator.divide(divisor)
    } catch (_: ArithmeticException) {
        numerator.divide(divisor, MathContext.DECIMAL128)
    }
