package io.github.coder7657.epihealth

import io.github.coder7657.epihealth.core.Ring
import io.github.coder7657.epihealth.core.Run
import kotlin.math.ceil

/** How far to each side of the pointer a word can be read well, in radians. */
private const val IN_VIEW = 0.95

/** Between a word and the border of its colour. */
private const val MARGIN = 0.03

/** Between two repeats of a word, so that the rim stays calm. */
private const val GAP = Ring.HOUR

/** A word that is printed on the ring. It turns with the numbers, so nothing here depends on where the dial stands. */
class RingText(
    val run: Run,
    val word: String,
    val size: Float,
    /** Of one repeat, in radians. */
    val length: Double,
    /** Where each repeat begins, in radians after midnight. */
    val starts: List<Double>,
) {
    /** Whether a repeat stands here, with a little room around it. Both in radians after midnight. */
    fun isAt(
        from: Double,
        to: Double,
    ): Boolean {
        for (index in starts.indices) {
            if (to > starts[index] - MARGIN && from < starts[index] + length + MARGIN) return true
        }
        return false
    }
}

/**
 * The first of the [words] that fits, in the largest of the [sizes]. A long run repeats it evenly, and only so often
 * that one repeat can be read wherever the dial stands. Null when nothing fits: the colour, its stripes and the large
 * words still tell it.
 */
fun Run.text(
    words: List<String>,
    sizes: List<Float>,
    lengthOf: (String) -> Double,
): RingText? {
    val from = from * Ring.HOUR
    val length = to * Ring.HOUR - from
    for (word in words) {
        for (size in sizes) {
            val own = lengthOf(word) * size
            if (own + 2 * MARGIN > length) continue
            val apart = 2 * IN_VIEW - own
            val count = if (apart > 0) ceil(length / apart).toInt() else Int.MAX_VALUE
            if (count > 1 && own + GAP > length / count) continue
            return RingText(this, word, size, own, List(count) { from + length * (it + 0.5) / count - own / 2 })
        }
    }
    return null
}
