package io.github.coder7657.epihealth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.coder7657.epihealth.core.CheckedZone
import io.github.coder7657.epihealth.core.Conditions
import io.github.coder7657.epihealth.core.Gap
import io.github.coder7657.epihealth.core.Position
import io.github.coder7657.epihealth.core.Source
import java.time.Instant

/** Everything that stands behind the short words: the zones, what is missing, who said it, and what the app sends. */
@Composable
fun SourcesPage(
    shown: Shown,
    look: Look,
) {
    val report = shown.state.report
    LazyColumn(
        Modifier.fillMaxSize().testTag("sources"),
        contentPadding = PaddingValues(look.margin, look.top, look.margin, look.bottom),
    ) {
        item {
            Column(Modifier.widthIn(max = READABLE)) {
                BigTitle(stringResource(R.string.sources), look, Modifier.semantics { heading() })
            }
        }
        zones(R.string.zones_here, report.affecting, shown, look)
        if (report.gaps.isNotEmpty()) {
            title(R.string.not_checked, look)
            itemsIndexed(report.gaps) { _, gap -> Line(stringResource(gap.words()), look) }
        }
        report.conditions?.takeIf { report.conditionsAreHere }?.let { numbers(it, shown, look) }
        zones(R.string.other_zones, report.others, shown, look)
        zones(R.string.later_zones, report.later, shown, look)
        title(R.string.your_place, look)
        report.accuracyMetres?.takeUnless { Gap.LOCATION_OLD in report.gaps }?.let {
            item { Line(stringResource(R.string.accuracy, distance(it, roundUp = true)), look) }
        }
        item { Line(stringResource(R.string.privacy_note), look) }
        item { Line(stringResource(R.string.danger_note), look) }
        title(R.string.sugar_section, look)
        item { Line(stringResource(R.string.sugar_note), look) }
        item { Line(stringResource(R.string.photo_note), look) }
        item { Line(stringResource(R.string.sync_privacy), look) }
        title(R.string.about_app, look)
        item { Line(stringResource(R.string.prototype_note), look) }
        item { Line(stringResource(R.string.font_note), look) }
        item { Line(stringResource(R.string.photo_reader_note), look) }
    }
}

private fun LazyListScope.title(
    text: Int,
    look: Look,
) = item {
    Text(
        stringResource(text),
        Modifier.padding(top = 28.dp, bottom = 8.dp).semantics { heading() },
        style = look.section,
    )
}

private fun LazyListScope.zones(
    title: Int,
    zones: List<CheckedZone>,
    shown: Shown,
    look: Look,
) {
    if (zones.isEmpty()) return
    title(title, look)
    itemsIndexed(zones) { _, zone ->
        Column(Modifier.widthIn(max = READABLE)) {
            PageLine(shown.paint)
            Column(
                Modifier.padding(vertical = 11.dp).semantics(mergeDescendants = true) {},
                Arrangement.spacedBy(4.dp),
            ) { ZoneWords(zone, title, look) }
        }
    }
}

@Composable
private fun ZoneWords(
    checked: CheckedZone,
    title: Int,
    look: Look,
) {
    val zone = checked.zone
    val level = if (zone.severity.name == "DANGER") R.string.severity_danger else R.string.severity_caution
    Text(stringResource(level) + ". " + about(zone.hazard, zone.title), style = look.row)
    val metres = checked.metres
    val place =
        when {
            title == R.string.later_zones -> {
                stringResource(
                    R.string.zone_starts,
                    time(zone.startsAt),
                    time(zone.expiresAt),
                )
            }

            checked.position == Position.MAYBE && metres == null -> {
                stringResource(R.string.zone_maybe_unsure)
            }

            checked.position == Position.MAYBE -> {
                stringResource(R.string.zone_maybe)
            }

            checked.position == Position.INSIDE -> {
                null
            }

            metres == null -> {
                stringResource(R.string.zone_not_checked)
            }

            else -> {
                stringResource(R.string.zone_outside, distance(metres, roundUp = false))
            }
        }
    place?.let { Text(it, style = look.body) }
    if (zone.isKept) Text(stringResource(R.string.kept_zone), style = look.body)
    if (title != R.string.later_zones) {
        val by = zone.createdBy.orEmpty()
        val until = time(zone.expiresAt)
        Text(
            if (by.isEmpty()) {
                stringResource(R.string.zone_until, until)
            } else {
                stringResource(R.string.zone_set_by_until, foreign(by), until)
            },
            style = look.body,
        )
    }
}

private fun LazyListScope.numbers(
    conditions: Conditions,
    shown: Shown,
    look: Look,
) {
    title(R.string.where_numbers_from, look)
    itemsIndexed(conditions.warnings) { _, it ->
        Line(foreign(it.title), look)
        if (it.keptFrom != null) Line(stringResource(R.string.kept_warning), look)
    }
    val (weather, air) = conditions.weather to conditions.air
    if (weather.available) {
        item { From(weather.observedAt, weather.stale, weather.source, shown.actions, look) }
        item { Line(stringResource(R.string.uv_note), look) }
    }
    if (air.available) {
        item { From(air.observedAt, air.stale, air.source, shown.actions, look) }
        item { Line(stringResource(R.string.air_estimate), look) }
        air.note?.let { item { Line(it, look) } }
    }
}

@Composable
private fun Line(
    text: String,
    look: Look,
) = Text(text, Modifier.widthIn(max = READABLE).padding(bottom = 8.dp), style = look.body)

@Composable
private fun From(
    observedAt: Instant?,
    isOld: Boolean,
    source: Source,
    actions: Actions,
    look: Look,
) = Column(Modifier.widthIn(max = READABLE)) {
    if (isOld) Line(stringResource(R.string.old_data), look)
    val name = foreign(source.name)
    val text =
        if (observedAt == null) {
            stringResource(R.string.data_source, name)
        } else {
            stringResource(R.string.data_from, time(observedAt), name)
        }
    SourceLink(text, source, actions, look)
}
