package io.github.coder7657.epihealth

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.coder7657.epihealth.core.Conditions
import io.github.coder7657.epihealth.core.DayView
import io.github.coder7657.epihealth.core.Gap
import io.github.coder7657.epihealth.core.Overlay
import io.github.coder7657.epihealth.core.Report
import io.github.coder7657.epihealth.core.dayAt
import io.github.coder7657.epihealth.core.nightness
import io.github.coder7657.epihealth.core.timeOf
import kotlinx.coroutines.launch

/** What a button on the screen can start. */
class Actions(
    val askLocation: () -> Unit = {},
    val openAppSettings: () -> Unit = {},
    val openLocationSettings: () -> Unit = {},
    val openLink: (String) -> Unit = {},
    val tryAgain: () -> Unit = {},
)

private val TWO_PANES_FROM = 600.dp
private val READABLE = 640.dp

/** So much of the details can be seen under the drawing, as a sign that there is more. */
private val PEEK = 60.dp

/** What the person did with the dial, and the pictures that are ready. It outlives a turn of the phone. */
class DayTools(
    val dial: DialState = DialState(),
    val pictures: DayPictures? = null,
    val pace: Pace = Pace(),
)

/** The answer for the time on the dial, in every form that the screen needs. */
private class Shown(
    val state: ScreenState,
    val actions: Actions,
    val tools: DayTools,
    val day: DayView,
    val words: DayWords,
    val paint: Paint,
    val nowWords: DayWords,
    val nowPaint: Paint,
) {
    val canWipe = !day.canTurn && day.overlay == Overlay.FOG && state.report.gaps.any { it in CAN_TRY_AGAIN }
}

/** On a wide screen the drawing stays on the right, next to the words and the details. */
@Composable
fun EpiHealthScreen(
    state: ScreenState,
    actions: Actions,
    tools: DayTools = remember { DayTools() },
) = Surface(
    Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }, // the benchmarks find things by their tags
    color = MaterialTheme.colorScheme.background,
) {
    val report = state.report
    val now = remember(report) { report.dayAt() }
    tools.dial.follow(now.hour ?: 0.0)
    val time by remember(report) { derivedStateOf { tools.dial.chosen?.let(report::timeOf) } }
    val day = remember(report, time) { if (time == null) now else report.dayAt(time) }
    val shown =
        Shown(state, actions, tools, day, state.words(day), day.paint(), state.words(now), now.paint())
    val underBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    BoxWithConstraints {
        if (maxWidth >= TWO_PANES_FROM &&
            maxWidth > maxHeight
        ) {
            TwoPanes(shown)
        } else {
            OnePane(shown, maxHeight - underBar - PEEK)
        }
    }
}

/** As dark as the hour on the dial, and always dark for a phone in dark mode, so that it doesn't dazzle. */
@Composable
private fun DayView.paint(): Paint {
    val darkness = if (isSystemInDarkTheme()) 1.0 else hour?.let(::nightness) ?: 0.0
    return mood.paint(darkness.toFloat())
}

@Composable
private fun TwoPanes(shown: Shown) =
    Row {
        OnePane(shown, height = null, Modifier.weight(1f))
        StatusField(shown.paint, Modifier.weight(1f).fillMaxHeight()) {
            DayDrawing(
                shown,
                it,
                Modifier
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End),
                    ).padding(16.dp)
                    .fillMaxSize(),
            )
        }
    }

@Composable
private fun DayDrawing(
    shown: Shown,
    field: State<Color>,
    modifier: Modifier,
) = DayScene(
    shown.day.scene(),
    shown.words.time,
    shown.tools.dial,
    shown.tools.pictures,
    shown.tools.pace,
    field,
    shown.actions.tryAgain.takeIf { shown.canWipe },
    modifier,
)

