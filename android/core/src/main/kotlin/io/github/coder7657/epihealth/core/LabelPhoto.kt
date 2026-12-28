package io.github.coder7657.epihealth.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

class GreyPicture(
    val width: Int,
    val height: Int,
    val pixels: ByteArray,
) {
    init {
        require(width > 0 && height > 0 && width.toLong() * height == pixels.size.toLong())
    }
}

enum class PhotoProblem {
    TOO_SMALL,
    TOO_DARK,
    TOO_BRIGHT,
    BLURRED,
}

private const val WHITE = 255
private const val MIN_SIDE = 64 // A narrow crop leaves little room for a line of readable characters.
private const val EXPOSURE_TAIL = 0.01 // Ignore isolated highlights and isolated dark spots.
private const val DARK_CEILING = 55 // Even the bright end of the useful range is deep in shadow.
private const val BRIGHT_FLOOR = 210 // The darkest useful pixels barely separate from white.
private const val FOCUS_SIDE = 800 // Keep small strokes while bounding the cost of the focus check.
private const val MIN_CONTRAST = 18 // A nearly flat exposure has too little separation for OCR.
private const val MIN_EDGE_CRISPNESS = 0.48 // Spread-out transitions have weak second differences.
private const val MAX_EDGE_CRISPNESS = 2.65 // Independent pixel noise is near 3, isolated steps near 2.
private const val LIGHT_TILE = 64 // Estimate the paper tone across several strokes at phone resolution.
private const val INK_TAIL = 0.02 // Sparse letters should influence polarity without relying on extrema.
private const val PAPER_TOLERANCE = 6 // Leave small deviations from the estimated paper tone white.
private const val INK_GAIN = 1.5 // Restore some contrast lost to shadows.
private const val TILT_SIDE = 480 // Keep line spacing while making repeated projections cheap.
private const val MAX_TILT = 15
private const val MIN_LINE_COHERENCE = 3.0 // Aligned edges should add much more than independent ones.
private const val PEAK_SEPARATION = 3 // Compare against angles outside the immediate peak.
private const val PEAK_RATIO = 1.2 // Avoid choosing between competing directions of similar strength.

fun GreyPicture.problem(): PhotoProblem? {
    if (minOf(width, height) < MIN_SIDE) return PhotoProblem.TOO_SMALL

    val histogram = IntArray(WHITE + 1)
    for (pixel in pixels) histogram[pixel.toInt() and WHITE]++
    val low = histogram.percentile(pixels.size, EXPOSURE_TAIL)
    val high = histogram.percentile(pixels.size, 1 - EXPOSURE_TAIL)
    if (high <= DARK_CEILING) return PhotoProblem.TOO_DARK
    if (low >= BRIGHT_FLOOR) return PhotoProblem.TOO_BRIGHT
    if (high - low < MIN_CONTRAST) return PhotoProblem.BLURRED

    val crispness = reduced(FOCUS_SIDE).edgeCrispness()
    return if (crispness in MIN_EDGE_CRISPNESS..MAX_EDGE_CRISPNESS) null else PhotoProblem.BLURRED
}

private fun GreyPicture.edgeCrispness(): Double {
    var slopes = 0L
    var changes = 0L
    for (y in 1 until height - 1) {
        for (x in 1 until width - 1) {
            val index = y * width + x
            val center = level(index)
            val left = center - level(index - 1)
            val right = level(index + 1) - center
            val above = center - level(index - width)
            val below = level(index + width) - center
            slopes += left * left + right * right + above * above + below * below
            changes += (right - left) * (right - left) + (below - above) * (below - above)
        }
    }
    return 2.0 * changes / maxOf(1L, slopes)
}

fun GreyPicture.evenLight(): GreyPicture {
    val columns = 1 + (width - 1) / LIGHT_TILE
    val rows = 1 + (height - 1) / LIGHT_TILE
    val paper = IntArray(columns * rows)
    val histogram = IntArray(WHITE + 1)
    var polarity = 0L
    for (row in 0 until rows) {
        val top = (row.toLong() * height / rows).toInt()
        val bottom = ((row + 1L) * height / rows).toInt()
        for (column in 0 until columns) {
            val left = (column.toLong() * width / columns).toInt()
            val right = ((column + 1L) * width / columns).toInt()
            histogram.fill(0)
            for (y in top until bottom) {
                for (x in left until right) histogram[level(y * width + x)]++
            }
            val count = (right - left) * (bottom - top)
            val middle = histogram.percentile(count, 0.5)
            paper[row * columns + column] = middle
            val low = histogram.percentile(count, INK_TAIL)
            val high = histogram.percentile(count, 1 - INK_TAIL)
            polarity += (2 * middle - low - high).toLong() * count
        }
    }

    val sign = if (polarity < 0) -1 else 1
    val result = ByteArray(pixels.size)
    for (y in 0 until height) {
        val row = ((y + 0.5) * rows / height - 0.5).coerceIn(0.0, rows - 1.0)
        val top = row.toInt() * columns
        val bottom = minOf(top + columns, paper.size - columns)
        for (x in 0 until width) {
            val column = ((x + 0.5) * columns / width - 0.5).coerceIn(0.0, columns - 1.0)
            val left = column.toInt()
            val right = minOf(left + 1, columns - 1)
            val upper = mix(paper[top + left], paper[top + right], column - left)
            val lower = mix(paper[bottom + left], paper[bottom + right], column - left)
            val background = upper + (lower - upper) * (row - row.toInt())
            val index = y * width + x
            val ink = ((background - level(index)) * sign - PAPER_TOLERANCE) * INK_GAIN
            result[index] = (WHITE - ink).coerceIn(0.0, WHITE.toDouble()).roundToInt().toByte()
        }
    }
    return GreyPicture(width, height, result)
}

