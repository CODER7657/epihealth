package io.github.coder7657.epihealth

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.coder7657.epihealth.core.Advice
import io.github.coder7657.epihealth.core.CheckedZone
import io.github.coder7657.epihealth.core.Conditions
import io.github.coder7657.epihealth.core.Gap
import io.github.coder7657.epihealth.core.Heading
import io.github.coder7657.epihealth.core.Position
import io.github.coder7657.epihealth.core.Report
import io.github.coder7657.epihealth.core.Severity
import io.github.coder7657.epihealth.core.Source
import io.github.coder7657.epihealth.core.Zone
import kotlinx.coroutines.launch
import java.time.Instant

/** What a button on the screen can start. */
class Actions(
    val askLocation: () -> Unit = {},
    val openAppSettings: () -> Unit = {},
    val openLocationSettings: () -> Unit = {},
    val openLink: (String) -> Unit = {},
)

@Composable
fun EpiHealthScreen(
    state: ScreenState,
    actions: Actions,
) {
    val report = state.report
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val isStatusHidden by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            // Keeps a new danger on the screen, and read aloud, also far down a long list.
            if (isStatusHidden) SmallStatus(report, state.cityName) { scope.launch { list.scrollToItem(0) } }
            LazyColumn(
                Modifier.weight(1f).testTag("list"),
                list,
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                item(key = "status") { Status(report, state.cityName) }
                item(key = "location") { LocationPart(state, actions) }
                itemsIndexed(report.affecting, { index, it -> "in-$index-${it.zone.id}" }) { _, it ->
                    AffectingZone(it, actions)
                }
                report.conditions?.let { conditions(it, report.conditionsAreHere, state.cityName, actions) }
                otherZones(report)
                item(key = "note") {
                    Wide { Text(stringResource(R.string.prototype_note), style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
}

/** Keeps lines readable on wide screens. */
@Composable
private fun Wide(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) = Column(modifier.widthIn(max = 640.dp).fillMaxWidth(), Arrangement.spacedBy(8.dp), content = content)

@Composable
private fun Title(text: String) =
    Wide {
        Text(
            text,
            Modifier.padding(top = 12.dp).semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
    }

private data class Face(
    val paint: Paint,
    @param:DrawableRes val icon: Int,
)

@Composable
private fun Heading.face(): Face {
    val look = look()
    return when (this) {
        Heading.DANGER, Heading.MAYBE_DANGER -> {
            Face(look.danger, R.drawable.ic_danger)
        }

        Heading.CAUTION, Heading.MAYBE_CAUTION -> {
            Face(look.caution, R.drawable.ic_caution)
        }

        Heading.NOTHING_FOUND -> {
            Face(look.calm, R.drawable.ic_nothing_found)
        }

        Heading.CANT_CHECK, Heading.CHECKING, Heading.ASK_LOCATION, Heading.NOT_COVERED -> {
            Face(look.unknown, R.drawable.ic_unknown)
        }
    }
}

/** The heading with its icon. Read aloud again whenever it changes. */
@Composable
private fun HeadingRow(
    report: Report,
    cityName: String?,
    icon: Int,
    style: TextStyle,
) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(painterResource(icon), contentDescription = null, Modifier.size(28.dp))
    Text(
        stringResource(report.heading.words(), foreign(cityName.orEmpty())),
        Modifier.semantics { heading() },
        style = style,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun Status(
    report: Report,
    cityName: String?,
) {
    val face = report.heading.face()
    Surface(
        Modifier.widthIn(max = 640.dp).fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = face.paint.back,
        contentColor = face.paint.text,
    ) {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(8.dp)) {
            Column(
                Modifier.testTag("status").semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                Arrangement.spacedBy(8.dp),
            ) {
                HeadingRow(report, cityName, face.icon, MaterialTheme.typography.headlineSmall)
                report.gaps.forEach { Text(stringResource(it.words())) }
            }
            // Not in the part that is read aloud by itself, because it changes every few seconds.
            report.accuracyMetres?.takeUnless { Gap.LOCATION_OLD in report.gaps }?.let {
                Text(stringResource(R.string.accuracy, distance(it, roundUp = true)))
            }
        }
    }
}

@Composable
private fun SmallStatus(
    report: Report,
    cityName: String?,
    onClick: () -> Unit,
) {
    val face = report.heading.face()
    Surface(Modifier.fillMaxWidth(), color = face.paint.back, contentColor = face.paint.text) {
        Row(
            Modifier
                .testTag("small status")
                .clickable(onClickLabel = stringResource(R.string.show_status), onClick = onClick)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .heightIn(min = 48.dp)
                .padding(16.dp, 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { HeadingRow(report, cityName, face.icon, MaterialTheme.typography.titleMedium) }
    }
}

@Composable
private fun LocationPart(
    state: ScreenState,
    actions: Actions,
) = Wide {
    val isOff = Gap.LOCATION_OFF in state.report.gaps
    if (state.access == Access.APPROXIMATE) Text(stringResource(R.string.approximate_note))
    when {
        isOff -> {
            BigButton(R.string.open_location_settings, actions.openLocationSettings)
        }

        state.access == Access.PRECISE -> {}

        state.isBlocked -> {
            BigButton(R.string.open_app_settings, actions.openAppSettings)
            // Android can't tell "never ask again" from a question that was only closed.
            TextButton(actions.askLocation, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.ask_again))
            }
        }

        state.access == Access.APPROXIMATE -> {
            BigButton(R.string.allow_precise, actions.askLocation)
        }

        else -> {
            BigButton(R.string.use_location, actions.askLocation)
        }
    }
    Text(stringResource(R.string.privacy_note), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun BigButton(
    text: Int,
    onClick: () -> Unit,
) = Button(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(text)) }

@Composable
private fun AffectingZone(
    checked: CheckedZone,
    actions: Actions,
) {
    val zone = checked.zone
    WarningCard(zone.severity, zone.hazard, zone.title, zone.advice, actions) {
        if (checked.position == Position.MAYBE) {
            Text(stringResource(if (checked.metres == null) R.string.zone_maybe_unsure else R.string.zone_maybe))
        }
        if (zone.isKept) Text(stringResource(R.string.kept_zone))
        Text(zone.byAndUntil(), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Zone.byAndUntil(): String {
    val by = createdBy.orEmpty()
    if (by.isEmpty()) return stringResource(R.string.zone_until, time(expiresAt))
    return stringResource(R.string.zone_set_by_until, foreign(by), time(expiresAt))
}

@Composable
private fun WarningCard(
    severity: Severity,
    hazard: String,
    title: String,
    advice: Advice?,
    actions: Actions,
    details: @Composable () -> Unit = {},
) = Card(severity) {
    Tag(severity, hazard)
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    details()
    if (advice == null) {
        Text(stringResource(R.string.advice_missing), style = MaterialTheme.typography.bodySmall)
    } else {
        advice.intro?.let { Text(it) }
        advice.items.forEach { item ->
            Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(8.dp)) {
                Text("\u2022")
                Text(item)
            }
        }
        Link(stringResource(R.string.advice_from, foreign(advice.source.name)), advice.source, actions)
        advice.source.checkedOn?.let {
            Text(stringResource(R.string.advice_checked, foreign(it)), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Card(
    severity: Severity,
    content: @Composable ColumnScope.() -> Unit,
) = OutlinedCard(
    Modifier.widthIn(max = 640.dp).fillMaxWidth(),
    border = BorderStroke(2.dp, paint(severity).back),
) { Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp), content = content) }

@Composable
private fun paint(severity: Severity) = if (severity == Severity.DANGER) look().danger else look().caution

@Composable
private fun Tag(
    severity: Severity,
    hazard: String,
) {
    val paint = paint(severity)
    val icon = if (severity == Severity.DANGER) R.drawable.ic_danger else R.drawable.ic_caution
    Surface(color = paint.back, contentColor = paint.text, shape = MaterialTheme.shapes.small) {
        Row(Modifier.padding(8.dp, 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Icon(painterResource(icon), contentDescription = null, Modifier.size(18.dp))
            Text(tag(severity, hazard), fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun Link(
    text: String,
    source: Source,
    actions: Actions,
) {
    val url = source.url
    if (url == null) {
        Text(text, style = MaterialTheme.typography.bodySmall)
    } else {
        TextButton({
            actions.openLink(url)
        }, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(0.dp)) { Text(text) }
    }
}

private fun LazyListScope.conditions(
    conditions: Conditions,
    areHere: Boolean,
    cityName: String?,
    actions: Actions,
) {
    item(key = "conditions") {
        Title(
            if (areHere) {
                stringResource(R.string.conditions_here)
            } else {
                stringResource(R.string.conditions_city, foreign(cityName.orEmpty()))
            },
        )
    }
    itemsIndexed(conditions.warnings, key = { index, _ -> "warning-$index" }) { _, it ->
        WarningCard(it.severity, it.hazard, it.title, it.advice, actions) {
            if (it.keptFrom != null) Text(stringResource(R.string.kept_warning))
        }
    }
    item(key = "readings") { Readings(conditions, actions) }
}

@Composable
private fun Readings(
    conditions: Conditions,
    actions: Actions,
) = Wide {
    val (weather, air) = conditions.weather to conditions.air
    val unknown = stringResource(R.string.not_known)
    if (weather.available) {
        Reading(
            R.string.temperature_now,
            weather.temperatureC?.let { stringResource(R.string.celsius, number(it)) } ?: unknown,
        )
        Reading(
            R.string.temperature_highest,
            weather.maxTodayC?.let { stringResource(R.string.celsius, number(it)) } ?: unknown,
        )
        Reading(R.string.uv_index, weather.uvIndex?.let { number(it) } ?: unknown)
        From(weather.observedAt, weather.stale, weather.source, actions)
    }
    if (air.available) {
        val index =
            air.overall?.let {
                stringResource(R.string.air_index_value, number(it.index.toDouble(), 0), foreign(it.category))
            }
        Reading(R.string.air_index, index ?: stringResource(R.string.air_no_index))
        Text(stringResource(R.string.air_estimate), fontWeight = FontWeight.Bold)
        air.note?.let { Text(it) }
        From(air.observedAt, air.stale, air.source, actions)
    }
}

@Composable
private fun Reading(
    name: Int,
    value: String,
) = Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(16.dp)) {
    Text(stringResource(name), Modifier.weight(1f))
    Text(value, Modifier.weight(1f), fontWeight = FontWeight.Bold)
}

@Composable
private fun From(
    observedAt: Instant?,
    isOld: Boolean,
    source: Source,
    actions: Actions,
) {
    if (isOld) Text(stringResource(R.string.old_data), fontWeight = FontWeight.Bold)
    val name = foreign(source.name)
    val text =
        if (observedAt == null) {
            stringResource(R.string.data_source, name)
        } else {
            stringResource(R.string.data_from, time(observedAt), name)
        }
    Link(text, source, actions)
}

private fun LazyListScope.otherZones(report: Report) {
    if (report.others.isNotEmpty()) {
        item(key = "others") { Title(stringResource(R.string.other_zones)) }
        itemsIndexed(report.others, key = { index, it -> "out-$index-${it.zone.id}" }) { _, it ->
            val metres = it.metres
            SmallZone(
                it.zone,
                stringResource(R.string.zone_until, time(it.zone.expiresAt)),
                if (metres == null) {
                    stringResource(R.string.zone_not_checked)
                } else {
                    stringResource(R.string.zone_outside, distance(metres, roundUp = false))
                },
            )
        }
    }
    if (report.later.isNotEmpty()) {
        item(key = "later") { Title(stringResource(R.string.later_zones)) }
        itemsIndexed(report.later, key = { index, it -> "later-$index-${it.id}" }) { _, it ->
            SmallZone(it, stringResource(R.string.zone_starts, time(it.startsAt), time(it.expiresAt)))
        }
    }
}

@Composable
private fun SmallZone(
    zone: Zone,
    vararg lines: String,
) = Card(zone.severity) {
    Tag(zone.severity, zone.hazard)
    Text(zone.title, style = MaterialTheme.typography.titleMedium)
    lines.forEach { Text(it) }
    if (zone.isKept) Text(stringResource(R.string.kept_zone))
}
