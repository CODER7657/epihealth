package io.github.coder7657.epihealth

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.coder7657.epihealth.core.DayView
import io.github.coder7657.epihealth.core.Overlay
import io.github.coder7657.epihealth.core.Severity

/** A background and the text on it. */
data class Paint(
    val back: Color,
    val text: Color,
)

val INK = Color(0xFF1F1615)
val PAPER = Color(0xFFFBF5E9)

/** What the colour of the whole screen says. */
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

/** WCAG asks for 4.5 to 1. More is easier to read in bright sun. */
private const val CONTRAST = 6f

fun contrast(
    a: Color,
    b: Color,
) = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)

/** The colour at some moment between day (0) and night (1), moved until its text is easy to read. */
fun Mood.paint(darkness: Float): Paint {
    var back = lerp(day, night, darkness)
    val text = if (contrast(back, INK) >= contrast(back, PAPER)) INK else PAPER
    val away = if (text == INK) Color.White else Color.Black
    while (contrast(back, text) < CONTRAST) back = lerp(back, away, 0.05f)
    return Paint(back, text)
}

internal val LIGHT_COLOURS =
    lightColorScheme(
        primary = Color(0xFF1D5468),
        onPrimary = Color.White,
        background = Color(0xFFF3EEE3),
        onBackground = INK,
        surface = Color(0xFFFFFBF3),
        onSurface = INK,
        onSurfaceVariant = Color(0xFF5C504B),
        outlineVariant = Color(0xFFDDD4C4),
    )

internal val DARK_COLOURS =
    darkColorScheme(
        primary = Color(0xFF9CC9D6),
        onPrimary = Color(0xFF07313D),
        background = Color(0xFF14161C),
        onBackground = Color(0xFFF1EADC),
        surface = Color(0xFF1F222B),
        onSurface = Color(0xFFF1EADC),
        onSurfaceVariant = Color(0xFFB9B2A6),
        outlineVariant = Color(0xFF383C47),
    )

@OptIn(ExperimentalTextApi::class)
private fun archivo(weight: FontWeight) =
    Font(R.font.archivo, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

private val ARCHIVO =
    FontFamily(archivo(FontWeight.Medium), archivo(FontWeight.SemiBold), archivo(FontWeight.Bold))

private fun TextStyle.archivo(
    weight: FontWeight = FontWeight.Medium,
    spacing: Float = 0f,
) = copy(fontFamily = ARCHIVO, fontWeight = weight, letterSpacing = spacing.sp)

private val TYPE =
    Typography().run {
        copy(
            displayMedium =
                displayMedium
                    .archivo(
                        FontWeight.Bold,
                        -1.2f,
                    ).copy(fontSize = 52.sp, lineHeight = 54.sp, lineBreak = LineBreak.Heading),
            displaySmall =
                displaySmall
                    .archivo(
                        FontWeight.Bold,
                        -1f,
                    ).copy(fontSize = 42.sp, lineHeight = 44.sp, lineBreak = LineBreak.Heading),
            headlineSmall = headlineSmall.archivo(FontWeight.Bold),
            titleLarge = titleLarge.archivo(FontWeight.Bold),
            titleMedium = titleMedium.archivo(FontWeight.Bold),
            bodyLarge = bodyLarge.archivo(),
            bodyMedium = bodyMedium.archivo(),
            bodySmall = bodySmall.archivo(),
            labelLarge = labelLarge.archivo(FontWeight.SemiBold),
        )
    }

private val SHAPES =
    Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(28.dp))

@Composable
fun EpiHealthTheme(content: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) DARK_COLOURS else LIGHT_COLOURS, SHAPES, TYPE, content)
