package io.github.coder7657.epihealth

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import kotlin.math.ceil

private const val EDGE = 2

/**
 * A text as a small picture. Letters that lie on the turning ring have another shape in every frame, and Android
 * would work out each of them again and again. A picture is only moved.
 */
class Stamp(
    text: String,
    paint: Paint,
    /** How far the letters go down from the middle, as a part of their size. */
    half: Float,
) {
    private val top = -paint.fontMetrics.top + EDGE
    private val picture =
        createBitmap(
            ceil(paint.measureText(text)).toInt() + 2 * EDGE,
            ceil(top + paint.fontMetrics.bottom).toInt() + EDGE,
            Bitmap.Config.ALPHA_8,
        ).apply {
            Canvas(this).drawText(text, width / 2f, top, paint)
            // It is mostly drawn much smaller.
            setHasMipMap(true)
        }
    private val middle = paint.textSize * half - top

    /** The middle of the letters comes to the zero point of this [matrix], which is changed. */
    fun draw(
        canvas: Canvas,
        matrix: Matrix,
        ink: Paint,
    ) {
        matrix.preTranslate(-picture.width / 2f, middle)
        canvas.drawBitmap(picture, matrix, ink)
    }
}
