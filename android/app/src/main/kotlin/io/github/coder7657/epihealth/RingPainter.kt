package io.github.coder7657.epihealth

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.core.graphics.ColorUtils
import io.github.coder7657.epihealth.core.Band
import io.github.coder7657.epihealth.core.HOURS_A_DAY
import io.github.coder7657.epihealth.core.Ring
import io.github.coder7657.epihealth.core.Run
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** The words on the ring. */
data class RingWords(
    val bands: Map<Band, String>,
    val am: String,
    val pm: String,
    /** For the hours after midnight. The first that fits counts. */
    val tomorrow: Map<Band, List<String>> = emptyMap(),
)

/** Draws the hours on the ring. It keeps everything it draws with, because it runs for every frame of a turn. */
class RingPainter(
    private val words: RingWords,
    font: Typeface?,
) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bandText = text(font, 700, BAND_SIZE)
    private val hourText = text(font, 690, 196f)
    private val halfText = text(font, 640, 100f)
    private val ink = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val numbers = List(12) { Stamp(if (it == 0) "12" else "$it", hourText, 0.375f) }
    private val am = Stamp(words.am, halfText, 0.334f)
    private val pm = Stamp(words.pm, halfText, 0.334f)
    private val path = Path()
    private val matrix = Matrix()
    private val values = FloatArray(9)
    private val today = words.bands.mapValues { listOf(it.value) }
    private val all = (words.bands.values + words.tomorrow.values.flatten()).toSet()
    private val letters =
        all.associateWith { word ->
            FloatArray(word.length).also { widths ->
                bandText.getTextWidths(word, widths)
                widths.indices.forEach { widths[it] = ((widths[it] + 2) / PER_RADIAN).toFloat() }
            }
        }
    private val stamps =
        all
            .flatMap { it.toList() }
            .toSet()
            .associateWith { Stamp("$it", bandText, 0.375f) }
    private val lengths = letters.mapValues { it.value.sum() }
    private var printed: List<Run>? = null
    private var texts = emptyList<RingText>()

    private fun text(
        font: Typeface?,
        weight: Int,
        size: Float,
    ) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = font
        fontVariationSettings = "'wght' $weight"
        textSize = size
        textAlign = Paint.Align.CENTER
    }

    /** An empty ring, for when there is no picture of one. */
    fun drawPlain(canvas: Canvas) {
        fillArc(canvas, -MAX, MAX, -0.12, 0.0, RIM)
        fillArc(canvas, -MAX, MAX, 0.0, 1.0, IVORY)
        fillArc(canvas, -MAX, MAX, 1.0, 1.05, BRASS)
        path.rewind()
        val y = Ring.y(0.0, 1.0).toFloat()
        path.moveTo(MIDDLE, y + 14)
        path.lineTo(MIDDLE - 11, y - 8)
        path.lineTo(MIDDLE + 11, y - 8)
        path.close()
        fill.color = BRASS
        canvas.drawPath(path, fill)
    }

    fun draw(
        canvas: Canvas,
        runs: List<Run>,
        hour: Double,
        now: Double,
        isPaperText: Boolean,
    ) {
        fill.alpha = 255
        if (runs !== printed) {
            printed = runs
            texts = textsOn(runs)
        }
        runs.forEach { drawRun(canvas, it, hour, if (isPaperText) 230 else 255) }
        for (index in texts.indices) drawText(canvas, texts[index], hour)
        val colour = if (isPaperText) PAPER_COLOUR else INK_COLOUR
        val seen = MAX / Ring.HOUR
        val first = maxOf(0, ceil((hour - seen) * 4).toInt())
        val last = minOf((runs.lastOrNull()?.to ?: (2 * HOURS_A_DAY)) * 4 - 1, floor((hour + seen) * 4).toInt())
        for (quarter in first..last) {
            val angle = (quarter / 4.0 - hour) * Ring.HOUR
            drawMark(canvas, quarter, angle, colour, isPast = quarter / 4.0 < now - 0.01)
            if (quarter == MIDNIGHT) drawLine(canvas, angle, 0.0, angle, BAND)
        }
    }

    private fun drawRun(
        canvas: Canvas,
        run: Run,
        hour: Double,
        alpha: Int,
    ) {
        val colour = ColorUtils.setAlphaComponent(COLOURS[run.band] ?: return, alpha)
        val from = maxOf((run.from - hour) * Ring.HOUR, -MAX)
        val to = minOf((run.to - hour) * Ring.HOUR, MAX)
        if (to <= from) return
        fillArc(canvas, from, to, 0.0, BAND, colour)
        if (run.band == Band.UNKNOWN) hatch(canvas, run, hour)
    }

    /** Smaller letters are better than none, because colour alone doesn't tell everybody something. */
    fun textsOn(runs: List<Run>) =
        runs.mapNotNull { run ->
            val fitting = (if (run.isTomorrow) words.tomorrow else today)[run.band].orEmpty()
            run.text(fitting, WORD_SIZES) { lengths.getValue(it).toDouble() }
        }

    private fun drawText(
        canvas: Canvas,
        text: RingText,
        hour: Double,
    ) {
        val widths = letters.getValue(text.word)
        ink.color = if (text.run.band == Band.DANGER) PAPER_COLOUR else INK_COLOUR
        for (start in text.starts) {
            var angle = start - hour * Ring.HOUR
            for (index in text.word.indices) {
                val width = widths[index] * text.size
                val middle = angle + width / 2
                angle += width
                if (abs(middle) >= MAX) continue
                ink.alpha = (255 * paleness(middle)).toInt()
                stamp(canvas, stamps.getValue(text.word[index]), middle, BAND / 2, text.size, 1.25f)
            }
        }
    }

    /** Everything on the ring goes out at its ends. */
    private fun paleness(angle: Double) = minOf(1.0, (MAX - abs(angle)) / FADE)

    /**
     * Stripes, so that "not known" can't be taken for a cooler hour, also when its word doesn't fit. None runs through
     * the word.
     */
    private fun hatch(
        canvas: Canvas,
        run: Run,
        hour: Double,
    ) {
        var text: RingText? = null
        for (index in texts.indices) if (texts[index].run === run) text = texts[index]
        line.color = STRIPE
        line.strokeWidth = 3f
        for (index in run.from * STRIPES until run.to * STRIPES) {
            val from = index.toDouble() / STRIPES * Ring.HOUR
            val length = 0.7 / STRIPES * Ring.HOUR
            if (text?.isAt(from, from + length) == true) continue
            val start = from - hour * Ring.HOUR
            val end = start + length
            if (start > -MAX && end < MAX) drawLine(canvas, start, 0.0, end, BAND)
        }
    }

    private fun drawMark(
        canvas: Canvas,
        quarter: Int,
        angle: Double,
        colour: Int,
        isPast: Boolean,
    ) {
        val isHour = quarter % 4 == 0
        val alpha =
            when {
                isPast -> 82
                isHour -> 255
                else -> 128
            } * paleness(angle)
        line.color = colour
        line.alpha = alpha.toInt()
        line.strokeWidth = if (isHour) 4.6f else 3.1f
        drawLine(canvas, angle, BAND + 0.03, angle, BAND + if (isHour) 0.08 else 0.055)
        if (!isHour) return
        val number = quarter / 4 % HOURS_A_DAY
        ink.color = colour
        ink.alpha = alpha.toInt()
        stamp(canvas, numbers[number % 12], angle, 0.79, 1f, 1.45f)
        stamp(canvas, if (number < 12) am else pm, angle, 0.475, 1f, 1.45f)
    }

    private fun drawLine(
        canvas: Canvas,
        angle1: Double,
        depth1: Double,
        angle2: Double,
        depth2: Double,
    ) = canvas.drawLine(
        Ring.x(angle1, depth1).toFloat(),
        Ring.y(angle1, depth1).toFloat(),
        Ring.x(angle2, depth2).toFloat(),
        Ring.y(angle2, depth2).toFloat(),
        line,
    )

    private fun fillArc(
        canvas: Canvas,
        from: Double,
        to: Double,
        outer: Double,
        inner: Double,
        colour: Int,
    ) {
        val steps = maxOf(2, ceil((to - from) / 0.04).toInt())
        path.rewind()
        for (index in 0..steps) point(from + (to - from) * index / steps, outer, isFirst = index == 0)
        for (index in steps downTo 0) point(from + (to - from) * index / steps, inner, isFirst = false)
        path.close()
        fill.color = colour
        canvas.drawPath(path, fill)
    }

    private fun point(
        angle: Double,
        depth: Double,
        isFirst: Boolean,
    ) {
        val x = Ring.x(angle, depth).toFloat()
        val y = Ring.y(angle, depth).toFloat()
        if (isFirst) path.moveTo(x, y) else path.lineTo(x, y)
    }

    /** Lays the text flat on the ring at this point. */
    private fun stamp(
        canvas: Canvas,
        stamp: Stamp,
        angle: Double,
        depth: Double,
        size: Float,
        stretch: Float,
    ) {
        val x = Ring.x(angle, depth)
        val y = Ring.y(angle, depth)
        values[Matrix.MSCALE_X] = ((Ring.x(angle + TINY, depth) - x) / (TINY * PER_RADIAN)).toFloat() * size
        values[Matrix.MSKEW_Y] = ((Ring.y(angle + TINY, depth) - y) / (TINY * PER_RADIAN)).toFloat() * size
        values[Matrix.MSKEW_X] = ((Ring.x(angle, depth - TINY) - x) / (TINY * PER_DEPTH)).toFloat() * size * stretch
        values[Matrix.MSCALE_Y] = ((Ring.y(angle, depth - TINY) - y) / (TINY * PER_DEPTH)).toFloat() * size * stretch
        values[Matrix.MTRANS_X] = x.toFloat()
        values[Matrix.MTRANS_Y] = y.toFloat()
        values[Matrix.MPERSP_2] = 1f
        matrix.setValues(values)
        stamp.draw(canvas, matrix, ink)
    }

    private companion object {
        /** How far to each side the ring is drawn, in radians. */
        const val MAX = 1.5

        /** The hours and words get paler over this much at both ends. */
        const val FADE = 0.25

        /** The outer part of the ring, which carries the colour and its word. */
        const val BAND = 0.3
        const val BAND_SIZE = 118f
        val WORD_SIZES = listOf(1f, 104 / BAND_SIZE, 90 / BAND_SIZE, 76 / BAND_SIZE)
        const val STRIPES = 6
        const val MIDNIGHT = HOURS_A_DAY * 4
        const val MIDDLE = 390f
        const val TINY = 0.01
        const val PER_RADIAN = 8192 / (2 * PI)
        const val PER_DEPTH = 512.0
        const val INK_COLOUR = 0xFF1F1615.toInt()
        const val PAPER_COLOUR = 0xFFFBF5E9.toInt()
        const val STRIPE = 0x801F1615.toInt()
        const val RIM = 0xFF2A1410.toInt()
        const val IVORY = 0xFFE6D7B8.toInt()
        const val BRASS = 0xFFB08A3E.toInt()
        val COLOURS =
            mapOf(
                Band.DANGER to 0xFFA3283B.toInt(),
                Band.CAUTION to 0xFFE3A32B.toInt(),
                Band.BELOW to 0xFF9BA392.toInt(),
                Band.UNKNOWN to 0xFFB4B1AA.toInt(),
            )
    }
}
