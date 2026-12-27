package io.github.coder7657.epihealth

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** A background and the text on it. */
data class Paint(
    val back: Color,
    val text: Color,
)

data class Look(
    val danger: Paint,
    val caution: Paint,
    val calm: Paint,
    val unknown: Paint,
)

internal val LIGHT =
    Look(
        danger = Paint(Color(0xFFB3261E), Color.White),
        caution = Paint(Color(0xFFFFD98A), Color(0xFF3A2600)),
        calm = Paint(Color(0xFF1B6E4A), Color.White),
        unknown = Paint(Color(0xFF45505C), Color.White),
    )
internal val DARK =
    Look(
        danger = Paint(Color(0xFFFFB4AB), Color(0xFF56000A)),
        caution = Paint(Color(0xFFF2C063), Color(0xFF3A2600)),
        calm = Paint(Color(0xFF8AD7AE), Color(0xFF00391F)),
        unknown = Paint(Color(0xFFC0CAD6), Color(0xFF1F2933)),
    )

@Composable
fun look() = if (isSystemInDarkTheme()) DARK else LIGHT

private val TEAL = lightColorScheme(primary = Color(0xFF0B5D51), onPrimary = Color.White)
private val TEAL_DARK = darkColorScheme(primary = Color(0xFF7FD6C6), onPrimary = Color(0xFF00382F))

@Composable
fun EpiHealthTheme(content: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) TEAL_DARK else TEAL, content = content)
