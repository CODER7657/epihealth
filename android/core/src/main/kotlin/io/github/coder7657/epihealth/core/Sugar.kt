package io.github.coder7657.epihealth.core

import kotlin.math.ceil
import kotlin.math.roundToInt

/** Labels list both, and they are different amounts. */
enum class SugarKind { ADDED, TOTAL }

/** Grams and millilitres are never treated as the same. */
enum class Measure { ML, G }

/** What the sugar on the label is counted for. */
enum class Per(
    val hundredOf: Measure?,
) {
    HUNDRED_ML(Measure.ML),
    HUNDRED_G(Measure.G),
    SERVING(null),
    PACK(null),
}

/** What the person typed and chose, exactly as it is. Nothing is filled in for them. */
data class Label(
    val kind: SugarKind? = null,
    val sugar: String = "",
    val per: Per? = null,
    val serving: String = "",
    val servingIn: Measure? = null,
    val pack: String = "",
    val packIn: Measure? = null,
)

enum class LabelField { KIND, SUGAR, PER, SERVING, PACK }

enum class LabelProblem {
    MISSING,
    NOT_A_NUMBER,

    /** "1,000" is a thousand for one person and one for another. */
    UNCLEAR_NUMBER,
    NOT_ABOVE_ZERO,
    TOO_LARGE,
    NO_MEASURE,
    MORE_THAN_FITS,
    OTHER_MEASURE,
    LARGER_THAN_PACK,

    /** It comes from a photo and could be read wrongly, so the person must agree to it. */
    NOT_CHECKED,
}

sealed interface LabelAnswer {
    /** If something is unsure, the person is asked. */
    data class Ask(
        val field: LabelField,
        val problem: LabelProblem,
    ) : LabelAnswer

    data class Sugar(
        val grams: Double,
        val kind: SugarKind,
        /** False when only one serving is known. */
        val isWholePack: Boolean,
        /** There is less than [grams], and nobody knows how much. */
        val isBelow: Boolean = false,
    ) : LabelAnswer {
        /**
         * To the nearest half. Zero also for a little sugar, which [grams] tells apart from none. A limit is rounded up.
         */
        val cubes = (grams / GRAMS_IN_CUBE * 2).let { if (isBelow) ceil(it - TINY) else it.roundToInt().toDouble() } / 2
    }
}

const val GRAMS_IN_CUBE = 4.0

/** For the error of the calculation itself. */
private const val TINY = 1e-9

/** Ten litres. No packaged drink is larger, so more is a slip of the finger. */
private const val LARGEST = 10_000.0
private val NUMBER = Regex("""\d{1,6}(?:[.,](\d{1,6}))?""")

fun Label.answer(): LabelAnswer =
    try {
        sum()
    } catch (question: Question) {
        question.ask
    }

private class Question(
    val ask: LabelAnswer.Ask,
) : Exception(null, null, false, false)

private fun ask(
    field: LabelField,
    problem: LabelProblem,
): Nothing = throw Question(LabelAnswer.Ask(field, problem))

private class Amount(
    val value: Double,
    val measure: Measure,
)

private fun Label.sum(): LabelAnswer.Sugar {
    val kind = kind ?: ask(LabelField.KIND, LabelProblem.MISSING)
    val isBelow = isBelow(sugar)
    val sugar =
        read(withoutBelow(sugar), LabelField.SUGAR)
            ?: ask(LabelField.SUGAR, if (isBelow) LabelProblem.NOT_A_NUMBER else LabelProblem.MISSING)
    if (isBelow && sugar == 0.0) ask(LabelField.SUGAR, LabelProblem.NOT_A_NUMBER)
    val per = per ?: ask(LabelField.PER, LabelProblem.MISSING)
    // It is asked for only when the sugar is counted for one serving. An older entry must not count.
    val serving = if (per == Per.SERVING) amount(serving, servingIn, LabelField.SERVING) else null
    val pack = amount(pack, packIn, LabelField.PACK)
    if (serving != null && pack != null && serving.measure == pack.measure && serving.value > pack.value) {
        ask(LabelField.SERVING, LabelProblem.LARGER_THAN_PACK)
    }
    val base = per.hundredOf?.let { Amount(100.0, it) } ?: if (per == Per.PACK) pack else serving
    // Nothing holds more grams of sugar than its own size, also not in millilitres.
    if (sugar > (base?.value ?: LARGEST)) ask(LabelField.SUGAR, LabelProblem.MORE_THAN_FITS)
    val grams =
        when {
            // The label says it already.
            per == Per.PACK || (per == Per.SERVING && pack == null) -> sugar

            pack == null -> ask(LabelField.PACK, LabelProblem.MISSING)

            base == null -> ask(LabelField.SERVING, LabelProblem.MISSING)

            base.measure != pack.measure -> ask(LabelField.PACK, LabelProblem.OTHER_MEASURE)

            else -> sugar * pack.value / base.value
        }
    return LabelAnswer.Sugar(grams, kind, isWholePack = per == Per.PACK || pack != null, isBelow)
}

private fun amount(
    text: String,
    measure: Measure?,
    field: LabelField,
): Amount? {
    val value = read(text, field) ?: return null
    if (value <= 0) ask(field, LabelProblem.NOT_ABOVE_ZERO)
    return Amount(value, measure ?: ask(field, LabelProblem.NO_MEASURE))
}

/** Null when nothing was typed. Digits of every script count, because keyboards have them. */
private fun read(
    text: String,
    field: LabelField,
): Double? {
    val plain =
        text
            .trim()
            .map { if (it.isDigit()) it.digitToInt().digitToChar() else it }
            .joinToString("")
    if (plain.isEmpty()) return null
    val match = NUMBER.matchEntire(plain) ?: ask(field, LabelProblem.NOT_A_NUMBER)
    if (match.groupValues[1].length == 3 && !plain.startsWith("0")) ask(field, LabelProblem.UNCLEAR_NUMBER)
    val value = plain.replace(',', '.').toDouble()
    if (value > LARGEST) ask(field, LabelProblem.TOO_LARGE)
    return value
}
