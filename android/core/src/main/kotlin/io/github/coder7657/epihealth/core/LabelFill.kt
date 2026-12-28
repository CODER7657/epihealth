package io.github.coder7657.epihealth.core

import java.math.BigDecimal
import java.math.RoundingMode

/** The numbers of a photo in the fields of the page. What the photo doesn't show stays empty. */
data class FilledLabel(
    val label: Label = Label(),
    val found: Set<LabelField> = emptySet(),
    /** Of the [found] ones, those that the person must agree to one by one. */
    val unsure: Set<LabelField> = emptySet(),
)

/**
 * Takes total sugar before added sugar, because it is never the smaller one: "0 g added" on a juice would look like
 * no sugar at all.
 */
fun ReadLabel.fill(): FilledLabel {
    val sugar =
        values
            .filter { it.nutrient == Nutrient.TOTAL_SUGAR || it.nutrient == Nutrient.ADDED_SUGAR }
            .filter { it.unit != LabelUnit.KCAL && (!it.perPack || pack != null) }
            .minWithOrNull(compareBy({ it.nutrient != Nutrient.TOTAL_SUGAR }, ::steps, { it.position }))
    // A pack is one serving of its own size.
    val serving = if (sugar?.perPack == true) pack else serving
    val found =
        buildMap {
            sugar?.let {
                put(LabelField.KIND, it.confidence)
                put(LabelField.SUGAR, it.confidence)
                // Without it the page asks, as it does for a typed number.
                if (it.per != null) put(LabelField.PER, it.confidence)
            }
            serving?.let { put(LabelField.SERVING, it.confidence) }
            pack?.let { put(LabelField.PACK, it.confidence) }
        }
    return FilledLabel(
        Label(
            kind =
                when (sugar?.nutrient) {
                    Nutrient.TOTAL_SUGAR -> SugarKind.TOTAL
                    Nutrient.ADDED_SUGAR -> SugarKind.ADDED
                    else -> null
                },
            sugar = sugar?.run { if (unit == LabelUnit.MG) value / 1000 else value }.typed(),
            per = sugar?.per,
            serving = serving?.value.typed(),
            servingIn = serving?.measure,
            pack = pack?.value.typed(),
            packIn = pack?.measure,
        ),
        found.keys,
        found.filterValues { it == Confidence.CHECK }.keys,
    )
}

/** How much is still to be asked before the sugar of the whole pack is known. */
private fun ReadLabel.steps(sugar: LabelValue) =
    when {
        sugar.per == null -> 3
        sugar.perPack -> 0
        sugar.per.hundredOf == null -> 1
        sugar.per.hundredOf == pack?.measure -> 0
        else -> 2
    }

/** As a person would type it. Three places after a point would look like a thousand, except below one. */
private fun Double?.typed(): String {
    if (this == null) return ""
    val places = if (this < 1) 3 else 2
    return BigDecimal
        .valueOf(this)
        .setScale(places, RoundingMode.HALF_UP)
        .stripTrailingZeros()
        .toPlainString()
}
