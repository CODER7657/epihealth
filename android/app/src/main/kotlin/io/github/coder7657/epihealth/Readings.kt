package io.github.coder7657.epihealth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.coder7657.epihealth.core.Air
import io.github.coder7657.epihealth.core.Conditions
import io.github.coder7657.epihealth.core.Source
import io.github.coder7657.epihealth.core.Weather
import java.time.Instant

/** The numbers behind the warnings, each with its source. */
@Composable
fun Readings(
    conditions: Conditions,
    actions: Actions,
) {
    val (weather, air) = conditions.weather to conditions.air
    if (!weather.available && !air.available) return
    Panel {
        if (weather.available) WeatherPart(weather, actions)
        if (weather.available && air.available) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (air.available) AirPart(air, actions)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WeatherPart(
    weather: Weather,
    actions: Actions,
) {
    val unknown = stringResource(R.string.not_known)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Reading(
            R.string.temperature_now,
            weather.temperatureC?.let { stringResource(R.string.celsius, number(it)) } ?: unknown,
        )
        Reading(
            R.string.temperature_highest,
            weather.maxTodayC?.let { stringResource(R.string.celsius, number(it)) } ?: unknown,
        )
        Reading(R.string.uv_index, weather.uvIndex?.let { number(it) } ?: unknown)
    }
    From(weather.observedAt, weather.stale, weather.source, actions)
}

@Composable
private fun AirPart(
    air: Air,
    actions: Actions,
) {
    val index =
        air.overall?.let {
            stringResource(R.string.air_index_value, number(it.index.toDouble(), 0), foreign(it.category))
        }
    Reading(R.string.air_index, index ?: stringResource(R.string.air_no_index))
    Text(stringResource(R.string.air_estimate), fontWeight = FontWeight.Bold)
    air.note?.let { Small(it) }
    From(air.observedAt, air.stale, air.source, actions)
}

@Composable
private fun Reading(
    name: Int,
    value: String,
) = Column(Modifier.widthIn(min = (88 * LocalDensity.current.fontScale).dp).semantics(mergeDescendants = true) {}) {
    Text(
        stringResource(name),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(value, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.headlineSmall)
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
