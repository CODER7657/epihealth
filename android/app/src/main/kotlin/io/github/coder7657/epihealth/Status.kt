package io.github.coder7657.epihealth

import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import io.github.coder7657.epihealth.core.Gap
import io.github.coder7657.epihealth.core.Heading
import io.github.coder7657.epihealth.core.Report

val STATUS_SHAPE = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)

private val CAN_TRY_AGAIN =
    setOf(
        Gap.CITY_NOT_LOADED,
        Gap.ZONES_NOT_LOADED,
        Gap.ZONES_OLD,
        Gap.CONDITIONS_NOT_LOADED,
        Gap.CONDITIONS_OLD,
    )

private class Face(
    val paint: Paint,
    @param:DrawableRes val icon: Int,
)

@Composable
private fun Heading.face(): Face {
    val look = look()
    return when (this) {
        Heading.DANGER, Heading.MAYBE_DANGER -> Face(look.danger, R.drawable.ic_danger)
        Heading.CAUTION, Heading.MAYBE_CAUTION -> Face(look.caution, R.drawable.ic_caution)
        Heading.NOTHING_FOUND -> Face(look.calm, R.drawable.ic_nothing_found)
        Heading.ASK_LOCATION, Heading.CHECKING -> Face(look.unknown, R.drawable.ic_place)
        Heading.CANT_CHECK, Heading.NOT_COVERED -> Face(look.unknown, R.drawable.ic_unknown)
    }
}

@Composable
private fun ScreenState.headingText() = stringResource(report.heading.words(), foreign(cityName.orEmpty()))

/** The colour of the answer. It reaches behind the phone's status bar, so the bar's icons must stay readable on it. */
@Composable
fun StatusField(
    state: ScreenState,
    modifier: Modifier,
    shape: Shape = RectangleShape,
    content: @Composable () -> Unit,
) {
    val paint =
        state.report.heading
            .face()
            .paint
    val back by animateColorAsState(paint.back) // Android's "remove animations" makes it instant
    val window = LocalActivity.current?.window
    // Again with every new state, because Android resets it after a rotation.
    SideEffect {
        if (window != null) {
            WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars =
                paint.back.luminance() > 0.3f
        }
    }
    Surface(modifier, shape, back, paint.text, content = content)
}

/** The answer in large words, what it is about, what is not known, and the one thing to do next. */
@Composable
fun Status(
    state: ScreenState,
    actions: Actions,
    modifier: Modifier = Modifier,
) {
    val report = state.report
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium)
        // Read aloud again whenever it changes.
        Column(
            Modifier.testTag("status").semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            Arrangement.spacedBy(12.dp),
        ) {
            if (report.heading == Heading.CHECKING) {
                CircularProgressIndicator(Modifier.size(56.dp), LocalContentColor.current)
            } else {
                Icon(painterResource(report.heading.face().icon), null, Modifier.size(56.dp))
            }
            Text(
                state.headingText(),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.displaySmall,
            )
            report.about()?.let {
                Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            }
            report.gaps.forEach { Text(stringResource(it.words())) }
        }
        NextStep(state, actions)
        // Not in the part that is read aloud by itself, because it changes every second.
        report.accuracyMetres?.takeUnless { Gap.LOCATION_OLD in report.gaps }?.let {
            Text(
                stringResource(R.string.accuracy, distance(it, roundUp = true)),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** What the large words are about, for example "Heat. Hot market". */
@Composable
private fun Report.about(): String? {
    val severity = heading.severity ?: return null
    val zone = affecting.map { it.zone }.firstOrNull { it.severity == severity }
    if (zone != null) return about(zone.hazard, zone.title)
    val warning = conditions?.warnings?.firstOrNull { it.severity == severity } ?: return null
    return about(warning.hazard, warning.title)
}

@Composable
private fun NextStep(
    state: ScreenState,
    actions: Actions,
) {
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
    val on = if (back.luminance() > 0.5f) LIGHT_COLOURS.onSurface else DARK_COLOURS.onSurface
    val colours = ButtonDefaults.buttonColors(back, on, back.copy(alpha = 0.7f), on)
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 52.dp), isEnabled, colors = colours) {
        Text(stringResource(text), style = MaterialTheme.typography.titleMedium)
    }
}

/** The same answer in one line, while the large one is scrolled away. */
@Composable
fun SmallStatus(
    state: ScreenState,
    onClick: () -> Unit,
) = StatusField(state, Modifier.fillMaxWidth()) {
    Row(
        Modifier
            .testTag("small status")
            .clickable(onClickLabel = stringResource(R.string.show_status), onClick = onClick)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .heightIn(min = 52.dp)
            .padding(20.dp, 8.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(
                state.report.heading
                    .face()
                    .icon,
            ),
            null,
            Modifier.size(28.dp),
        )
        Text(
            state.headingText(),
            overflow = TextOverflow.Ellipsis,
            maxLines = 2,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}
