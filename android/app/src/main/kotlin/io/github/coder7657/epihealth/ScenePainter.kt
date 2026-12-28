package io.github.coder7657.epihealth

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.runtime.Immutable
import androidx.core.graphics.withClip
import androidx.core.graphics.withRotation
import androidx.core.graphics.withTranslation
import io.github.coder7657.epihealth.core.HOURS_A_DAY
import io.github.coder7657.epihealth.core.Overlay
import io.github.coder7657.epihealth.core.Pictures
import io.github.coder7657.epihealth.core.Run
import io.github.coder7657.epihealth.core.nightness
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/** Where the person stands: the feet, and the height, in the units of the pictures. */
enum class Spot(
    val x: Float,
    val y: Float,
    val height: Float,
) {
    OUTSIDE(426f, 1158f, 117f),
    SHADE(498.5f, 1104f, 113f),
    HOME(247.5f, 1100f, 112f),

    /** Beside the sugar. */
    CUBES(620f, 1140f, 118f),
}

/** What the drawing shows. Made from the same result as the words. */
@Immutable
data class Scene(
    /** Null when turning would tell nothing. The ring is empty then. Without any run it has only its hours. */
    val runs: List<Run>?,
    val overlay: Overlay,
    val spot: Spot,
    /** A mild hour is only "cooler" then. */
    val isHeatDay: Boolean,
    val isHeatTomorrow: Boolean = false,
)

/** What changes from frame to frame. */
class Moment {
    var hour = 0.0
    var now = 0.0
    var x = 0f
    var y = 0f
    var height = 0f
    var smoke = 0f

    /** From 0 to 1. */
    var fog = 0f

    /** Of the opening: how many hours the ring is away, how far the kite has risen, and how clearly it is seen. */
    var turn = 0.0
    var rise = 1f
    var kite = 0f

    /** Cubes of sugar, and how far they have fallen: from 0 to 1. */
    var cubes = 0.0
    var fall = 0f
}

/**
 * The world under the glass, from the back to the front. All positions are on a screen of 780 x 1560,
 * and the caller moves and scales the canvas. Nothing is made anew for a frame.
 */
