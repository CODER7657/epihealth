package io.github.coder7657.epihealth.core

import java.math.BigDecimal
import java.math.RoundingMode

/** The numbers of a food label as they are on the page: texts, in the unit of [unitOf]. */
data class FoodEntry(
    val amounts: Map<Nutrient, String> = emptyMap(),
    val per: Per? = null,
    val serving: String = "",
    val servingIn: Measure? = null,
    val pack: String = "",
    val packIn: Measure? = null,
)

/** The nutrients that the page asks for, in its order. */
val FOOD_NUTRIENTS =
    listOf(
        Nutrient.TOTAL_SUGAR,
        Nutrient.ADDED_SUGAR,
        Nutrient.SALT,
        Nutrient.SODIUM,
        Nutrient.SATURATED_FAT,
        Nutrient.TRANS_FAT,
        Nutrient.TOTAL_FAT,
        Nutrient.ENERGY,
        Nutrient.PROTEIN,
    )

fun unitOf(nutrient: Nutrient) =
    when (nutrient) {
        Nutrient.ENERGY -> LabelUnit.KCAL
        Nutrient.SODIUM -> LabelUnit.MG
        else -> LabelUnit.G
    }

/** What a photo says, and what of it the person must agree to one by one. */
data class FoodFill(
    val entry: FoodEntry,
    val unsure: Set<Nutrient>,
    val unsureSizes: Set<CompareField>,
)

/** One column of the label only: the one with the most numbers, and per 100 if two have as many. */
fun ReadLabel.foodFill(): FoodFill {
    fun LabelValue.basis() = if (perPack) Per.PACK else per
    val wanted = values.filter { it.nutrient in FOOD_NUTRIENTS && fits(it.nutrient, it.unit) }
    val per =
        wanted
            .filter { it.basis() != null }
            .groupBy { checkNotNull(it.basis()) }
            .entries
            .maxWithOrNull(
                compareBy({ column -> column.value.distinctBy { it.nutrient }.size }, { it.key.hundredOf != null }),
            )?.key
    val column =
        wanted
            .filter { it.basis() == per }
            .sortedBy { it.position }
            .distinctBy { it.nutrient }
    val entry =
        FoodEntry(
            column.associate { it.nutrient to plain(it.value, it.unit, unitOf(it.nutrient), it.isBelow) },
            per,
            serving?.let { plain(it.value) }.orEmpty(),
            serving?.measure,
            pack?.let { plain(it.value) }.orEmpty(),
            pack?.measure,
        )
    return FoodFill(
        entry,
        column.filter { it.confidence == Confidence.CHECK }.map { it.nutrient }.toSet(),
        buildSet {
            if (serving?.confidence == Confidence.CHECK) add(CompareField.SERVING)
            if (pack?.confidence == Confidence.CHECK) add(CompareField.PACK)
        },
    )
}

private fun fits(
    nutrient: Nutrient,
    unit: LabelUnit,
) = (nutrient == Nutrient.ENERGY) == (unit == LabelUnit.KCAL)

/** As a person would type it: a small amount never becomes zero, and never looks like a thousand. */
private fun plain(
    value: Double,
    from: LabelUnit = LabelUnit.G,
    to: LabelUnit = from,
    isBelow: Boolean = false,
): String {
    var number = BigDecimal.valueOf(value)
    if (from == LabelUnit.MG && to == LabelUnit.G) number = number.movePointLeft(3)
    if (from == LabelUnit.G && to == LabelUnit.MG) number = number.movePointRight(3)
    val places = if (number < BigDecimal.ONE) 6 else 2
    return numberText(number, places, isBelow)
}

enum class FoodProblem {
    NOTHING_TYPED,
    NO_BASIS,
    NOT_A_NUMBER,
    UNCLEAR_NUMBER,
    NOT_ABOVE_ZERO,
    TOO_LARGE,
    NO_MEASURE,
    LARGER_THAN_PACK,
    MORE_THAN_FITS,
    NOT_CHECKED,

    /** A number was typed over, and the rest may be of the product before. */
    OTHER_PRODUCT,
}

sealed interface FoodAnswer {
    /** [nutrient] is set if it is about one number, [size] if it is about the serving or the pack. */
    data class Ask(
        val problem: FoodProblem,
        val nutrient: Nutrient? = null,
        val size: CompareField? = null,
    ) : FoodAnswer

    data class Known(
        val portions: List<NutrientPortions>,
    ) : FoodAnswer
}

/** Ten litres or ten kilograms. More is a slip of the finger. */
private val LARGEST_TYPED = BigDecimal("10000")
private val TYPED = Regex("""\d{1,6}(?:[.,](\d{1,6}))?""")