/** With a [height] the drawing is under the words, and both fill it together. */
@Composable
private fun OnePane(
    shown: Shown,
    height: Dp?,
    modifier: Modifier = Modifier,
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val isStatusHidden by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    Column(modifier) {
        // Keeps a new danger on the screen, and read aloud, also far down a long list.
        if (isStatusHidden) {
            SmallStatus(shown.nowWords, shown.nowPaint) {
                shown.tools.dial.reset()
                scope.launch { list.scrollToItem(0) }
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().testTag("list"),
            list,
            contentPadding = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom).asPaddingValues(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item(key = "status") {
                StatusField(
                    shown.paint,
                    Modifier.fillMaxWidth(),
                    if (height ==
                        null
                    ) {
                        RectangleShape
                    } else {
                        STATUS_SHAPE
                    },
                ) {
                    Today(shown, it, height)
                }
            }
            details(shown.state.report, shown.state.cityName, shown.actions)
        }
    }
}

@Composable
private fun Today(
    shown: Shown,
    field: State<Color>,
    height: Dp?,
) {
    val beside = if (height == null) WindowInsetsSides.Start else WindowInsetsSides.Horizontal
    val above = WindowInsets.safeDrawing.only(beside + WindowInsetsSides.Top)
    BoxWithConstraints {
        WordsThenDrawing(
            height ?: 0.dp,
            { if (height != null) DayDrawing(shown, field, Modifier.fillMaxSize()) },
            {
                BigWords(
                    shown.words,
                    shown.tools.dial.isMoving,
                    isLarge = maxWidth >= TWO_PANES_FROM,
                    Modifier.windowInsetsPadding(above).padding(20.dp, 12.dp, 20.dp, 4.dp),
                )
            },
            {
                NextStep(
                    shown.state,
                    shown.actions,
                    shown.tools.dial,
                    shown.day.canTurn,
                    shown.canWipe,
                    Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(beside))
                        .padding(20.dp, 4.dp, 20.dp, 14.dp),
                )
            },
        )
    }
}

private fun LazyListScope.details(
    report: Report,
    cityName: String?,
    actions: Actions,
) {
    itemsIndexed(report.affecting, { index, it -> "in-$index-${it.zone.id}" }) { _, it ->
        Wide { AffectingZone(it, actions) }
    }
    report.conditions?.let { conditions(it, report.conditionsAreHere, cityName, actions) }
    if (report.others.isNotEmpty()) title("others") { stringResource(R.string.other_zones) }
    itemsIndexed(report.others, { index, it -> "out-$index-${it.zone.id}" }) { _, it -> Wide { OtherZone(it) } }
    if (report.later.isNotEmpty()) title("later") { stringResource(R.string.later_zones) }
    itemsIndexed(report.later, { index, it -> "later-$index-${it.zone.id}" }) { _, it -> Wide { LaterZone(it.zone) } }
    report.accuracyMetres?.takeUnless { Gap.LOCATION_OLD in report.gaps }?.let {
        item(key = "accuracy") {
            Wide(Modifier.padding(top = 4.dp)) {
                Small(stringResource(R.string.accuracy, distance(it, roundUp = true)))
            }
        }
    }
    item(key = "note") {
        Wide(Modifier.padding(top = 12.dp, bottom = 24.dp)) {
            Small(stringResource(R.string.prototype_note))
            Small(stringResource(R.string.privacy_note))
            Small(stringResource(R.string.font_note))
        }
    }
}

private fun LazyListScope.conditions(
    conditions: Conditions,
    areHere: Boolean,
    cityName: String?,
    actions: Actions,
) {
    title("conditions") {
        if (areHere) {
            stringResource(R.string.conditions_here)
        } else {
            stringResource(R.string.conditions_city, foreign(cityName.orEmpty()))
        }
    }
    itemsIndexed(
        conditions.warnings,
        { index, _ -> "warning-$index" },
    ) { _, it -> Wide { WeatherWarning(it, actions) } }
    item(key = "readings") { Wide { Readings(conditions, actions) } }
}

private fun LazyListScope.title(
    key: String,
    text: @Composable () -> String,
) = item(key) {
    Wide(Modifier.padding(top = 16.dp)) {
        Text(text(), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    }
}

/** Keeps lines readable on wide screens. */
@Composable
private fun Wide(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) = Column(
    modifier
        .widthIn(max = READABLE)
        .fillMaxWidth()
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        .padding(PaddingValues(horizontal = 16.dp)),
    Arrangement.spacedBy(8.dp),
) { content() }

/** Notes and sources: smaller and quieter, but still readable. */
@Composable
fun Small(text: String) =
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