class ScenePainter(
    private val ring: RingPainter,
) {
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG)
    private val string =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
        }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x57180F08 }
    private val cubeShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1A1408.toInt() }
    private val haze =
        Paint().apply {
            shader = LinearGradient(0f, 580f, 0f, 1250f, 0x2EC48C42, 0xB8BC843E.toInt(), Shader.TileMode.CLAMP)
        }
    private val puff =
        Paint().apply {
            shader = RadialGradient(0f, 0f, 1f, 0x4DE2B470, 0x00E2B470, Shader.TileMode.CLAMP)
        }
    private val wipe =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 104f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
    private val world = RectF(-160f, 508f, 940f, 1508f)
    private val fogged = RectF(21f, 574f, 759f, 1235f)
    private val place = RectF()
    private val part = Rect()
    private val path = Path()
    private val glass =
        Path().apply {
            moveTo(26f, 1130f)
            lineTo(22f, 900f)
            cubicTo(30f, 690f, 190f, 575f, 390f, 575f)
            cubicTo(590f, 575f, 750f, 690f, 758f, 900f)
            lineTo(754f, 1130f)
            arcTo(RectF(26f, 1012f, 754f, 1248f), 0f, 180f)
            close()
        }

    /** One soft shadow under the base. It ends inside the screen on every side, so it never shows an edge. */
    private val floor =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            val steps = List(13) { it / 12f }
            val colours =
                steps.map {
                    Color.argb(
                        (
                            (1 - it).let { x ->
                                x * x * (3 - 2 * x)
                            } * 127
                        ).roundToInt(),
                        12,
                        8,
                        8,
                    )
                }
            shader =
                RadialGradient(
                    0f,
                    0f,
                    1f,
                    colours.toIntArray(),
                    steps.map { 0.62f + 0.38f * it }.toFloatArray(),
                    Shader.TileMode.CLAMP,
                )
        }

    fun draw(
        canvas: Canvas,
        scene: Scene,
        moment: Moment,
        pictures: DayPictures?,
        wiped: Path?,
    ) {
        canvas.withTranslation(LEFT_OF_WORLD, TOP_OF_WORLD) {
            scale(PART, PART)
            drawScene(this, scene, moment, pictures, wiped)
        }
    }

    private fun drawScene(
        canvas: Canvas,
        scene: Scene,
        moment: Moment,
        pictures: DayPictures?,
        wiped: Path?,
    ) {
        val hour = moment.hour % HOURS_A_DAY
        canvas.withTranslation(390f, 1262f) {
            scale(552f, 236f)
            drawCircle(0f, 0f, 1f, floor)
        }
        // A clear world would look calm, so what must be fogged waits for its fog.
        val isReady = pictures != null && (moment.fog == 0f || pictures.fog != null)
        val hasWorld = isReady && drawWorld(canvas, pictures, hour)
        if (!hasWorld) ring.drawPlain(canvas)
        val kite = if (scene.overlay == Overlay.NONE) 1 - nightness(hour).toFloat() else 0f
        if (hasWorld && moment.fog == 0f) drawKite(canvas, pictures, moment, hour, maxOf(kite, moment.kite), STRING)
        // Without a picture the ring is always light.
        scene.runs?.let {
            ring.draw(
                canvas,
                it,
                moment.hour + moment.turn,
                moment.now,
                hasWorld && nightness(hour) > DARK_RING,
            )
        }
        if (!hasWorld) return
        if (scene.overlay != Overlay.FOG) pictures.person?.let { drawPerson(canvas, it, moment, hour) }
        if (moment.cubes > 0) drawCubes(canvas, pictures, moment)
        if (scene.overlay == Overlay.SMOKE) drawSmoke(canvas, moment.smoke)
        if (moment.fog == 0f) return
        pictures.fog?.let { drawFog(canvas, it, wiped, moment.fog) }
        // The kite of the opening flies in front of the fog, which hides everything that isn't known yet.
        drawKite(canvas, pictures, moment, hour, maxOf(kite * (1 - moment.fog), moment.kite), DARK_STRING)
    }

    private fun drawWorld(
        canvas: Canvas,
        pictures: DayPictures,
        hour: Double,
    ): Boolean {
        val position = Pictures.positionAt(hour)
        val index = position.toInt()
        val first = pictures.world(index)
        val second = pictures.world((index + 1) % Pictures.COUNT)
        val below = first ?: second ?: pictures.nearest(index) ?: return false
        canvas.drawBitmap(below, null, world, picture)
        val share = (position - index).toFloat()
        if (first != null && second != null && share > 0) {
            picture.alpha = (share * 255).toInt()
            canvas.drawBitmap(second, null, world, picture)
            picture.alpha = 255
        }
        return true
    }

    private fun drawKite(
        canvas: Canvas,
        pictures: DayPictures,
        moment: Moment,
        hour: Double,
        strength: Float,
        colour: Int,
    ) {
        val kite = pictures.kite ?: return
        if (strength < 0.02f || moment.rise == 0f) return
        val left = 1 - moment.rise
        val x = 345.5f + sin(hour * 2.6).toFloat() * 9 - left * 15
        val y = 690.2f + sin(hour * 3.7).toFloat() * 8 + left * KITE_RISES
        path.rewind()
        path.moveTo(x, y)
        path.quadTo(x + 46 * moment.rise, y + 130 * moment.rise, 330f, 872f)
        string.color = colour
        string.alpha = (strength * 204).toInt()
        canvas.drawPath(path, string)
        place.set(x - 34.5f, y - 38.2f, x + 34.5f, y + 52.8f)
        picture.alpha = (strength * 255).toInt()
        canvas.withRotation(Math.toDegrees(sin(hour * 4.1) * 0.12).toFloat(), x, y) {
            drawBitmap(kite, null, place, picture)
        }
        picture.alpha = 255
    }

    private fun drawPerson(
        canvas: Canvas,
        person: Bitmap,
        moment: Moment,
        hour: Double,
    ) {
        val width = person.width / PERSON_COUNT
        val index = (Math.round(hour).toInt() - PERSON_FIRST_HOUR).coerceIn(0, PERSON_COUNT - 1)
        val half = moment.height * width / person.height / 2
        val side = sign(hour - 12.5).toFloat() * 9
        place.set(
            moment.x + side - half * 1.24f,
            moment.y - 5 - moment.height * SHADOW,
            moment.x + side + half * 1.24f,
            moment.y - 5 + moment.height * SHADOW,
        )
        canvas.drawOval(place, shadow)
        part.set(index * width, 0, (index + 1) * width, person.height)
        place.set(moment.x - half, moment.y - moment.height, moment.x + half, moment.y)
        canvas.drawBitmap(person, part, place, picture)
    }

    /** The last picture is the smaller cube, for a part. There are no pictures for more than seven. */
    private fun drawCubes(
        canvas: Canvas,
        pictures: DayPictures,
        moment: Moment,
    ) {
        val last = CUBES.lastIndex
        for (index in 0..last) {
            val isThere =
                if (index < last) index < moment.cubes.toInt() else moment.cubes > last || moment.cubes % 1 > 0
            val cube = pictures.cube(index).takeIf { isThere } ?: continue
            val fallen = ((moment.fall * CUBES_FALL - index) / CUBE_FALLS).coerceIn(0f, 1f)
            if (fallen == 0f) continue
            val (x, y, width, height) = CUBES[index]
            if (index < ON_GROUND || index == last) {
                place.set(x - width * 0.01f, y + height - 18, x + width * 1.11f, y + height + 4)
                cubeShadow.alpha = (fallen * 77).toInt()
                canvas.drawOval(place, cubeShadow)
            }
            val left = 1 - fallen
            picture.alpha = ((fallen * 4).coerceAtMost(1f) * 255).toInt()
            canvas.withTranslation(x + width / 2, y + height / 2 - FALL_HEIGHT * left * left) {
                rotate(Math.toDegrees(if (index % 2 == 1) 0.9 else -0.9).toFloat() * left)
                place.set(-width / 2, -height / 2, width / 2, height / 2)
                drawBitmap(cube, null, place, picture)
            }
            picture.alpha = 255
        }
    }

    private fun drawSmoke(
        canvas: Canvas,
        time: Float,
    ) {
        canvas.withClip(glass) {
            drawRect(0f, 560f, 780f, 1280f, haze)
            for (index in 0 until PUFFS) {
                val size = 170f + index * 14
                withTranslation(
                    390 + sin(index * 2.4f + time * 0.25f) * 250,
                    760 + index * 66 + cos(index * 1.7f + time * 0.2f) * 24,
                ) {
                    scale(size, size)
                    drawCircle(0f, 0f, 1f, puff)
                }
            }
        }
    }

    private fun drawFog(
        canvas: Canvas,
        fog: Bitmap,
        wiped: Path?,
        strength: Float,
    ) {
        picture.alpha = (strength * 255).toInt()
        if (wiped == null || wiped.isEmpty) {
            canvas.drawBitmap(fog, null, fogged, picture)
            picture.alpha = 255
            return
        }
        val saved = canvas.saveLayer(fogged, null)
        canvas.drawBitmap(fog, null, fogged, picture)
        picture.alpha = 255
        canvas.drawPath(wiped, wipe)
        canvas.restoreToCount(saved)
    }

    companion object {
        /** The part of the 780 x 1560 screen that must be seen. */
        const val TOP = 722f
        const val WIDTH = 780f
        const val HEIGHT = 740f

        /** The world is drawn a little smaller than its pictures, so that the whole dial fits on the screen. */
        const val PART = 0.7f
        const val LEFT_OF_WORLD = 117f
        const val TOP_OF_WORLD = 372f

        /** From the roof, where its string is held. */
        private const val KITE_RISES = 150f
        private const val FALL_HEIGHT = 560f
        private const val CUBES_FALL = 8.4f
        private const val CUBE_FALLS = 1.4f
        private const val ON_GROUND = 3

        /** Left, top, width and height of each cube. */
        private val CUBES =
            listOf(
                floatArrayOf(244f, 1065f, 87f, 96f),
                floatArrayOf(328f, 1076f, 92f, 98f),
                floatArrayOf(410f, 1058f, 99f, 98f),
                floatArrayOf(284f, 999f, 101f, 99f),
                floatArrayOf(381f, 998f, 81f, 93f),
                floatArrayOf(329f, 927f, 96f, 97f),
                floatArrayOf(142f, 1085f, 90f, 87f),
            )
        private const val DARK_RING = 0.6
        private const val PERSON_COUNT = 18
        private const val PERSON_FIRST_HOUR = 5
        private const val SHADOW = 0.07f
        private const val PUFFS = 7
        private const val STRING = 0xFFF3EFE4.toInt()

        /** In front of the pale fog. */
        private const val DARK_STRING = 0xFF1F1615.toInt()
    }
}
