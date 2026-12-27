package io.github.coder7657.epihealth

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.coder7657.epihealth.core.DayView
import io.github.coder7657.epihealth.core.Overlay
import io.github.coder7657.epihealth.core.Severity

val INK = Color(0xFF1F1615)
val PAPER = Color(0xFFFBF5E9)
private val BRASS = Color(0xFFC79A4B)
private val LIGHT = Color(0xFFFFF6E6)
private val CREAM = Color(0xFFFFFCF2)

/** WCAG asks for 4.5 to 1. The page is a little lighter behind the dial, and there it must still be enough. */
private const val CONTRAST = 5.3f
private const val LEAST_CONTRAST = 4.5f

/** The colours of the whole page. */
@Immutable
data class Paint(
    val back: Color,
    val text: Color,
) {
    /** The middle of the page, behind the dial. */
    val glow =
        generateSequence(if (text == INK) 0.26f else 0.1f) { it - 0.01f }
            .map { mix(back, LIGHT, maxOf(it, 0f)) }
            .first { contrast(it, text) >= LEAST_CONTRAST }

    /** The thin lines between rows. */
    val line = if (text == INK) INK.copy(alpha = 0.42f) else BRASS
    val onText = if (text == INK) PAPER else INK
}

/** What the colour of the page says. */
enum class Mood(
    val day: Color,
    val night: Color,
) {
    DANGER(Color(0xFF5D1A26), Color(0xFF461222)),
    CAUTION(Color(0xFFD8992A), Color(0xFF7A4E1E)),
    CALM(Color(0xFF9BA392), Color(0xFF232C42)),
    UNKNOWN(Color(0xFFBEC6CC), Color(0xFF5C6470)),
}

val DayView.mood
    get() =
        when {
            severity == Severity.DANGER -> Mood.DANGER
            severity == Severity.CAUTION -> Mood.CAUTION
            overlay == Overlay.FOG -> Mood.UNKNOWN
            else -> Mood.CALM
        }

fun contrast(
    a: Color,
    b: Color,
) = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)

/** Compose mixes in another colour space, which gives other colours than the design. */
fun mix(
    from: Color,
    to: Color,
    share: Float,
) = Color(
    from.red + (to.red - from.red) * share,
    from.green + (to.green - from.green) * share,
    from.blue + (to.blue - from.blue) * share,
)

/** The colour at some moment between day (0) and night (1), moved until its text is easy to read. */
fun Mood.paint(darkness: Float): Paint = readable(mix(day, night, darkness))

/** For the page about sugar, whatever the hour. */
val SUGAR_PAINT = readable(Color(0xFFD69484))

private fun readable(colour: Color): Paint {
    var back = colour
    val text = if (contrast(back, INK) >= contrast(back, PAPER)) INK else PAPER
    while (contrast(back, text) < CONTRAST) {
        back = if (text == INK) mix(back, CREAM, 0.05f) else mix(back, Color.Black, 0.06f)
    }
    return Paint(back, text)
}

@OptIn(ExperimentalTextApi::class)
private fun archivo(weight: Int) =
    FontFamily(
        FontWeight(weight).let {
            Font(R.font.archivo, it, variationSettings = FontVariation.Settings(FontVariation.weight(weight)))
        },
    )

private fun text(
    size: Float,
    line: Float,
    weight: Int = 520,
    spacing: TextUnit = (-0.1).sp,
) = TextStyle(
    fontFamily = archivo(weight),
    fontWeight = FontWeight(weight),
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = spacing,
    // Letters keep their exact width. Otherwise Android rounds each one to a whole pixel.
    textMotion = TextMotion.Animated,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

/** The large words are big already. With very large text they grow less, so that a word still fits on a line. */
private const val MOST_TITLE_SCALE = 1.25f

/** All sizes of a page, from the design. */
@Immutable
class Look(
    width: Dp,
    fontScale: Float,
    val isWide: Boolean,
    isLarge: Boolean,
) {
    private val isTablet = isLarge && !isWide

    /** A phone on its side. Everything must fit there too, so it has less space between things. */
    val isLow = isWide && !isLarge
    val margin =
        if (isTablet) {
            72.dp
        } else if (isLarge) {
            48.dp
        } else {
            24.dp
        }
    val top =
        if (isTablet) {
            56.dp
        } else if (isLarge) {
            40.dp
        } else if (isLow) {
            12.dp
        } else {
            28.dp
        }
    val bottom =
        if (isTablet) {
            48.dp
        } else if (isLarge) {
            40.dp
        } else if (isLow) {
            12.dp
        } else {
            24.dp
        }

    /** The width of the words beside the dial. On a low screen the dial can't grow into its half, so the words get more. */
    val wordShare = if (isLow) 1.5f else 1f

    private val titleSize =
        when {
            isTablet -> 76f
            isLarge -> 64f
            isWide -> 40f
            else -> (width.value * 0.132f).coerceIn(40f, 60f)
        } * minOf(fontScale, MOST_TITLE_SCALE) / fontScale

    val title =
        // Android rounds the height of a line up to a full pixel, which adds up to more than the design has.
        text(titleSize, titleSize * 0.99f, 680, (-0.028).em).copy(lineBreak = LineBreak.Heading)
    val time = if (isTablet) text(22f, 30f, 600) else text(18f, 24f, 600)
    val lead = if (isTablet) text(22f, 30f, 560) else text(17f, 23.8f, 560)
    val source = if (isTablet) text(16f, 18f) else text(13f, 18f)
    val line = if (isTablet) text(28f, 36f, 640) else text(if (isLarge) 24f else 20f, 28f, 640)
    val hint = text(15f, 20f)
    val button = text(if (isTablet) 21f else 18f, 24f, 600)
    val buttonHeight =
        if (isTablet) {
            64.dp
        } else if (isLow) {
            48.dp
        } else {
            56.dp
        }
    val lineSpace =
        if (isLow) {
            10.dp
        } else if (isWide) {
            32.dp
        } else {
            0.dp
        }

    val step = text(22f, 28f, 640, (-0.01).em)
    val row = text(17f, 23.8f, 640)
    val body = text(15f, 21f)
    val note = text(14f, 19f, 500)
    val value = text(17f, 23.8f, 560)
    val section = text(24f, 28f, 680, (-0.02).em)
    val numberName = text(13f, 16f, 560)
    val number =
        (
            if (isLarge &&
                isWide
            ) {
                36f
            } else {
                (width.value * 0.08f).coerceIn(27f, 34f)
            }
        ).let { text(it, it * 1.2f, 680, (-0.03).em) }
    val numberWord = text(14f, 17f, 660)
}

@Composable
fun EpiHealthTheme(content: @Composable () -> Unit) = MaterialTheme(content = content)
