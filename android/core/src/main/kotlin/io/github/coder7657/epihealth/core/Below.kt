package io.github.coder7657.epihealth.core

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * A label's "<0.5" says only that there is less than that. It must never count as exactly 0.5, so the sign stays with
 * the number wherever it goes.
 */
fun isBelow(text: String) = text.trimStart().startsWith('<')

/** The number itself, without the sign. */
fun withoutBelow(text: String) = if (isBelow(text)) text.trimStart().drop(1).trim() else text.trim()

/** For a box of a page. A limit is rounded up, because "less than" would be wrong with a smaller one. */
fun numberText(
    value: BigDecimal,
    places: Int,
    isBelow: Boolean,
): String {
    val rounding = if (isBelow) RoundingMode.CEILING else RoundingMode.HALF_UP
    val number = value.setScale(places, rounding).stripTrailingZeros().toPlainString()
    return if (isBelow) "<$number" else number
}
