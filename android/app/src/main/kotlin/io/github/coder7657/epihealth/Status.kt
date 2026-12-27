package io.github.coder7657.epihealth

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import io.github.coder7657.epihealth.core.Gap

val STATUS_SHAPE = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)

val CAN_TRY_AGAIN =
    setOf(
        Gap.CITY_NOT_LOADED,
        Gap.ZONES_NOT_LOADED,
        Gap.ZONES_OLD,
        Gap.CONDITIONS_NOT_LOADED,
        Gap.CONDITIONS_OLD,
    )

/** The colour of the answer. It reaches behind the phone's status bar, so the bar's icons must stay readable on it. */
@Composable
fun StatusField(
    paint: Paint,
    modifier: Modifier,
    shape: Shape = RectangleShape,
    content: @Composable (State<Color>) -> Unit,
) {
    val window = LocalActivity.current?.window
    // Again with every new state, because Android resets it after a rotation.
    SideEffect {
        if (window != null) {
            WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = paint.text == INK
        }
    }
    val back = animateColorAsState(paint.back, tween(FADE_MS)) // Android's "remove animations" makes it instant
    CompositionLocalProvider(LocalContentColor provides paint.text) {
        Box(modifier.clip(shape).drawBehind { drawRect(back.value) }) { content(back) }
    }
}

private const val FADE_MS = 150

/** Only a very long name of a zone is cut. The details below show all of it. */
private const val MOST_LINES = 8

/** The answer in large words, and what is not known. */
@Composable
fun BigWords(
    words: DayWords,
    isQuiet: Boolean,
    isLarge: Boolean,
    modifier: Modifier = Modifier,
) {
    // Said once the dial rests, and not at every step on the way.
    var spoken by remember { mutableStateOf(words.spoken) }
    if (!isQuiet && spoken != words.spoken) spoken = words.spoken
    val type = MaterialTheme.typography
    Column(
        modifier.fillMaxWidth().testTag("status").clearAndSetSemantics {
            contentDescription = spoken
            liveRegion = LiveRegionMode.Polite
            heading()
        },
        Arrangement.spacedBy(6.dp),
    ) {
        Text(words.time, style = type.titleMedium)
        val title = listOfNotNull(words.title, words.titleEnd).joinToString("\n")
        Text(title, style = if (isLarge) type.displayMedium else type.displaySmall)
        words.lines.forEach {
            Text(
                it,
                maxLines = MOST_LINES,
                overflow = TextOverflow.Ellipsis,
                style = type.bodyLarge,
            )
        }
        words.advice?.let { Text(it, style = type.titleMedium) }
        words.source?.let { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, style = type.bodySmall) }
    }
}

/** The one thing to do next. Its room stays the same, so that the drawing doesn't jump while the dial turns. */
@Composable
fun NextStep(
    state: ScreenState,
    actions: Actions,
    dial: DialState,
    canTurn: Boolean,
    canWipe: Boolean,
    modifier: Modifier = Modifier,
) = Column(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
    val scope = rememberCoroutineScope()
    if (dial.chosen != null) {
        BigButton(R.string.back_to_now, { dial.backToNow(scope) })
    } else if (canTurn) {
        Box(Modifier.fillMaxWidth().heightIn(min = BUTTON_HEIGHT), Alignment.Center) {
            Text(stringResource(R.string.turn_dial), style = MaterialTheme.typography.labelLarge)
        }
    }
    val gaps = state.report.gaps
    if (state.access == Access.APPROXIMATE) Text(stringResource(R.string.approximate_note))
    when {
        Gap.LOCATION_OFF in gaps -> {
            BigButton(R.string.open_location_settings, actions.openLocationSettings)
        }

        state.access == Access.PRECISE -> {}

        state.isBlocked -> {
            BigButton(R.string.open_app_settings, actions.openAppSettings)
            // Android can't tell "never ask again" from a question that was only closed.
            TextButton(
                actions.askLocation,
                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current),
            ) { Text(stringResource(R.string.ask_again)) }
        }

        state.access == Access.APPROXIMATE -> {
            BigButton(R.string.allow_precise, actions.askLocation)
        }

        else -> {
            BigButton(R.string.use_location, actions.askLocation)
            Text(stringResource(R.string.privacy_note), style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (gaps.any { it in CAN_TRY_AGAIN }) {
        val text = if (state.isAsking) R.string.trying else R.string.try_again
        BigButton(text, actions.tryAgain, isEnabled = !state.isAsking)
        if (canWipe) Text(stringResource(R.string.wipe_glass), style = MaterialTheme.typography.bodyMedium)
    }
}

/** The colours of the field around it, the other way round. */
@Composable
private fun BigButton(
    text: Int,
    onClick: () -> Unit,
    isEnabled: Boolean = true,
) {
    val back = LocalContentColor.current
    val on = if (back == INK) PAPER else INK
    val colours = ButtonDefaults.buttonColors(back, on, back.copy(alpha = 0.7f), on)
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = BUTTON_HEIGHT), isEnabled, colors = colours) {
        Text(stringResource(text), style = MaterialTheme.typography.titleMedium)
    }
}

private val BUTTON_HEIGHT = 52.dp

/** The present answer in one line, while the large one is scrolled away. */
@Composable
fun SmallStatus(
    words: DayWords,
    paint: Paint,
    onClick: () -> Unit,
) = StatusField(paint, Modifier.fillMaxWidth()) {
    Text(
        listOfNotNull(words.title, words.titleEnd).joinToString(" "),
        Modifier
            .testTag("small status")
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.show_status), onClick = onClick)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .heightIn(min = BUTTON_HEIGHT)
            .wrapContentHeight()
            .padding(20.dp, 8.dp),
        overflow = TextOverflow.Ellipsis,
        maxLines = 2,
        style = MaterialTheme.typography.titleMedium,
    )
}