private class Unclear(
    val problem: FoodProblem,
) : Exception(null, null, false, false)

/** Digits of every script count. "1,000" is a thousand for one person and one for another. */
private fun typed(text: String): BigDecimal {
    val plain = text.trim().map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")
    val match = TYPED.matchEntire(plain) ?: throw Unclear(FoodProblem.NOT_A_NUMBER)
    if (match.groupValues[1].length == 3 && !plain.startsWith("0")) throw Unclear(FoodProblem.UNCLEAR_NUMBER)
    val value = plain.replace(',', '.').toBigDecimal()
    if (value > LARGEST_TYPED) throw Unclear(FoodProblem.TOO_LARGE)
    return value
}

fun FoodEntry.answer(): FoodAnswer {
    val given = FOOD_NUTRIENTS.filter { !amounts[it].isNullOrBlank() }
    if (given.isEmpty()) return FoodAnswer.Ask(FoodProblem.NOTHING_TYPED)
    val per = per ?: return FoodAnswer.Ask(FoodProblem.NO_BASIS)
    val numbers = mutableMapOf<Nutrient, ConfirmedAmount>()
    for (nutrient in given) {
        try {
            val text = amounts.getValue(nutrient)
            val value = typed(withoutBelow(text))
            if (isBelow(text) && value.signum() == 0) throw Unclear(FoodProblem.NOT_A_NUMBER)
            numbers[nutrient] = ConfirmedAmount(value.toPlainString(), unitOf(nutrient), per, isBelow(text))
        } catch (unclear: Unclear) {
            return FoodAnswer.Ask(unclear.problem, nutrient)
        }
    }
    val sizes = mutableMapOf<CompareField, ConfirmedSize>()
    for ((field, text, measure) in listOf(
        Triple(CompareField.SERVING, serving, servingIn),
        Triple(CompareField.PACK, pack, packIn),
    )) {
        if (text.isBlank()) continue
        val value =
            try {
                typed(text)
            } catch (unclear: Unclear) {
                return FoodAnswer.Ask(unclear.problem, size = field)
            }
        if (value.signum() <= 0) return FoodAnswer.Ask(FoodProblem.NOT_ABOVE_ZERO, size = field)
        sizes[field] =
            ConfirmedSize(value.toDouble(), measure ?: return FoodAnswer.Ask(FoodProblem.NO_MEASURE, size = field))
    }
    val label = ConfirmedLabel(numbers, sizes[CompareField.SERVING], sizes[CompareField.PACK])
    return when (val result = calculatePortions(label)) {
        is CompareResult.Valid -> FoodAnswer.Known(result.value)
        is CompareResult.Invalid -> result.issue.ask()
    }
}

/** Only these two can still be wrong after the checks above. */
private fun CompareIssue.ask(): FoodAnswer.Ask {
    val found =
        if (problem == CompareProblem.LARGER_THAN_PACK) FoodProblem.LARGER_THAN_PACK else FoodProblem.MORE_THAN_FITS
    return FoodAnswer.Ask(found, nutrient, field.takeIf { it != CompareField.AMOUNT })
}

/** The official amounts for a day that are given in grams, for adults. */
val SALT_A_DAY_G = BigDecimal("5")
val SODIUM_A_DAY_MG = BigDecimal("2000")

/**
 * The part of the day's salt in one serving or pack, in whole per cent, rounded up so that it never sounds like
 * less. If the label gives salt and sodium and they differ, the larger part counts. Null when neither is known.
 */
fun saltPartOfDay(
    portions: List<NutrientPortions>,
    size: (NutrientPortions) -> PortionAmount?,
): BigDecimal? = largestSaltPart(portions, size)?.first

/** True when the label gives only a limit for it, for example "less than 40 mg sodium". */
fun isSaltPartBelow(
    portions: List<NutrientPortions>,
    size: (NutrientPortions) -> PortionAmount?,
): Boolean = largestSaltPart(portions, size)?.second == true

private fun largestSaltPart(
    portions: List<NutrientPortions>,
    size: (NutrientPortions) -> PortionAmount?,
): Pair<BigDecimal, Boolean>? =
    portions
        .mapNotNull { portion ->
            val day =
                when (portion.nutrient) {
                    Nutrient.SALT -> SALT_A_DAY_G
                    Nutrient.SODIUM -> SODIUM_A_DAY_MG
                    else -> return@mapNotNull null
                }
            size(portion)?.let { it.value.movePointRight(2).divide(day, 0, RoundingMode.CEILING) to it.isBelow }
        }.maxWithOrNull(compareBy({ it.first }, { !it.second }))
