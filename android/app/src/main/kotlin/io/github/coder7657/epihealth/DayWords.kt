package io.github.coder7657.epihealth

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.stringResource
import io.github.coder7657.epihealth.core.DayView
import io.github.coder7657.epihealth.core.Headline
import io.github.coder7657.epihealth.core.Overlay
import io.github.coder7657.epihealth.core.Position
import io.github.coder7657.epihealth.core.Severity
import io.github.coder7657.epihealth.core.Warning
import java.time.Instant

/** From this hour on, the rest of the day is called tonight. */
private const val EVENING = 17

/** Everything that the large part of the screen says. */
@Immutable
data class DayWords(
    val time: String,
    val title: String,
    /** The second large line, for example "until 5 pm". */
    val titleEnd: String?,
    val lines: List<String>,
    /** The first official advice, word for word. The details below show all of it. */
    val advice: String?,
    val source: String?,
    /** For a screen reader. Without the clock, because that would be read aloud every few minutes. */
    val spoken: String,
)

@Composable
fun ScreenState.words(day: DayView): DayWords {
    val (title, end) = day.title(cityName.orEmpty())
    val lines = lines(day)
    val advice = day.advice?.items?.firstOrNull()
    val source =
        day.advice
            ?.takeIf {
                advice != null
            }?.let { stringResource(R.string.advice_from, foreign(it.source.name)) }
    val clock = day.at?.let { clock(it) }
    val time =
        when {
            clock == null -> stringResource(R.string.now)
            day.isLater -> stringResource(R.string.later_at, clock)
            else -> stringResource(R.string.now_at, clock)
        }
    val sentence = listOfNotNull(title, end).joinToString(" ")
    val spoken =
        listOf(if (day.isLater) time else stringResource(R.string.now), sentence) + lines +
            listOfNotNull(advice, source)
    return DayWords(time, title, end, lines, advice, source, spoken.joinToString(" ") { it.trimEnd('.') + "." })
}

@Composable
private fun DayView.title(cityName: String): Pair<String, String?> =
    when (val it = headline) {
        is Headline.InZone -> {
            stringResource(zoneTitle(it.zone.zone.severity, it.zone.position == Position.INSIDE)) to null
        }

        is Headline.Heat -> {
            val title = if (it.severity == Severity.DANGER) R.string.heat_danger else R.string.heat_caution
            stringResource(title) to restOfDay(it.until)
        }

        is Headline.Cooler -> {
            stringResource(R.string.heat_cooler) to restOfDay(it.until)
        }

        is Headline.Warned -> {
            val title = warnedTitle(it.warning.hazard, it.warning.severity)
            stringResource(title) to stringResource(if (isLater) R.string.today else R.string.right_now)
        }

        Headline.NoWarnings -> {
            stringResource(R.string.no_warnings) to stringResource(R.string.right_now)
        }

        Headline.NoHeatLater -> {
            stringResource(R.string.no_heat_warning) to restOfDay(null)
        }

        Headline.AskLocation -> {
            stringResource(R.string.heading_ask_location) to null
        }

        Headline.Checking -> {
            stringResource(R.string.heading_checking) to null
        }

        Headline.NotCovered -> {
            stringResource(R.string.heading_not_covered, foreign(cityName)) to null
        }

        Headline.CantCheck -> {
            stringResource(if (isLater) R.string.cant_check_hour else R.string.heading_cant_check) to null
        }
    }

@StringRes
private fun zoneTitle(
    severity: Severity,
    isSure: Boolean,
) = when (severity) {
    Severity.DANGER -> if (isSure) R.string.heading_danger else R.string.heading_maybe_danger
    Severity.CAUTION -> if (isSure) R.string.heading_caution else R.string.heading_maybe_caution
}

@StringRes
private fun warnedTitle(
    hazard: String,
    severity: Severity,
): Int {
    val isDanger = severity == Severity.DANGER
    return when (hazard) {
        "air" -> if (isDanger) R.string.air_danger else R.string.air_caution
        "uv" -> if (isDanger) R.string.uv_danger else R.string.uv_caution
        else -> if (isDanger) R.string.heading_danger else R.string.heading_caution
    }
}

@Composable
private fun DayView.restOfDay(until: Instant?): String =
    when {
        until != null -> stringResource(R.string.until, fullHour(until))
        (hour ?: 0.0) < EVENING -> stringResource(R.string.today)
        else -> stringResource(R.string.tonight)
    }

@Composable
private fun ScreenState.lines(day: DayView): List<String> =
    buildList {
        val headline = day.headline
        val hazard =
            when (headline) {
                is Headline.InZone -> headline.zone.zone.hazard
                is Headline.Heat, is Headline.Cooler -> "heat"
                is Headline.Warned -> headline.warning.hazard
                else -> null
            }
        val about =
            when (headline) {
                is Headline.InZone -> about(headline.zone.zone.hazard, headline.zone.zone.title)
                is Headline.Warned -> headline.warning.about()
                is Headline.Cooler -> stringResource(R.string.still_heat_warning)
                Headline.NoHeatLater -> stringResource(R.string.only_forecast)
                Headline.CantCheck -> stringResource(R.string.could_be_dangerous)
                else -> null
            }
        about?.let { add(it) }
        if (day.overlay == Overlay.SMOKE && hazard != "air") add(stringResource(R.string.also_bad_air))
        if (day.heatWarning != null && hazard != "heat") add(stringResource(R.string.also_heat_warning))
        report.gaps.forEach { add(stringResource(it.words())) }
    }

/** The large words name bad air and strong sun already. */
@Composable
private fun Warning.about() = if (hazard == "air" || hazard == "uv") foreign(title) else about(hazard, title)
