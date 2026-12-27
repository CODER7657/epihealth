package io.github.coder7657.epihealth

import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import kotlin.math.floor

private const val EASE_MS = 250

/** One colour for the whole page, a little lighter in the middle. The words on it change at once. */
@Composable
fun Background(
    paint: Paint,
    isWide: Boolean,
    content: @Composable () -> Unit,
) {
    BarIcons(paint)
    // Android's "remove animations" makes both instant.
    val back by animateColorAsState(paint.back, tween(EASE_MS))
    val glow by animateColorAsState(paint.glow, tween(EASE_MS))
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val middle =
                if (isWide) {
                    Offset(
                        size.width * 0.72f,
                        size.height / 2,
                    )
                } else {
                    Offset(size.width / 2, 440.dp.toPx())
                }
            val reach =
                if (isWide) {
                    Size(
                        size.width * 0.7f,
                        size.height * 0.9f,
                    )
                } else {
                    Size(size.width * 1.2f, 620.dp.toPx())
                }
            val brush = Brush.radialGradient(listOf(glow, back), Offset.Zero, 1f)
            val far = (size.width + size.height) / minOf(reach.width, reach.height)
            onDrawBehind {
                withTransform({
                    translate(middle.x, middle.y)
                    scale(reach.width, reach.height, Offset.Zero)
                }) { drawRect(brush, Offset(-far, -far), Size(2 * far, 2 * far)) }
            }
        },
    ) { CompositionLocalProvider(LocalContentColor provides paint.text, content = content) }
}

/** The page reaches behind the phone's own bars, so their icons must stay readable on it. */
@Composable
private fun BarIcons(paint: Paint) {
    val window = LocalActivity.current?.window ?: return
    // Again with every new state, because Android resets it after a rotation.
    SideEffect {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        WindowCompat.getInsetsController(window, window.decorView).run {
            isAppearanceLightStatusBars = paint.text == INK
            isAppearanceLightNavigationBars = paint.text == INK
        }
    }
}

/** Never wider than the design's, because a part of a pixel would be rounded up. */
@Composable
fun PageLine(
    paint: Paint,
    width: Dp = 1.5.dp,
) = HorizontalDivider(thickness = with(LocalDensity.current) { floor(width.toPx()).toDp() }, color = paint.line)

/** The one button of a page. The [isSecond] one has only an outline. */
@Composable
fun BigButton(
    text: Int,
    look: Look,
    paint: Paint,
    onClick: () -> Unit,
    isEnabled: Boolean = true,
    isSecond: Boolean = false,
) = Box(
    Modifier
        .fillMaxWidth()
        .heightIn(min = look.buttonHeight)
        .clip(CircleShape)
        .then(
            if (isSecond) {
                Modifier.border(2.dp, paint.text, CircleShape)
            } else {
                Modifier.drawWithCache { onDrawBehind { drawRect(paint.text) } }
            },
        ).clickable(isEnabled, role = Role.Button, onClick = onClick)
        .padding(24.dp, 12.dp),
    Alignment.Center,
) {
    Text(
        stringResource(text),
        color = if (isSecond) paint.text else paint.onText,
        textAlign = TextAlign.Center,
        style = look.button,
    )
}
