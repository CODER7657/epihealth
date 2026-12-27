package io.github.coder7657.epihealth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.coder7657.epihealth.core.Conditions
import io.github.coder7657.epihealth.core.Report
import kotlinx.coroutines.launch

/** What a button on the screen can start. */
class Actions(
    val askLocation: () -> Unit = {},
    val openAppSettings: () -> Unit = {},
    val openLocationSettings: () -> Unit = {},
    val openLink: (String) -> Unit = {},
    val tryAgain: () -> Unit = {},
)

private val TWO_PANES_FROM = 720.dp
private val READABLE = 640.dp
private val DETAILS_SHAPE = RoundedCornerShape(topStart = 32.dp)

/** On a wide screen the answer stays on the left, next to the details. */
@Composable
fun EpiHealthScreen(
    state: ScreenState,
    actions: Actions,
) = Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    BoxWithConstraints {
        if (maxWidth >= TWO_PANES_FROM) TwoPanes(state, actions) else OnePane(state, actions)
    }
}

@Composable
private fun TwoPanes(
    state: ScreenState,
    actions: Actions,
) = StatusField(state, Modifier.fillMaxSize()) {
    Row(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) {
        Column(
            Modifier
                .weight(2f)
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Bottom))
                .padding(24.dp, 8.dp, 24.dp, 24.dp),
        ) { Status(state, actions) }
        Surface(Modifier.weight(3f).fillMaxHeight(), DETAILS_SHAPE, MaterialTheme.colorScheme.background) {
            LazyColumn(
                Modifier.testTag("list"),
                contentPadding =
                    WindowInsets.safeDrawing
                        .only(WindowInsetsSides.Bottom)
                        .add(WindowInsets(top = 16.dp))
                        .asPaddingValues(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { details(state.report, state.cityName, actions) }
        }
    }
}

@Composable
private fun OnePane(
    state: ScreenState,
    actions: Actions,
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val isStatusHidden by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    Column {
        // Keeps a new danger on the screen, and read aloud, also far down a long list.
        if (isStatusHidden) SmallStatus(state) { scope.launch { list.scrollToItem(0) } }
        StatusAndDetails(state, actions, list, Modifier.weight(1f))
    }
}

@Composable
private fun StatusAndDetails(
    state: ScreenState,
    actions: Actions,
    list: LazyListState,
    modifier: Modifier,
) = LazyColumn(
    modifier.fillMaxWidth().testTag("list"),
    list,
    contentPadding = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom).asPaddingValues(),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    item(key = "status") {
        StatusField(state, Modifier.fillMaxWidth(), STATUS_SHAPE) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                    ).padding(20.dp, 16.dp, 20.dp, 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { Status(state, actions, Modifier.widthIn(max = READABLE)) }
        }
    }
    details(state.report, state.cityName, actions)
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
    item(key = "note") {
        Wide(Modifier.padding(top = 12.dp, bottom = 24.dp)) {
            Small(stringResource(R.string.prototype_note))
            Small(stringResource(R.string.privacy_note))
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
