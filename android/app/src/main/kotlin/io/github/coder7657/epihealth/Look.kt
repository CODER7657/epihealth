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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A background and the text on it. */
data class Paint(
    val back: Color,
    val text: Color,
)

/** The four colours that carry a meaning. Nothing else on the screen uses them. */
data class Look(
    val danger: Paint,
    val caution: Paint,
    val calm: Paint,
    val unknown: Paint,
)

internal val LIGHT =
    Look(
        danger = Paint(Color(0xFFA5160C), Color.White),
        caution = Paint(Color(0xFFFFC74A), Color(0xFF2B1D00)),
        calm = Paint(Color(0xFF0E5A3D), Color.White),
        unknown = Paint(Color(0xFF33425A), Color.White),
    )

/** Deep instead of bright, so that a large area doesn't dazzle at night. */
internal val DARK =
    Look(
        danger = Paint(Color(0xFF8E1009), Color(0xFFFFEDEA)),
        caution = Paint(Color(0xFFE0A526), Color(0xFF241800)),
        calm = Paint(Color(0xFF0A4A32), Color(0xFFD9F7E6)),
        unknown = Paint(Color(0xFF2A364A), Color(0xFFE3EBF8)),
    )

@Composable
fun look() = if (isSystemInDarkTheme()) DARK else LIGHT

internal val LIGHT_COLOURS =
    lightColorScheme(
        primary = Color(0xFF1F4E79),
        onPrimary = Color.White,
        background = Color(0xFFEEF2F5),
        onBackground = Color(0xFF14202B),
        surface = Color.White,
        onSurface = Color(0xFF14202B),
        onSurfaceVariant = Color(0xFF4A5A69),
        outlineVariant = Color(0xFFD3DCE4),
    )

internal val DARK_COLOURS =
    darkColorScheme(
        primary = Color(0xFF9CCBF5),
        onPrimary = Color(0xFF00325A),
        background = Color(0xFF0D141B),
        onBackground = Color(0xFFE4EAF0),
        surface = Color(0xFF17212B),
        onSurface = Color(0xFFE4EAF0),
        onSurfaceVariant = Color(0xFFA9B8C6),
        outlineVariant = Color(0xFF2E3C49),
    )

private val TYPE =
    Typography().run {
        copy(
            displaySmall = displaySmall.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp),
            headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold),
            titleLarge = titleLarge.copy(fontWeight = FontWeight.Bold),
            titleMedium = titleMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.sp),
            bodyLarge = bodyLarge.copy(letterSpacing = 0.1.sp),
            bodySmall = bodySmall.copy(letterSpacing = 0.1.sp),
        )
    }

private val SHAPES =
    Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(28.dp))

@Composable
fun EpiHealthTheme(content: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) DARK_COLOURS else LIGHT_COLOURS, SHAPES, TYPE, content)