fun GreyPicture.tilt(): Double {
    if (minOf(width, height) < 3) return 0.0
    return reduced(TILT_SIDE).lineAngle()
}

private fun GreyPicture.lineAngle(): Double {
    val edges = IntArray(width * (height - 1))
    var energy = 0L
    for (index in edges.indices) {
        val edge = level(index + width) - level(index)
        edges[index] = edge
        energy += edge * edge
    }
    if (energy == 0L) return 0.0

    // Signed vertical differences cancel slow lighting changes and reinforce aligned stroke edges.
    val projection = DoubleArray(height + width + 2)
    val shift = DoubleArray(width)

    fun score(degrees: Double): Double {
        projection.fill(0.0)
        val slope = tan(Math.toRadians(degrees))
        for (x in shift.indices) shift[x] = width / 2.0 - slope * x
        for (y in 0 until height - 1) {
            for (x in 0 until width) {
                val edge = edges[y * width + x]
                if (edge == 0) continue
                val position = y + shift[x]
                val bin = position.toInt()
                val fraction = position - bin
                projection[bin] += edge * (1 - fraction)
                projection[bin + 1] += edge * fraction
            }
        }
        return projection.sumOf { it * it }
    }

    val scores = DoubleArray(2 * MAX_TILT + 1) { score((it - MAX_TILT).toDouble()) }
    val peak = scores.indices.maxByOrNull { scores[it] } ?: return 0.0
    val rival = scores.indices.filter { abs(it - peak) >= PEAK_SEPARATION }.maxOf { scores[it] }
    if (scores[peak] < maxOf(energy * MIN_LINE_COHERENCE, rival * PEAK_RATIO)) return 0.0
    val coarse = peak - MAX_TILT
    var angle = coarse.toDouble()
    var best = scores[peak]
    for (offset in -3..3) {
        if (offset == 0) continue
        val candidate = coarse + offset * 0.25
        if (abs(candidate) > MAX_TILT) continue
        val strength = score(candidate)
        if (strength > best) {
            angle = candidate
            best = strength
        }
    }
    return angle
}

/** Corrects a clockwise tilt by rotating counterclockwise through [degrees]. */
fun GreyPicture.turned(degrees: Double): GreyPicture {
    if (!degrees.isFinite() || degrees % 360.0 == 0.0) return this
    val radians = Math.toRadians(degrees % 360.0)
    val cosine = cos(radians).snapAxis()
    val sine = sin(radians).snapAxis()
    val outWidth = ceil(width * abs(cosine) + height * abs(sine)).toInt()
    val outHeight = ceil(width * abs(sine) + height * abs(cosine)).toInt()
    if (outWidth.toLong() * outHeight > Int.MAX_VALUE - 8) return this

    val result = ByteArray(outWidth * outHeight)
    val left = -(outWidth - 1) / 2.0
    val top = -(outHeight - 1) / 2.0
    val centerX = (width - 1) / 2.0
    val centerY = (height - 1) / 2.0
    for (y in 0 until outHeight) {
        val rowX = left * cosine - (top + y) * sine + centerX
        val rowY = left * sine + (top + y) * cosine + centerY
        for (x in 0 until outWidth) {
            result[y * outWidth + x] = sample(rowX + x * cosine, rowY + x * sine)
        }
    }
    return GreyPicture(outWidth, outHeight, result)
}

private fun GreyPicture.sample(
    x: Double,
    y: Double,
): Byte {
    if (x <= -1 || x >= width || y <= -1 || y >= height) return WHITE.toByte()
    val left = floor(x).toInt()
    val top = floor(y).toInt()
    val upper = mix(levelOrWhite(left, top), levelOrWhite(left + 1, top), x - left)
    val lower = mix(levelOrWhite(left, top + 1), levelOrWhite(left + 1, top + 1), x - left)
    return (upper + (lower - upper) * (y - top)).roundToInt().toByte()
}

private fun GreyPicture.levelOrWhite(
    x: Int,
    y: Int,
): Int = if (x in 0 until width && y in 0 until height) level(y * width + x) else WHITE

private fun GreyPicture.reduced(limit: Int): GreyPicture {
    val step = 1 + (maxOf(width, height) - 1) / limit
    if (step == 1) return this
    val smallWidth = 1 + (width - 1) / step
    val smallHeight = 1 + (height - 1) / step
    val result = ByteArray(smallWidth * smallHeight)
    for (y in 0 until smallHeight) {
        val top = y * step
        val bottom = top + minOf(step, height - top)
        for (x in 0 until smallWidth) {
            val left = x * step
            val right = left + minOf(step, width - left)
            var sum = 0L
            for (sourceY in top until bottom) {
                for (sourceX in left until right) sum += level(sourceY * width + sourceX)
            }
            result[y * smallWidth + x] = (sum / ((bottom - top) * (right - left))).toByte()
        }
    }
    return GreyPicture(smallWidth, smallHeight, result)
}

private fun GreyPicture.level(index: Int): Int = pixels[index].toInt() and WHITE

private fun IntArray.percentile(
    count: Int,
    fraction: Double,
): Int {
    var rank = ((count - 1) * fraction).toInt()
    for (value in indices) {
        rank -= this[value]
        if (rank < 0) return value
    }
    return lastIndex
}

private fun mix(
    a: Int,
    b: Int,
    fraction: Double,
): Double = a + (b - a) * fraction

private fun Double.snapAxis(): Double = if (abs(this) < 1e-12) 0.0 else this
